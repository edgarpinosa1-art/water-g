package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddBox
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.engine.ai.NeuralModelState
import com.example.engine.inpaint.InpaintEngineMode
import com.example.engine.inpaint.LoadedMediaKind
import com.example.engine.inpaint.NormalizedBox
import com.example.engine.inpaint.WatermarkMaskMode
import com.example.ui.StudioUiState
import com.example.ui.components.InteractiveWatermarkCanvas
import kotlin.math.roundToInt

@Composable
fun WatermarkStudioScreen(
    state: StudioUiState,
    onLoadMediaUri: (Uri) -> Unit,
    onLoadDemoSample: () -> Unit,
    onSeekVideoFrame: (Long) -> Unit,
    onBoxUpdated: (NormalizedBox) -> Unit,
    onBoxSelected: (String) -> Unit,
    onNudgeBox: (Float, Float) -> Unit,
    onResizeBox: (Float, Float) -> Unit,
    onAddBox: () -> Unit,
    onRemoveSelectedBox: () -> Unit,
    onResetToOriginal: () -> Unit,
    onSetEngineMode: (InpaintEngineMode) -> Unit,
    onDownloadNeuralModel: () -> Unit,
    onImportNeuralModel: (Uri) -> Unit,
    onSetMaskMode: (WatermarkMaskMode) -> Unit,
    onSetFeatherPx: (Int) -> Unit,
    onToggleBeforeAfter: (Boolean) -> Unit,
    onRunPreview: () -> Unit,
    onExportMedia: () -> Unit,
    onCancelVideoExport: () -> Unit,
    onClearMedia: () -> Unit,
    modifier: Modifier = Modifier
) {
    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let(onLoadMediaUri) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let(onLoadMediaUri) }

    val anyFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(onLoadMediaUri) }

    val onnxFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(onImportNeuralModel) }

    if (state.mediaInfo.kind != LoadedMediaKind.NONE && state.originalBitmap != null) {
        BackHandler {
            onClearMedia()
        }
    }

    if (state.mediaInfo.kind == LoadedMediaKind.NONE || state.originalBitmap == null) {
        StudioEmptyLanding(
            onPickImage = {
                imagePicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onPickVideo = {
                videoPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                )
            },
            onPickAnyFile = {
                anyFilePicker.launch(arrayOf("image/*", "video/*"))
            },
            onTrySample = onLoadDemoSample,
            isLoading = state.isProcessingFrame,
            modifier = modifier
        )
    } else {
        StudioWorkspace(
            state = state,
            onSeekVideoFrame = onSeekVideoFrame,
            onBoxUpdated = onBoxUpdated,
            onBoxSelected = onBoxSelected,
            onNudgeBox = onNudgeBox,
            onResizeBox = onResizeBox,
            onAddBox = onAddBox,
            onRemoveSelectedBox = onRemoveSelectedBox,
            onResetToOriginal = onResetToOriginal,
            onSetEngineMode = onSetEngineMode,
            onDownloadNeuralModel = onDownloadNeuralModel,
            onPickOnnxModel = { onnxFilePicker.launch(arrayOf("*/*")) },
            onSetMaskMode = onSetMaskMode,
            onSetFeatherPx = onSetFeatherPx,
            onToggleBeforeAfter = onToggleBeforeAfter,
            onRunPreview = onRunPreview,
            onExportMedia = onExportMedia,
            onCancelVideoExport = onCancelVideoExport,
            onClearMedia = onClearMedia,
            modifier = modifier
        )
    }
}

