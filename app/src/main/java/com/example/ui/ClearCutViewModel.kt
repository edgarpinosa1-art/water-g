package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ClearCutApp
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.VaultMediaEntity
import com.example.engine.ai.NeuralModelState
import com.example.engine.inpaint.InpaintConfig
import com.example.engine.inpaint.InpaintEngineMode
import com.example.engine.inpaint.InpaintingEngine
import com.example.engine.inpaint.LoadedMediaInfo
import com.example.engine.inpaint.LoadedMediaKind
import com.example.engine.inpaint.NormalizedBox
import com.example.engine.inpaint.VideoExportState
import com.example.engine.inpaint.VideoWatermarkProcessor
import com.example.engine.inpaint.WatermarkMaskMode
import kotlinx.coroutines.CancellationException
import com.example.engine.mega.MegaAnalysisResult
import com.example.engine.mega.MegaFolderEntry
import com.example.engine.mega.MegaResolvedFile
import com.example.engine.social.MediaStreamOption
import com.example.engine.social.SocialExtractResult
import com.example.engine.social.SocialMediaExtractor
import com.example.engine.social.SocialPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class BoxCornerPreset(val label: String, val left: Float, val top: Float, val right: Float, val bottom: Float) {
    BOTTOM_RIGHT("Bottom-Right", 0.58f, 0.78f, 0.96f, 0.94f),
    TOP_LEFT("Top-Left", 0.04f, 0.05f, 0.40f, 0.20f),
    BOTTOM_CENTER("Bottom-Center", 0.24f, 0.80f, 0.76f, 0.95f),
    CENTER("Center", 0.25f, 0.38f, 0.75f, 0.62f)
}

data class StudioUiState(
    val mediaInfo: LoadedMediaInfo = LoadedMediaInfo(),
    val originalBitmap: Bitmap? = null,
    val processedBitmap: Bitmap? = null,
    val boxes: List<NormalizedBox> = listOf(
        NormalizedBox(id = "box_1", left = 0.58f, top = 0.78f, right = 0.96f, bottom = 0.94f)
    ),
    val selectedBoxId: String? = "box_1",
    val config: InpaintConfig = InpaintConfig(),
    val isProcessingFrame: Boolean = false,
    val lastProcessMs: Long? = null,
    val showBeforeAfterSlider: Boolean = false,
    val videoPositionMs: Long = 0L,
    val videoExportState: VideoExportState = VideoExportState(),
    val neuralModelState: NeuralModelState = NeuralModelState.NotDownloaded(),
    val snackbarMessage: String? = null
)

data class DownloaderUiState(
    val urlInput: String = "",
    val detectedPlatform: SocialPlatform? = null,
    val isAnalyzing: Boolean = false,
    val streamsCount: Int = 6,
    val resolvedMegaFile: MegaResolvedFile? = null,
    val folderFiles: List<MegaFolderEntry> = emptyList(),
    val folderId: String? = null,
    val socialExtract: SocialExtractResult? = null,
    val errorMessage: String? = null
)

class ClearCutViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ClearCutApp
    private val repository = app.repository
    private val megaApiClient = app.megaApiClient
    private val megaDownloader = app.megaTurboDownloader
    private val socialExtractor = app.socialMediaExtractor
    private val httpDownloader = app.httpTurboDownloader
    private val onnxMiganInpainter = app.onnxMiganInpainter
    private val geminiImageInpainter = app.geminiImageInpainter

    private val _studioState = MutableStateFlow(
        StudioUiState(neuralModelState = onnxMiganInpainter.modelState.value)
    )
    val studioState: StateFlow<StudioUiState> = _studioState.asStateFlow()

    private val _downloaderState = MutableStateFlow(DownloaderUiState())
    val downloaderState: StateFlow<DownloaderUiState> = _downloaderState.asStateFlow()

    val downloads: StateFlow<List<DownloadTaskEntity>> = repository.downloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val vaultMedia: StateFlow<List<VaultMediaEntity>> = repository.vaultMedia
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var videoExportJob: Job? = null
    private var frameExtractJob: Job? = null
    private var previewJob: Job? = null
    private var modelDownloadJob: Job? = null

    init {
        viewModelScope.launch {
            onnxMiganInpainter.modelState.collect { mState ->
                _studioState.update { it.copy(neuralModelState = mState) }
            }
        }
    }

    fun consumeSnackbar() {
        _studioState.update { it.copy(snackbarMessage = null) }
    }

    fun loadDemoSample() {
        viewModelScope.launch {
            _studioState.update { it.copy(isProcessingFrame = true, snackbarMessage = null) }
            val bmp = InpaintingEngine.createDemoSampleBitmap(app)
            _studioState.update {
                it.copy(
                    mediaInfo = LoadedMediaInfo(
                        kind = LoadedMediaKind.IMAGE,
                        fileName = "coastal_demo_sample.jpg",
                        width = bmp.width,
                        height = bmp.height,
                        isSampleDemo = true
                    ),
                    originalBitmap = bmp,
                    processedBitmap = null,
                    boxes = listOf(
                        NormalizedBox(
                            id = "box_demo",
                            left = 0.59f,
                            top = 0.80f,
                            right = 0.96f,
                            bottom = 0.94f
                        )
                    ),
                    selectedBoxId = "box_demo",
                    isProcessingFrame = false,
                    lastProcessMs = null,
                    showBeforeAfterSlider = false
                )
            }
        }
    }

    fun loadMediaFromUri(uri: Uri) {
        viewModelScope.launch {
            val mime = app.contentResolver.getType(uri) ?: ""
            val fileName = queryFileName(uri) ?: "media_${System.currentTimeMillis()}"
            val isVideo = mime.startsWith("video/") ||
                fileName.substringAfterLast('.', "").lowercase() in setOf("mp4", "mkv", "mov", "webm", "3gp", "avi", "m4v")

            if (isVideo) {
                loadVideoUri(uri, fileName)
            } else {
                loadImageUri(uri, fileName)
            }
        }
    }

    fun loadLocalFileInStudio(localPath: String, mimeType: String) {
        val file = File(localPath)
        if (!file.exists()) {
            _studioState.update { it.copy(snackbarMessage = "File no longer exists on device.") }
            return
        }
        val uri = Uri.fromFile(file)
        if (mimeType.startsWith("video/") ||
            file.extension.lowercase() in setOf("mp4", "mkv", "mov", "webm", "3gp", "avi", "m4v")
        ) {
            loadVideoUri(uri, file.name)
        } else {
            loadImageUri(uri, file.name)
        }
    }

    private fun loadImageUri(uri: Uri, fileName: String) {
        viewModelScope.launch {
            _studioState.update { it.copy(isProcessingFrame = true, snackbarMessage = null) }
            val bmp = InpaintingEngine.decodeBitmapFromUri(app, uri, maxDimension = 2048)
            if (bmp == null) {
                _studioState.update {
                    it.copy(
                        isProcessingFrame = false,
                        snackbarMessage = "Could not decode image format."
                    )
                }
                return@launch
            }
            val boxId = UUID.randomUUID().toString()
            _studioState.update {
                it.copy(
                    mediaInfo = LoadedMediaInfo(
                        kind = LoadedMediaKind.IMAGE,
                        uri = uri,
                        fileName = fileName,
                        width = bmp.width,
                        height = bmp.height
                    ),
                    originalBitmap = bmp,
                    processedBitmap = null,
                    boxes = listOf(
                        NormalizedBox(
                            id = boxId,
                            left = 0.55f,
                            top = 0.76f,
                            right = 0.94f,
                            bottom = 0.93f
                        )
                    ),
                    selectedBoxId = boxId,
                    isProcessingFrame = false,
                    lastProcessMs = null,
                    showBeforeAfterSlider = false
                )
            }
        }
    }

    private fun loadVideoUri(uri: Uri, fileName: String) {
        viewModelScope.launch {
            _studioState.update { it.copy(isProcessingFrame = true, snackbarMessage = null) }
            val result = withContext(Dispatchers.IO) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(app, uri)
                    val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                    val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                        ?.toIntOrNull() ?: 0
                    val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    Triple(durationMs, rotation, frame)
                } catch (_: Exception) {
                    Triple(0L, 0, null)
                } finally {
                    runCatching { retriever.release() }
                }
            }
            val (durationMs, rotation, frame) = result
            if (frame == null) {
                _studioState.update {
                    it.copy(
                        isProcessingFrame = false,
                        snackbarMessage = "Could not open video track."
                    )
                }
                return@launch
            }
            val boxId = UUID.randomUUID().toString()
            _studioState.update {
                it.copy(
                    mediaInfo = LoadedMediaInfo(
                        kind = LoadedMediaKind.VIDEO,
                        uri = uri,
                        fileName = fileName,
                        width = frame.width,
                        height = frame.height,
                        durationMs = durationMs,
                        rotationDegrees = rotation
                    ),
                    originalBitmap = frame,
                    processedBitmap = null,
                    boxes = listOf(
                        NormalizedBox(id = boxId, left = 0.56f, top = 0.78f, right = 0.95f, bottom = 0.94f)
                    ),
                    selectedBoxId = boxId,
                    videoPositionMs = 0L,
                    isProcessingFrame = false,
                    lastProcessMs = null,
                    showBeforeAfterSlider = false
                )
            }
        }
    }

    fun seekVideoFrame(positionMs: Long) {
        val info = _studioState.value.mediaInfo
        if (info.kind != LoadedMediaKind.VIDEO || info.uri == null) return
        previewJob?.cancel()
        _studioState.update { it.copy(videoPositionMs = positionMs, processedBitmap = null, showBeforeAfterSlider = false) }
        frameExtractJob?.cancel()
        frameExtractJob = viewModelScope.launch(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            val frame = try {
                retriever.setDataSource(app, info.uri)
                retriever.getFrameAtTime(positionMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
            } catch (_: Exception) {
                null
            } finally {
                runCatching { retriever.release() }
            }
            if (frame != null) {
                _studioState.update { it.copy(originalBitmap = frame) }
            }
        }
    }

    fun updateBox(updated: NormalizedBox) {
        val clamped = updated.clamped(0.015f)
        _studioState.update { state ->
            val prev = state.boxes.firstOrNull { it.id == clamped.id }
            val changed = prev == null || prev != clamped
            state.copy(
                boxes = state.boxes.map { if (it.id == clamped.id) clamped else it },
                selectedBoxId = clamped.id,
                processedBitmap = if (changed) null else state.processedBitmap,
                showBeforeAfterSlider = if (changed) false else state.showBeforeAfterSlider
            )
        }
    }

    fun selectBox(boxId: String) {
        _studioState.update { it.copy(selectedBoxId = boxId) }
    }

    fun applyBoxPreset(preset: BoxCornerPreset) {
        _studioState.update { state ->
            val targetId = state.selectedBoxId ?: state.boxes.firstOrNull()?.id ?: return@update state
            state.copy(
                boxes = state.boxes.map {
                    if (it.id == targetId) {
                        it.copy(
                            left = preset.left,
                            top = preset.top,
                            right = preset.right,
                            bottom = preset.bottom
                        )
                    } else it
                },
                processedBitmap = null,
                showBeforeAfterSlider = false
            )
        }
    }

    fun addBox() {
        val current = _studioState.value.boxes
        if (current.size >= 4) {
            _studioState.update { it.copy(snackbarMessage = "Maximum of 4 simultaneous watermark boxes reached.") }
            return
        }
        val offset = (current.size * 0.06f).coerceAtMost(0.25f)
        val newBox = NormalizedBox(
            id = UUID.randomUUID().toString(),
            left = (0.12f + offset).coerceAtMost(0.60f),
            top = (0.14f + offset).coerceAtMost(0.60f),
            right = (0.46f + offset).coerceAtMost(0.95f),
            bottom = (0.28f + offset).coerceAtMost(0.85f)
        )
        _studioState.update {
            it.copy(
                boxes = it.boxes + newBox,
                selectedBoxId = newBox.id,
                processedBitmap = null,
                showBeforeAfterSlider = false
            )
        }
    }

    fun removeSelectedBox() {
        val state = _studioState.value
        if (state.boxes.size <= 1) {
            _studioState.update { it.copy(snackbarMessage = "Keep at least 1 watermark selection box.") }
            return
        }
        val remaining = state.boxes.filterNot { it.id == state.selectedBoxId }
        _studioState.update {
            it.copy(
                boxes = remaining,
                selectedBoxId = remaining.lastOrNull()?.id,
                processedBitmap = null,
                showBeforeAfterSlider = false
            )
        }
    }

    fun resetToOriginal() {
        _studioState.update {
            it.copy(
                processedBitmap = null,
                showBeforeAfterSlider = false,
                lastProcessMs = null
            )
        }
    }

    fun setEngineMode(mode: InpaintEngineMode) {
        val hadPreview = _studioState.value.processedBitmap != null
        _studioState.update { it.copy(config = it.config.copy(mode = mode)) }
        if (hadPreview) {
            if (mode != InpaintEngineMode.OFFLINE_NEURAL_AI || onnxMiganInpainter.isModelReady()) {
                runWatermarkRemovalPreview()
            }
        }
    }

    fun downloadOfflineNeuralModel() {
        if (modelDownloadJob?.isActive == true) return
        modelDownloadJob = viewModelScope.launch {
            onnxMiganInpainter.downloadModel()
            when (val res = onnxMiganInpainter.modelState.value) {
                is NeuralModelState.Ready -> {
                    _studioState.update {
                        it.copy(snackbarMessage = "MI-GAN Neural AI model downloaded! Now runs 100% offline.")
                    }
                }
                is NeuralModelState.Error -> {
                    _studioState.update {
                        it.copy(snackbarMessage = res.message)
                    }
                }
                else -> Unit
            }
        }
    }

    fun importOfflineNeuralModel(uri: Uri) {
        viewModelScope.launch {
            val ok = onnxMiganInpainter.importModelFromUri(uri)
            _studioState.update {
                it.copy(
                    snackbarMessage = if (ok) {
                        "ONNX model imported! Neural AI is ready offline."
                    } else {
                        (onnxMiganInpainter.modelState.value as? NeuralModelState.Error)?.message
                            ?: "Could not load selected ONNX model."
                    }
                )
            }
        }
    }

    fun setMaskMode(maskMode: WatermarkMaskMode) {
        val hadPreview = _studioState.value.processedBitmap != null
        _studioState.update { it.copy(config = it.config.copy(maskMode = maskMode)) }
        if (hadPreview) runWatermarkRemovalPreview()
    }

    fun setFeatherPx(featherPx: Int) {
        _studioState.update { it.copy(config = it.config.copy(featherPx = featherPx.coerceIn(0, 14))) }
    }

    fun toggleBeforeAfterSlider(enabled: Boolean) {
        _studioState.update { it.copy(showBeforeAfterSlider = enabled) }
    }

    private suspend fun executeSelectedInpainter(
        source: Bitmap,
        boxes: List<NormalizedBox>,
        config: InpaintConfig
    ): Bitmap {
        return when (config.mode) {
            InpaintEngineMode.OFFLINE_NEURAL_AI -> {
                onnxMiganInpainter.inpaintBitmap(source, boxes, config)
            }
            InpaintEngineMode.CLOUD_GEMINI_AI -> {
                geminiImageInpainter.inpaintBitmap(source, boxes, config)
            }
            else -> {
                InpaintingEngine.inpaintBitmap(source, boxes, config)
            }
        }
    }

    fun runWatermarkRemovalPreview() {
        val state = _studioState.value
        val source = state.originalBitmap ?: return
        if (state.boxes.isEmpty()) return

        if (state.config.mode == InpaintEngineMode.OFFLINE_NEURAL_AI && !onnxMiganInpainter.isModelReady()) {
            _studioState.update {
                it.copy(snackbarMessage = "Download the offline MI-GAN model (~28 MB) first to run Neural AI.")
            }
            return
        }

        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            _studioState.update { it.copy(isProcessingFrame = true, snackbarMessage = null) }
            try {
                val startMs = System.currentTimeMillis()
                val cleaned = executeSelectedInpainter(source, state.boxes, state.config)
                val elapsed = System.currentTimeMillis() - startMs
                _studioState.update {
                    it.copy(
                        processedBitmap = cleaned,
                        isProcessingFrame = false,
                        lastProcessMs = elapsed,
                        showBeforeAfterSlider = false
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _studioState.update {
                    it.copy(
                        isProcessingFrame = false,
                        snackbarMessage = e.localizedMessage ?: "AI watermark removal failed."
                    )
                }
            }
        }
    }

    fun exportCleanedMedia() {
        val state = _studioState.value
        if (state.mediaInfo.kind == LoadedMediaKind.IMAGE) {
            if (state.processedBitmap == null &&
                state.config.mode == InpaintEngineMode.OFFLINE_NEURAL_AI &&
                !onnxMiganInpainter.isModelReady()
            ) {
                _studioState.update {
                    it.copy(snackbarMessage = "Download the offline MI-GAN model (~28 MB) first to export with Neural AI.")
                }
                return
            }
            viewModelScope.launch {
                val base = state.originalBitmap ?: return@launch
                _studioState.update { it.copy(isProcessingFrame = true, snackbarMessage = null) }
                try {
                    val startMs = System.currentTimeMillis()
                    val bitmapToSave = state.processedBitmap
                        ?: executeSelectedInpainter(base, state.boxes, state.config)
                    val elapsed = state.lastProcessMs ?: (System.currentTimeMillis() - startMs)

                    val saved = repository.saveCleanedBitmap(
                        bitmap = bitmapToSave,
                        baseName = state.mediaInfo.fileName.substringBeforeLast('.').ifBlank { "image" },
                        engineMode = state.config.mode.shortLabel,
                        processingTimeMs = elapsed
                    )
                    _studioState.update {
                        it.copy(
                            processedBitmap = bitmapToSave,
                            isProcessingFrame = false,
                            lastProcessMs = elapsed,
                            showBeforeAfterSlider = false,
                            snackbarMessage = "Saved ${saved.fileName} to Gallery & Vault!"
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _studioState.update {
                        it.copy(
                            isProcessingFrame = false,
                            snackbarMessage = e.localizedMessage ?: "Failed to process and save image."
                        )
                    }
                }
            }
        } else if (state.mediaInfo.kind == LoadedMediaKind.VIDEO) {
            exportCleanedVideo()
        }
    }

    private fun exportCleanedVideo() {
        val state = _studioState.value
        val uri = state.mediaInfo.uri ?: return
        if (state.videoExportState.isExporting) return

        videoExportJob = viewModelScope.launch {
            val startMs = System.currentTimeMillis()
            val tempOut = File(repository.getTempDir(), "clean_video_${startMs}.mp4")
            _studioState.update {
                it.copy(
                    videoExportState = VideoExportState(
                        isExporting = true,
                        progress = 0.01f,
                        statusText = "Preparing offline GPU video pipeline..."
                    )
                )
            }
            try {
                val res = VideoWatermarkProcessor.processVideo(
                    context = app,
                    inputUri = uri,
                    outputFile = tempOut,
                    boxes = state.boxes,
                    featherPx = state.config.featherPx,
                    smartMask = state.config.maskMode == WatermarkMaskMode.SMART_TEXT_LOGO,
                    onProgress = { pct, label ->
                        _studioState.update { s ->
                            s.copy(
                                videoExportState = s.videoExportState.copy(
                                    progress = pct,
                                    statusText = label,
                                    elapsedMs = System.currentTimeMillis() - startMs
                                )
                            )
                        }
                    }
                )
                val elapsed = System.currentTimeMillis() - startMs
                val saved = repository.saveCleanedVideo(
                    tempVideoFile = res.outputFile,
                    baseName = state.mediaInfo.fileName.substringBeforeLast('.').ifBlank { "video" },
                    width = res.width,
                    height = res.height,
                    engineMode = "GPU Shader",
                    processingTimeMs = elapsed
                )
                _studioState.update {
                    it.copy(
                        videoExportState = VideoExportState(isExporting = false, progress = 1f),
                        snackbarMessage = "Saved cleaned video ${saved.fileName} to Movies & Vault!"
                    )
                }
            } catch (e: Exception) {
                tempOut.delete()
                _studioState.update {
                    it.copy(
                        videoExportState = VideoExportState(),
                        snackbarMessage = "Video export failed: ${e.message ?: "Unsupported codec"}"
                    )
                }
            }
        }
    }

    fun cancelVideoExport() {
        videoExportJob?.cancel()
        _studioState.update {
            it.copy(
                videoExportState = VideoExportState(),
                snackbarMessage = "Video export cancelled."
            )
        }
    }

    fun clearStudioMedia() {
        videoExportJob?.cancel()
        previewJob?.cancel()
        _studioState.update {
            StudioUiState(neuralModelState = onnxMiganInpainter.modelState.value)
        }
    }

    // --- Unified Multi-Platform Turbo Downloader Actions ---

    fun updateUrlInput(url: String) {
        val detected = if (url.trim().startsWith("http", ignoreCase = true)) {
            SocialMediaExtractor.detectPlatform(url)
        } else null
        _downloaderState.update {
            it.copy(
                urlInput = url,
                detectedPlatform = detected,
                errorMessage = null
            )
        }
    }

    fun setStreamsCount(streams: Int) {
        _downloaderState.update { it.copy(streamsCount = streams.coerceIn(2, 10)) }
    }

    fun analyzeUrl() {
        val url = _downloaderState.value.urlInput.trim()
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            _downloaderState.update {
                it.copy(errorMessage = "Paste a valid https:// link from MEGA, YouTube, TikTok, IG, FB, or Pinterest.")
            }
            return
        }

        val platform = SocialMediaExtractor.detectPlatform(url)
        viewModelScope.launch {
            _downloaderState.update {
                it.copy(
                    detectedPlatform = platform,
                    isAnalyzing = true,
                    errorMessage = null,
                    resolvedMegaFile = null,
                    folderFiles = emptyList(),
                    folderId = null,
                    socialExtract = null
                )
            }

            if (platform == SocialPlatform.MEGA) {
                when (val res = megaApiClient.analyzeLink(url)) {
                    is MegaAnalysisResult.SingleFileReady -> {
                        _downloaderState.update {
                            it.copy(isAnalyzing = false, resolvedMegaFile = res.file)
                        }
                    }
                    is MegaAnalysisResult.FolderReady -> {
                        _downloaderState.update {
                            it.copy(
                                isAnalyzing = false,
                                folderId = res.folderId,
                                folderFiles = res.files
                            )
                        }
                    }
                    is MegaAnalysisResult.Error -> {
                        _downloaderState.update {
                            it.copy(isAnalyzing = false, errorMessage = res.message)
                        }
                    }
                }
            } else {
                socialExtractor.extract(url)
                    .onSuccess { extracted ->
                        _downloaderState.update {
                            it.copy(isAnalyzing = false, socialExtract = extracted)
                        }
                    }
                    .onFailure { err ->
                        _downloaderState.update {
                            it.copy(
                                isAnalyzing = false,
                                errorMessage = err.message ?: "Failed to extract media from ${platform.displayName}."
                            )
                        }
                    }
            }
        }
    }

    fun startResolvedMegaDownload() {
        val state = _downloaderState.value
        val file = state.resolvedMegaFile ?: return
        megaDownloader.startSingleFileDownload(
            resolved = file,
            originalUrl = state.urlInput.trim(),
            streamsCount = state.streamsCount
        )
        _downloaderState.update { it.copy(resolvedMegaFile = null, urlInput = "", detectedPlatform = null) }
    }

    fun downloadFolderEntry(entry: MegaFolderEntry) {
        val state = _downloaderState.value
        val folderId = state.folderId ?: return
        viewModelScope.launch {
            _downloaderState.update { it.copy(isAnalyzing = true, errorMessage = null) }
            val result = megaApiClient.resolveFolderFileDownloadUrl(
                folderId = folderId,
                nodeId = entry.nodeId,
                rawKeyBase64 = entry.rawKeyBase64,
                knownFileName = entry.fileName
            )
            result.onSuccess { resolved ->
                megaDownloader.startSingleFileDownload(
                    resolved = resolved,
                    originalUrl = state.urlInput.trim(),
                    streamsCount = state.streamsCount
                )
                _downloaderState.update { it.copy(isAnalyzing = false) }
            }.onFailure { err ->
                _downloaderState.update {
                    it.copy(isAnalyzing = false, errorMessage = err.message ?: "Could not start folder file.")
                }
            }
        }
    }

    fun startSocialStreamDownload(stream: MediaStreamOption) {
        val state = _downloaderState.value
        val extracted = state.socialExtract ?: return
        httpDownloader.startSocialDownload(
            platform = extracted.platform,
            title = extracted.title,
            originalUrl = extracted.originalUrl,
            stream = stream,
            streamsCount = state.streamsCount
        )
        _downloaderState.update {
            it.copy(socialExtract = null, urlInput = "", detectedPlatform = null)
        }
    }

    fun pauseDownload(task: DownloadTaskEntity) {
        if (task.platform == SocialPlatform.MEGA.name) {
            megaDownloader.pauseDownload(task.id)
        } else {
            httpDownloader.pauseDownload(task.id)
        }
    }

    fun resumeDownload(task: DownloadTaskEntity) {
        val streams = _downloaderState.value.streamsCount
        if (task.platform == SocialPlatform.MEGA.name) {
            megaDownloader.resumeDownload(task.id, streams)
        } else {
            httpDownloader.resumeDownload(task, streams)
        }
    }

    fun deleteDownload(task: DownloadTaskEntity) {
        if (task.platform == SocialPlatform.MEGA.name) {
            megaDownloader.cancelAndDelete(task)
        } else {
            httpDownloader.cancelAndDelete(task)
        }
    }

    fun clearCompletedDownloads() {
        viewModelScope.launch { repository.clearCompletedDownloads() }
    }

    fun deleteVaultItem(item: VaultMediaEntity) {
        viewModelScope.launch { repository.deleteVaultItem(item) }
    }

    fun createShareIntent(localPath: String, mimeType: String) =
        repository.createShareIntent(localPath, mimeType)

    fun createOpenIntent(localPath: String, mimeType: String) =
        repository.createOpenIntent(localPath, mimeType)

    private fun queryFileName(uri: Uri): String? {
        return try {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            uri.lastPathSegment
        }
    }
}
