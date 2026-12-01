package com.example.engine.mega

import android.content.Context
import com.example.data.local.ClearCutRepository
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

/**
 * Multi-stream parallel HTTP Range downloader + random-access AES-128-CTR decryptor
 * designed to saturate device bandwidth instead of MEGA's single-stream throttle.
 */
class MegaTurboDownloader(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val megaApiClient: MegaApiClient,
    private val repository: ClearCutRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    data class ByteChunk(
        val index: Int,
        val start: Long,
        val endInclusive: Long
    )

    fun startSingleFileDownload(
        resolved: MegaResolvedFile,
        originalUrl: String,
        streamsCount: Int = 6
    ): String {
        val taskId = UUID.randomUUID().toString()
        val task = DownloadTaskEntity(
            id = taskId,
            megaUrl = originalUrl,
            fileId = resolved.fileId,
            nodeId = resolved.nodeId,
            folderId = resolved.folderId,
            rawKeyBase64 = resolved.rawKeyBase64,
            fileName = sanitizeFileName(resolved.fileName),
            mimeType = resolved.mimeType,
            totalBytes = resolved.sizeBytes,
            downloadedBytes = 0L,
            status = DownloadStatus.DOWNLOADING.name,
            streamsCount = streamsCount.coerceIn(1, 10)
        )
        launchDownloadJob(task, initialUrl = resolved.downloadUrl)
        return taskId
    }

    fun resumeDownload(taskId: String, streamsCount: Int? = null) {
        if (activeJobs[taskId]?.isActive == true) return
        scope.launch {
            val task = repository.getDownloadById(taskId) ?: return@launch
            val updated = task.copy(
                status = DownloadStatus.ANALYZING.name,
                streamsCount = (streamsCount ?: task.streamsCount).coerceIn(1, 10),
                errorMessage = null
            )
            repository.upsertDownload(updated)
            launchDownloadJob(updated, initialUrl = null)
        }
    }

    fun pauseDownload(taskId: String) {
        activeJobs.remove(taskId)?.cancel()
        scope.launch {
            val task = repository.getDownloadById(taskId) ?: return@launch
            if (task.status == DownloadStatus.DOWNLOADING.name ||
                task.status == DownloadStatus.ANALYZING.name
            ) {
                repository.upsertDownload(
                    task.copy(status = DownloadStatus.PAUSED.name, speedBytesPerSec = 0L)
                )
            }
        }
    }

    fun cancelAndDelete(task: DownloadTaskEntity) {
        activeJobs.remove(task.id)?.cancel()
        scope.launch {
            repository.deleteDownload(task)
        }
    }

    private fun launchDownloadJob(initialTask: DownloadTaskEntity, initialUrl: String?) {
        val job = scope.launch {
            var task = initialTask
            repository.upsertDownload(task)

            try {
                // Obtain fresh CDN download URL if resuming (MEGA CDN URLs expire periodically)
                val cdnUrl = initialUrl ?: refreshCdnUrl(task)
                val totalBytes = task.totalBytes
                val rawKey = MegaCrypto.decodeBase64Url(task.rawKeyBase64)
                val keyMaterial = MegaCrypto.deriveFileKeyMaterial(rawKey)

                val partFile = File(repository.getTempDir(), "${task.id}.part")
                val stateFile = File(repository.getTempDir(), "${task.id}.chunks")

                val chunks = buildAlignedChunks(totalBytes, task.streamsCount)
                val completedChunks = loadCompletedChunks(stateFile, chunks.size)

                // Pre-allocate RandomAccessFile safely
                RandomAccessFile(partFile, "rw").use { raf ->
                    if (raf.length() != totalBytes) {
                        raf.setLength(totalBytes)
                    }
                }

                val alreadyBytes = chunks.indices
                    .filter { completedChunks[it] }
                    .sumOf { chunks[it].endInclusive - chunks[it].start + 1L }

                val totalDownloaded = AtomicLong(alreadyBytes)
                val windowBytes = AtomicLong(0L)

                // Speed & DB progress ticker
                val tickerJob = launch {
                    var lastTickMs = System.currentTimeMillis()
                    while (isActive) {
                        delay(300)
                        val now = System.currentTimeMillis()
                        val elapsedMs = (now - lastTickMs).coerceAtLeast(1L)
                        lastTickMs = now
                        val delta = windowBytes.getAndSet(0L)
                        val speed = (delta * 1000L) / elapsedMs
                        val currentBytes = totalDownloaded.get().coerceAtMost(totalBytes)
                        task = task.copy(
                            downloadedBytes = currentBytes,
                            speedBytesPerSec = speed,
                            status = DownloadStatus.DOWNLOADING.name
                        )
                        repository.upsertDownload(task)
                    }
                }

                try {
                    val semaphore = Semaphore(task.streamsCount)
                    val stateLock = Any()

                    val workers = chunks.filter { !completedChunks[it.index] }.map { chunk ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                downloadAndDecryptChunk(
                                    cdnUrl = cdnUrl,
                                    chunk = chunk,
                                    keyMaterial = keyMaterial,
                                    partFile = partFile,
                                    onBytesProgress = { delta ->
                                        totalDownloaded.addAndGet(delta)
                                        windowBytes.addAndGet(delta)
                                    }
                                )
                                synchronized(stateLock) {
                                    completedChunks[chunk.index] = true
                                    saveCompletedChunks(stateFile, completedChunks)
                                }
                            }
                        }
                    }
                    workers.awaitAll()
                } finally {
                    tickerJob.cancel()
                }

                // Finalize into Downloads dir + MediaStore
                val finalFile = uniqueOutputFile(repository.getDownloadsDir(), task.fileName)
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                stateFile.delete()

                val mediaStoreUri = repository.exportFileToDownloadsMediaStore(
                    sourceFile = finalFile,
                    fileName = finalFile.name,
                    mimeType = task.mimeType
                )

                repository.upsertDownload(
                    task.copy(
                        downloadedBytes = totalBytes,
                        speedBytesPerSec = 0L,
                        status = DownloadStatus.COMPLETED.name,
                        localPath = finalFile.absolutePath,
                        contentUri = mediaStoreUri?.toString(),
                        errorMessage = null
                    )
                )
            } catch (_: CancellationException) {
                // Paused or cancelled cleanly
            } catch (e: Exception) {
                repository.upsertDownload(
                    task.copy(
                        status = DownloadStatus.FAILED.name,
                        speedBytesPerSec = 0L,
                        errorMessage = e.message ?: "Download failed."
                    )
                )
            } finally {
                activeJobs.remove(task.id)
            }
        }
        activeJobs[initialTask.id] = job
    }

    private suspend fun refreshCdnUrl(task: DownloadTaskEntity): String {
        return if (!task.folderId.isNullOrBlank() && !task.nodeId.isNullOrBlank()) {
            megaApiClient.resolveFolderFileDownloadUrl(
                folderId = task.folderId,
                nodeId = task.nodeId,
                rawKeyBase64 = task.rawKeyBase64,
                knownFileName = task.fileName
            ).getOrThrow().downloadUrl
        } else {
            when (val res = megaApiClient.analyzeLink(task.megaUrl)) {
                is MegaAnalysisResult.SingleFileReady -> res.file.downloadUrl
                is MegaAnalysisResult.Error -> throw IllegalStateException(res.message)
                else -> throw IllegalStateException("Unexpected folder response for single file.")
            }
        }
    }

    private fun downloadAndDecryptChunk(
        cdnUrl: String,
        chunk: ByteChunk,
        keyMaterial: MegaFileKeyMaterial,
        partFile: File,
        onBytesProgress: (Long) -> Unit
    ) {
        val expectedLen = chunk.endInclusive - chunk.start + 1L
        var attempt = 0
        var lastError: Exception? = null

        while (attempt < 3) {
            attempt++
            var chunkWritten = 0L
            try {
                // MEGA CDN natively serves exact byte ranges via URL suffix `/start-end` (HTTP 200)
                // and also supports HTTP Range header. Using `/start-end` avoids 200-full-file traps!
                val useSuffix = attempt == 1
                val targetUrl = if (useSuffix) {
                    "${cdnUrl.trimEnd('/')}/${chunk.start}-${chunk.endInclusive}"
                } else {
                    cdnUrl
                }
                val reqBuilder = Request.Builder()
                    .url(targetUrl)
                    .header("Accept-Encoding", "identity")
                if (!useSuffix) {
                    reqBuilder.header("Range", "bytes=${chunk.start}-${chunk.endInclusive}")
                }

                okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("CDN HTTP ${resp.code}")
                    }
                    if (!useSuffix && chunk.start > 0L && resp.code != 206) {
                        throw IllegalStateException("CDN ignored Range header (HTTP ${resp.code})")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty CDN chunk body")
                    val cipher = MegaCrypto.createCtrCipherAtOffset(keyMaterial, chunk.start)
                    val buffer = ByteArray(64 * 1024)

                    RandomAccessFile(partFile, "rw").use { raf ->
                        raf.seek(chunk.start)
                        body.byteStream().use { input ->
                            while (chunkWritten < expectedLen) {
                                val toRead = min(buffer.size.toLong(), expectedLen - chunkWritten).toInt()
                                val read = input.read(buffer, 0, toRead)
                                if (read == -1) break
                                val decrypted = cipher.update(buffer, 0, read)
                                if (decrypted != null && decrypted.isNotEmpty()) {
                                    raf.write(decrypted)
                                }
                                chunkWritten += read
                                onBytesProgress(read.toLong())
                            }
                            val tail = cipher.doFinal()
                            if (tail != null && tail.isNotEmpty()) {
                                raf.write(tail)
                            }
                        }
                    }
                }
                if (chunkWritten == expectedLen) return
                throw IllegalStateException("Incomplete chunk ($chunkWritten / $expectedLen)")
            } catch (e: Exception) {
                lastError = e
                // Roll back progress counter for this failed attempt before retrying
                if (chunkWritten > 0L) onBytesProgress(-chunkWritten)
                if (e is CancellationException) throw e
            }
        }
        throw lastError ?: IllegalStateException("Failed chunk ${chunk.index}")
    }

    private fun loadCompletedChunks(stateFile: File, count: Int): BooleanArray {
        val arr = BooleanArray(count)
        if (!stateFile.exists()) return arr
        runCatching {
            stateFile.readText().split(',').forEach { token ->
                val idx = token.trim().toIntOrNull()
                if (idx != null && idx in 0 until count) arr[idx] = true
            }
        }
        return arr
    }

    private fun saveCompletedChunks(stateFile: File, completed: BooleanArray) {
        val indices = completed.indices.filter { completed[it] }.joinToString(",")
        stateFile.writeText(indices)
    }

    private fun uniqueOutputFile(dir: File, desiredName: String): File {
        var candidate = File(dir, desiredName)
        if (!candidate.exists()) return candidate
        val stem = desiredName.substringBeforeLast('.', desiredName)
        val ext = desiredName.substringAfterLast('.', "")
        var idx = 1
        while (candidate.exists()) {
            val numbered = if (ext.isNotEmpty()) "${stem}_($idx).$ext" else "${stem}_($idx)"
            candidate = File(dir, numbered)
            idx++
        }
        return candidate
    }

    private fun sanitizeFileName(name: String): String {
        return name.replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "mega_download.bin" }
    }

    companion object {
        /**
         * Splits [totalBytes] into 16-byte-aligned chunks so AES-128-CTR decryption
         * is completely random-access across parallel streams.
         */
        fun buildAlignedChunks(totalBytes: Long, streamsCount: Int): List<ByteChunk> {
            if (totalBytes <= 0L) return emptyList()
            val rawChunkSize = when {
                totalBytes >= 16L * 1024L * 1024L -> 1024L * 1024L // 1 MB chunks for large files
                totalBytes >= 1024L * 1024L -> 512L * 1024L        // 512 KB chunks
                else -> maxOf(64L * 1024L, ((totalBytes / streamsCount.coerceAtLeast(1)) / 16L) * 16L)
            }
            // Guarantee exact 16-byte alignment
            val chunkSize = ((rawChunkSize + 15L) / 16L) * 16L

            val result = ArrayList<ByteChunk>()
            var offset = 0L
            var idx = 0
            while (offset < totalBytes) {
                val end = min(totalBytes - 1L, offset + chunkSize - 1L)
                result.add(ByteChunk(index = idx++, start = offset, endInclusive = end))
                offset = end + 1L
            }
            return result
        }
    }
}