@Composable
private fun StudioEmptyLanding(
    onPickImage: () -> Unit,
    onPickVideo: () -> Unit,
    onPickAnyFile: () -> Unit,
    onTrySample: () -> Unit,
    isLoading: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Header + Offline Privacy Badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.studio_title),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.studio_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Offline Privacy Pill
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier.border(
                1.dp,
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f),
                RoundedCornerShape(999.dp)
            )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = "Offline private processing",
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "100% OFFLINE INPAINTING • ZERO UPLOADS",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }

        // Hero Preview Card with Try Sample CTA
        ElevatedCard(
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                    MaterialTheme.shapes.large
                )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_demo_sample_photo),
                    contentDescription = "Sample coastal scene",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.12f),
                                    Color(0xFF0A0D14).copy(alpha = 0.92f)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Drag & Resize Precision Box",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White
                    )
                    Text(
                        text = "Multi-scale Telea FMM + Exemplar Patch AI removes logos, dates & watermarks cleanly in milliseconds.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFCBD5E1)
                    )
                    Button(
                        onClick = onTrySample,
                        enabled = !isLoading,
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .testTag("try_sample_button")
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(8.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AutoFixHigh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(stringResource(R.string.try_sample))
                    }
                }
            }
        }

        // Media Format Pickers
        Text(
            text = "OPEN FROM DEVICE",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MediaPickerTile(
                title = stringResource(R.string.pick_image),
                subtitle = "JPG, PNG, WebP, HEIC",
                icon = Icons.Rounded.Image,
                accent = MaterialTheme.colorScheme.primary,
                onClick = onPickImage,
                modifier = Modifier
                    .weight(1f)
                    .testTag("pick_image_button")
            )
            MediaPickerTile(
                title = stringResource(R.string.pick_video),
                subtitle = "MP4, MKV, MOV, WebM",
                icon = Icons.Rounded.Movie,
                accent = MaterialTheme.colorScheme.secondary,
                onClick = onPickVideo,
                modifier = Modifier
                    .weight(1f)
                    .testTag("pick_video_button")
            )
        }

        OutlinedButton(
            onClick = onPickAnyFile,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("pick_any_file_button"),
            shape = MaterialTheme.shapes.medium
        ) {
            Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text("Browse Any Image or Video File (Files / Drive)")
        }

        // Engine specs summary
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
            ),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Dual AI Inpainting Engines",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "• Offline Neural AI (MI-GAN ONNX): Deep learning inpainting 100% on-device\n" +
                        "• Cloud Gemini AI: Generative reconstruction for complex backgrounds & portraits\n" +
                        "• PatchMatch & GPU Shader: Instant offline exemplar texture synthesis & video export",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun MediaPickerTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier
            .border(
                1.dp,
                accent.copy(alpha = 0.35f),
                MaterialTheme.shapes.medium
            )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                color = accent.copy(alpha = 0.14f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = accent,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun StudioWorkspace(
    state: StudioUiState,
    onSeekVideoFrame: (Long) -> Unit,
    onBoxUpdated: (NormalizedBox) -> Unit,
    onBoxSelected: (String) -> Unit,
    onNudgeBox: (Float, Float) -> Unit,
    onResizeBox: (Float, Float) -> Unit,
    onAddBox: () -> Unit,
    onRemoveSelectedBox: () -> Unit,
    onResetToOriginal: () -> Unit,
    onSetEngineMode: (InpaintEngineMode) -> Unit,
    onDownloadNeuralModel: () -> Unit,
    onPickOnnxModel: () -> Unit,
    onSetMaskMode: (WatermarkMaskMode) -> Unit,
    onSetFeatherPx: (Int) -> Unit,
    onToggleBeforeAfter: (Boolean) -> Unit,
    onRunPreview: () -> Unit,
    onExportMedia: () -> Unit,
    onCancelVideoExport: () -> Unit,
    onClearMedia: () -> Unit,
    modifier: Modifier = Modifier
) {
    val info = state.mediaInfo
    val bitmap = state.originalBitmap ?: return

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        val isWide = maxWidth >= 680.dp

        if (isWide) {
            // Canonical Tablet / Foldable Side-by-Side Workspace
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1.45f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    WorkspaceTopHeader(
                        fileName = info.fileName,
                        dims = "${info.width}×${info.height}",
                        isVideo = info.kind == LoadedMediaKind.VIDEO,
                        lastProcessMs = state.lastProcessMs,
                        onClose = onClearMedia
                    )
                    InteractiveWatermarkCanvas(
                        originalBitmap = bitmap,
                        processedBitmap = state.processedBitmap,
                        boxes = state.boxes,
                        selectedBoxId = state.selectedBoxId,
                        showBeforeAfterSlider = state.showBeforeAfterSlider,
                        onBoxUpdated = onBoxUpdated,
                        onBoxSelected = onBoxSelected,
                        modifier = Modifier.weight(1f)
                    )
                    if (info.kind == LoadedMediaKind.VIDEO && info.durationMs > 0L) {
                        VideoScrubberBar(
                            positionMs = state.videoPositionMs,
                            durationMs = info.durationMs,
                            onSeek = onSeekVideoFrame
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    WorkspaceControlsPanel(
                        state = state,
                        onNudgeBox = onNudgeBox,
                        onResizeBox = onResizeBox,
                        onAddBox = onAddBox,
                        onRemoveSelectedBox = onRemoveSelectedBox,
                        onResetToOriginal = onResetToOriginal,
                        onSetEngineMode = onSetEngineMode,
                        onDownloadNeuralModel = onDownloadNeuralModel,
                        onPickOnnxModel = onPickOnnxModel,
                        onSetMaskMode = onSetMaskMode,
                        onSetFeatherPx = onSetFeatherPx,
                        onToggleBeforeAfter = onToggleBeforeAfter,
                        onRunPreview = onRunPreview,
                        onExportMedia = onExportMedia,
                        onCancelVideoExport = onCancelVideoExport
                    )
                }
            }
        } else {
            // Mobile Portrait Layout: Generous canvas on top, compact scrollable controls, pinned primary CTAs
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                WorkspaceTopHeader(
                    fileName = info.fileName,
                    dims = "${info.width}×${info.height}",
                    isVideo = info.kind == LoadedMediaKind.VIDEO,
                    lastProcessMs = state.lastProcessMs,
                    onClose = onClearMedia
                )

                InteractiveWatermarkCanvas(
                    originalBitmap = bitmap,
                    processedBitmap = state.processedBitmap,
                    boxes = state.boxes,
                    selectedBoxId = state.selectedBoxId,
                    showBeforeAfterSlider = state.showBeforeAfterSlider,
                    onBoxUpdated = onBoxUpdated,
                    onBoxSelected = onBoxSelected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .heightIn(min = 220.dp)
                )

                if (info.kind == LoadedMediaKind.VIDEO && info.durationMs > 0L) {
                    VideoScrubberBar(
                        positionMs = state.videoPositionMs,
                        durationMs = info.durationMs,
                        onSeek = onSeekVideoFrame
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 204.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WorkspaceSecondaryControls(
                        state = state,
                        onNudgeBox = onNudgeBox,
                        onResizeBox = onResizeBox,
                        onAddBox = onAddBox,
                        onRemoveSelectedBox = onRemoveSelectedBox,
                        onResetToOriginal = onResetToOriginal,
                        onSetEngineMode = onSetEngineMode,
                        onDownloadNeuralModel = onDownloadNeuralModel,
                        onPickOnnxModel = onPickOnnxModel,
                        onSetMaskMode = onSetMaskMode,
                        onSetFeatherPx = onSetFeatherPx,
                        onToggleBeforeAfter = onToggleBeforeAfter
                    )
                }

                WorkspacePrimaryActions(
                    state = state,
                    onRunPreview = onRunPreview,
                    onExportMedia = onExportMedia,
                    onCancelVideoExport = onCancelVideoExport
                )
            }
        }
    }
}

@Composable
private fun WorkspaceTopHeader(
    fileName: String,
    dims: String,
    isVideo: Boolean,
    lastProcessMs: Long?,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (isVideo) Icons.Rounded.VideoFile else Icons.Rounded.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = dims,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (lastProcessMs != null) {
                        Text(
                            text = "• ${lastProcessMs} ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }
        }

        IconButton(
            onClick = onClose,
            modifier = Modifier.testTag("close_media_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Close media"
            )
        }
    }
}

@Composable
private fun VideoScrubberBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = formatDurationMs(positionMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Slider(
                value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                onValueChange = { onSeek(it.toLong()) },
                valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
            )
            Text(
                text = formatDurationMs(durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun WorkspaceControlsPanel(
    state: StudioUiState,
    onNudgeBox: (Float, Float) -> Unit,
    onResizeBox: (Float, Float) -> Unit,
    onAddBox: () -> Unit,
    onRemoveSelectedBox: () -> Unit,
    onResetToOriginal: () -> Unit,
    onSetEngineMode: (InpaintEngineMode) -> Unit,
    onDownloadNeuralModel: () -> Unit,
    onPickOnnxModel: () -> Unit,
    onSetMaskMode: (WatermarkMaskMode) -> Unit,
    onSetFeatherPx: (Int) -> Unit,
    onToggleBeforeAfter: (Boolean) -> Unit,
    onRunPreview: () -> Unit,
    onExportMedia: () -> Unit,
    onCancelVideoExport: () -> Unit
) {
    WorkspaceSecondaryControls(
        state = state,
        onNudgeBox = onNudgeBox,
        onResizeBox = onResizeBox,
        onAddBox = onAddBox,
        onRemoveSelectedBox = onRemoveSelectedBox,
        onResetToOriginal = onResetToOriginal,
        onSetEngineMode = onSetEngineMode,
        onDownloadNeuralModel = onDownloadNeuralModel,
        onPickOnnxModel = onPickOnnxModel,
        onSetMaskMode = onSetMaskMode,
        onSetFeatherPx = onSetFeatherPx,
        onToggleBeforeAfter = onToggleBeforeAfter
    )
    WorkspacePrimaryActions(
        state = state,
        onRunPreview = onRunPreview,
        onExportMedia = onExportMedia,
        onCancelVideoExport = onCancelVideoExport
    )
}

@Composable
private fun WorkspaceSecondaryControls(
    state: StudioUiState,
    onNudgeBox: (Float, Float) -> Unit,
    onResizeBox: (Float, Float) -> Unit,
    onAddBox: () -> Unit,
    onRemoveSelectedBox: () -> Unit,
    onResetToOriginal: () -> Unit,
    onSetEngineMode: (InpaintEngineMode) -> Unit,
    onDownloadNeuralModel: () -> Unit,
    onPickOnnxModel: () -> Unit,
    onSetMaskMode: (WatermarkMaskMode) -> Unit,
    onSetFeatherPx: (Int) -> Unit,
    onToggleBeforeAfter: (Boolean) -> Unit
) {
    val isVideo = state.mediaInfo.kind == LoadedMediaKind.VIDEO
    var showFineTune by remember { mutableStateOf(false) }

    // Box management toolbar (concise labels + end breathing room so nothing clips)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilledTonalButton(
            onClick = onAddBox,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier
                .height(36.dp)
                .testTag("add_box_button")
        ) {
            Icon(Icons.Rounded.AddBox, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(5.dp))
            Text("Box (${state.boxes.size}/4)", maxLines = 1)
        }

        if (state.boxes.size > 1) {
            OutlinedButton(
                onClick = onRemoveSelectedBox,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier
                    .height(36.dp)
                    .testTag("remove_box_button")
            ) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Delete", maxLines = 1)
            }
        }

        FilterChip(
            selected = showFineTune,
            onClick = { showFineTune = !showFineTune },
            label = { Text("Adjust", maxLines = 1) },
            leadingIcon = {
                Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
            },
            modifier = Modifier
                .height(36.dp)
                .testTag("fine_tune_toggle_chip")
        )

        if (state.processedBitmap != null) {
            FilterChip(
                selected = state.showBeforeAfterSlider,
                onClick = { onToggleBeforeAfter(!state.showBeforeAfterSlider) },
                label = { Text("Compare", maxLines = 1) },
                leadingIcon = {
                    Icon(Icons.Rounded.Compare, contentDescription = null, modifier = Modifier.size(16.dp))
                },
                modifier = Modifier
                    .height(36.dp)
                    .testTag("compare_toggle_chip")
            )

            OutlinedButton(
                onClick = onResetToOriginal,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier
                    .height(36.dp)
                    .testTag("reset_original_button")
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Original", maxLines = 1)
            }
        }
        Spacer(Modifier.width(8.dp))
    }

    AnimatedVisibility(visible = showFineTune) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                    MaterialTheme.shapes.small
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val moveStep = 0.008f
                val sizeStep = 0.015f
                FineTuneIconButton(
                    icon = Icons.Rounded.KeyboardArrowLeft,
                    desc = "Move left",
                    onClick = { onNudgeBox(-moveStep, 0f) }
                )
                FineTuneIconButton(
                    icon = Icons.Rounded.KeyboardArrowUp,
                    desc = "Move up",
                    onClick = { onNudgeBox(0f, -moveStep) }
                )
                FineTuneIconButton(
                    icon = Icons.Rounded.KeyboardArrowDown,
                    desc = "Move down",
                    onClick = { onNudgeBox(0f, moveStep) }
                )
                FineTuneIconButton(
                    icon = Icons.Rounded.KeyboardArrowRight,
                    desc = "Move right",
                    onClick = { onNudgeBox(moveStep, 0f) }
                )
                Spacer(Modifier.width(4.dp))
                FineTuneTextChip("W-", onClick = { onResizeBox(-sizeStep, 0f) })
                FineTuneTextChip("W+", onClick = { onResizeBox(sizeStep, 0f) })
                FineTuneTextChip("H-", onClick = { onResizeBox(0f, -sizeStep) })
                FineTuneTextChip("H+", onClick = { onResizeBox(0f, sizeStep) })
            }
        }
    }

    // Compact AI Engine & Edge Blend Card
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                MaterialTheme.shapes.medium
            )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isVideo) "AI ENGINE (GPU EXPORT + FRAME AI)" else "AI INPAINTING ENGINE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Feather ${state.config.featherPx}px",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                InpaintEngineMode.entries.forEach { mode ->
                    val selected = state.config.mode == mode
                    FilterChip(
                        selected = selected,
                        onClick = { onSetEngineMode(mode) },
                        leadingIcon = when (mode) {
                            InpaintEngineMode.OFFLINE_NEURAL_AI -> {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.Memory,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                            InpaintEngineMode.CLOUD_GEMINI_AI -> {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.CloudQueue,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                            else -> null
                        },
                        label = { Text(mode.shortLabel, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = if (mode.isOffline) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.tertiaryContainer
                            },
                            selectedLabelColor = if (mode.isOffline) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.tertiary
                            }
                        ),
                        modifier = Modifier
                            .height(32.dp)
                            .testTag("engine_mode_${mode.name.lowercase()}")
                    )
                }
            }

            if (state.config.mode == InpaintEngineMode.OFFLINE_NEURAL_AI) {
                NeuralModelStatusBar(
                    modelState = state.neuralModelState,
                    onDownload = onDownloadNeuralModel,
                    onImportOnnx = onPickOnnxModel
                )
            } else if (state.config.mode == InpaintEngineMode.CLOUD_GEMINI_AI) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.4f),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudQueue,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Gemini Nano Banana 2.1 • Cloud AI (sends watermark region only)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Mask:",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                WatermarkMaskMode.entries.forEach { mMode ->
                    FilterChip(
                        selected = state.config.maskMode == mMode,
                        onClick = { onSetMaskMode(mMode) },
                        label = { Text(mMode.shortLabel, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.secondary
                        ),
                        modifier = Modifier
                            .height(32.dp)
                            .testTag("mask_mode_${mMode.name.lowercase()}")
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Edge Blend",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = state.config.featherPx.toFloat(),
                    onValueChange = { onSetFeatherPx(it.roundToInt()) },
                    valueRange = 0f..14f,
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                )
            }
        }
    }
}

@Composable
private fun NeuralModelStatusBar(
    modelState: NeuralModelState,
    onDownload: () -> Unit,
    onImportOnnx: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth()
    ) {
        when (modelState) {
            is NeuralModelState.Ready -> {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(15.dp)
                    )
                    val mb = modelState.sizeBytes / (1024f * 1024f)
                    Text(
                        text = "MI-GAN Ready (%.1f MB) • 100%% Offline ONNX".format(mb),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
            is NeuralModelState.Downloading -> {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val dlMb = modelState.downloadedBytes / (1024f * 1024f)
                    val totalMb = modelState.totalBytes / (1024f * 1024f)
                    Text(
                        text = "Downloading MI-GAN ONNX (%.1f / %.1f MB)...".format(dlMb, totalMb),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    LinearProgressIndicator(
                        progress = { modelState.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                }
            }
            is NeuralModelState.NotDownloaded,
            is NeuralModelState.Error -> {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val msg = if (modelState is NeuralModelState.Error) {
                        modelState.message
                    } else {
                        "Open-source MI-GAN (~28 MB) runs 100% offline once downloaded."
                    }
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (modelState is NeuralModelState.Error) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = onDownload,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier
                                .height(32.dp)
                                .testTag("download_migan_button")
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Download ~28MB", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = onImportOnnx,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier
                                .height(32.dp)
                                .testTag("import_onnx_button")
                        ) {
                            Text("Import .onnx", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspacePrimaryActions(
    state: StudioUiState,
    onRunPreview: () -> Unit,
    onExportMedia: () -> Unit,
    onCancelVideoExport: () -> Unit
) {
    val isVideo = state.mediaInfo.kind == LoadedMediaKind.VIDEO

    AnimatedVisibility(visible = state.videoExportState.isExporting) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp)
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = state.videoExportState.statusText,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "${(state.videoExportState.progress * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                LinearProgressIndicator(
                    progress = { state.videoExportState.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onCancelVideoExport) {
                        Text("Cancel Export", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        FilledTonalButton(
            onClick = onRunPreview,
            enabled = !state.isProcessingFrame && !state.videoExportState.isExporting,
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("remove_watermark_button"),
            shape = MaterialTheme.shapes.medium
        ) {
            if (state.isProcessingFrame) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(8.dp))
                Text("Cleaning...", maxLines = 1)
            } else {
                Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (isVideo) "Preview Frame" else "Remove Now", maxLines = 1)
            }
        }

        Button(
            onClick = onExportMedia,
            enabled = !state.isProcessingFrame && !state.videoExportState.isExporting,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary
            ),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("export_media_button"),
            shape = MaterialTheme.shapes.medium
        ) {
            Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (isVideo) "Export Video" else "Save Clean", maxLines = 1)
        }
    }
}

private fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "%02d:%02d".format(mins, secs)
}

@Composable
private fun FineTuneIconButton(
    icon: ImageVector,
    desc: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.size(36.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = desc,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun FineTuneTextChip(
    label: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.height(36.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 10.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.secondary
            )
        }
    }
}
