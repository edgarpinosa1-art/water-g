package com.example.engine.social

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
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

/**
 * Multi-stream parallel HTTP Range downloader for YouTube, TikTok, Instagram,
 * Facebook, Pinterest, and Direct URLs (with automatic single-stream fallback when
 * a CDN does not expose Content-Length / Accept-Ranges).
 */
class HttpTurboDownloader(
    private val okHttpClient: OkHttpClient,
    private val repository: ClearCutRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    fun startSocialDownload(
        platform: SocialPlatform,
        title: String,
        originalUrl: String,
        stream: MediaStreamOption,
        streamsCount: Int = 6
    ): String {
        val taskId = UUID.randomUUID().toString()
        val safeTitle = sanitizeFileName(title).take(60)
        val ext = stream.fileExtension.ifBlank { "mp4" }
        val fileName = if (safeTitle.endsWith(".$ext", ignoreCase = true)) safeTitle else "$safeTitle.$ext"

        val task = DownloadTaskEntity(
            id = taskId,
            megaUrl = originalUrl,
            fileId = stream.url, // stores direct CDN stream URL for HTTP tasks
            nodeId = null,
            folderId = null,
            rawKeyBase64 = "",
            fileName = fileName,
            mimeType = stream.mimeType,
            totalBytes = stream.sizeBytes ?: 0L,
            downloadedBytes = 0L,
            status = DownloadStatus.DOWNLOADING.name,
            streamsCount = streamsCount.coerceIn(1, 10),
            platform = platform.name
        )
        launchHttpDownload(task, stream.url, stream.headers)
        return taskId
    }

    fun resumeDownload(task: DownloadTaskEntity, streamsCount: Int) {
        if (activeJobs[task.id]?.isActive == true) return
        val updated = task.copy(
            status = DownloadStatus.DOWNLOADING.name,
            streamsCount = streamsCount.coerceIn(1, 10),
            errorMessage = null
        )
        launchHttpDownload(updated, task.fileId, emptyMap())
    }

    fun pauseDownload(taskId: String) {
        activeJobs.remove(taskId)?.cancel()
        scope.launch {
            val task = repository.getDownloadById(taskId) ?: return@launch
            if (task.status == DownloadStatus.DOWNLOADING.name) {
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

    private fun launchHttpDownload(
        initialTask: DownloadTaskEntity,
        streamUrl: String,
        headers: Map<String, String>
    ) {
        val job = scope.launch {
            var task = initialTask
            repository.upsertDownload(task)

            try {
                // Probe Content-Length & Range support
                val probe = probeRangeSupport(streamUrl, headers)
                val totalBytes = probe.contentLength ?: task.totalBytes
                if (totalBytes > 0L && totalBytes != task.totalBytes) {
                    task = task.copy(totalBytes = totalBytes)
                    repository.upsertDownload(task)
                }

                val partFile = File(repository.getTempDir(), "${task.id}.part")
                val stateFile = File(repository.getTempDir(), "${task.id}.chunks")

                val canParallel = probe.acceptsRanges && totalBytes >= 512L * 1024L && task.streamsCount > 1

                if (canParallel) {
                    downloadParallel(
                        initialTask = task,
                        streamUrl = streamUrl,
                        headers = headers,
                        totalBytes = totalBytes,
                        partFile = partFile,
                        stateFile = stateFile
                    )
                } else {
                    downloadSingleStream(
                        initialTask = task,
                        streamUrl = streamUrl,
                        headers = headers,
                        knownTotalBytes = totalBytes,
                        partFile = partFile
                    )
                }

                val finalFile = uniqueOutputFile(repository.getDownloadsDir(), task.fileName)
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                stateFile.delete()

                val finalSize = finalFile.length()
                val mediaUri = repository.exportFileToDownloadsMediaStore(
                    sourceFile = finalFile,
                    fileName = finalFile.name,
                    mimeType = task.mimeType
                )

                repository.upsertDownload(
                    task.copy(
                        totalBytes = finalSize,
                        downloadedBytes = finalSize,
                        speedBytesPerSec = 0L,
                        status = DownloadStatus.COMPLETED.name,
                        localPath = finalFile.absolutePath,
                        contentUri = mediaUri?.toString(),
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

    private suspend fun downloadParallel(
        initialTask: DownloadTaskEntity,
        streamUrl: String,
        headers: Map<String, String>,
        totalBytes: Long,
        partFile: File,
        stateFile: File
    ) {
        var task = initialTask
        val chunkSize = if (totalBytes >= 16L * 1024L * 1024L) 1024L * 1024L else 512L * 1024L
        val chunks = ArrayList<Pair<Long, Long>>()
        var offset = 0L
        while (offset < totalBytes) {
            val end = min(totalBytes - 1L, offset + chunkSize - 1L)
            chunks.add(offset to end)
            offset = end + 1L
        }

        val completed = BooleanArray(chunks.size)
        if (stateFile.exists()) {
            runCatching {
                stateFile.readText().split(',').forEach { token ->
                    val idx = token.trim().toIntOrNull()
                    if (idx != null && idx in completed.indices) completed[idx] = true
                }
            }
        }

        RandomAccessFile(partFile, "rw").use { raf ->
            if (raf.length() != totalBytes) raf.setLength(totalBytes)
        }

        val already = chunks.indices.filter { completed[it] }
            .sumOf { chunks[it].second - chunks[it].first + 1L }
        val totalDownloaded = AtomicLong(already)
        val windowBytes = AtomicLong(0L)

        val tickerJob = CoroutineScope(Dispatchers.IO).launch {
            var lastTick = System.currentTimeMillis()
            while (isActive) {
                delay(300)
                val now = System.currentTimeMillis()
                val elapsed = (now - lastTick).coerceAtLeast(1L)
                lastTick = now
                val speed = (windowBytes.getAndSet(0L) * 1000L) / elapsed
                task = task.copy(
                    downloadedBytes = totalDownloaded.get().coerceAtMost(totalBytes),
                    speedBytesPerSec = speed,
                    status = DownloadStatus.DOWNLOADING.name
                )
                repository.upsertDownload(task)
            }
        }

        try {
            val semaphore = Semaphore(task.streamsCount)
            val lock = Any()
            val workers = chunks.indices.filter { !completed[it] }.map { idx ->
                val (start, end) = chunks[idx]
                CoroutineScope(Dispatchers.IO).async {
                    semaphore.withPermit {
                        fetchHttpChunk(streamUrl, headers, start, end, partFile) { delta ->
                            totalDownloaded.addAndGet(delta)
                            windowBytes.addAndGet(delta)
                        }
                        synchronized(lock) {
                            completed[idx] = true
                            stateFile.writeText(
                                completed.indices.filter { completed[it] }.joinToString(",")
                            )
                        }
                    }
                }
            }
            workers.awaitAll()
        } finally {
            tickerJob.cancel()
        }
    }

    private fun fetchHttpChunk(
        url: String,
        headers: Map<String, String>,
        start: Long,
        endInclusive: Long,
        partFile: File,
        onBytes: (Long) -> Unit
    ) {
        val expected = endInclusive - start + 1L
        var attempt = 0
        var lastError: Exception? = null
        while (attempt < 3) {
            attempt++
            var written = 0L
            try {
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("Range", "bytes=$start-$endInclusive")
                    .header("Accept-Encoding", "identity")
                    .header("User-Agent", DEFAULT_UA)
                headers.forEach { (k, v) -> reqBuilder.header(k, v) }

                okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                    if (start > 0L && resp.code != 206) {
                        throw IllegalStateException("Server did not return partial range (HTTP ${resp.code})")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty body")
                    val buf = ByteArray(64 * 1024)
                    RandomAccessFile(partFile, "rw").use { raf ->
                        raf.seek(start)
                        body.byteStream().use { input ->
                            while (written < expected) {
                                val toRead = min(buf.size.toLong(), expected - written).toInt()
                                val n = input.read(buf, 0, toRead)
                                if (n == -1) break
                                raf.write(buf, 0, n)
                                written += n
                                onBytes(n.toLong())
                            }
                        }
                    }
                }
                if (written == expected) return
                throw IllegalStateException("Incomplete chunk ($written/$expected)")
            } catch (e: Exception) {
                lastError = e
                if (written > 0L) onBytes(-written)
                if (e is CancellationException) throw e
            }
        }
        throw lastError ?: IllegalStateException("Chunk download failed")
    }

    private suspend fun downloadSingleStream(
        initialTask: DownloadTaskEntity,
        streamUrl: String,
        headers: Map<String, String>,
        knownTotalBytes: Long,
        partFile: File
    ) {
        var task = initialTask
        val reqBuilder = Request.Builder()
            .url(streamUrl)
            .header("User-Agent", DEFAULT_UA)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }

        val downloaded = AtomicLong(0L)
        val window = AtomicLong(0L)
        val totalRef = AtomicLong(knownTotalBytes)

        val tickerJob = CoroutineScope(Dispatchers.IO).launch {
            var lastTick = System.currentTimeMillis()
            while (isActive) {
                delay(300)
                val now = System.currentTimeMillis()
                val elapsed = (now - lastTick).coerceAtLeast(1L)
                lastTick = now
                val speed = (window.getAndSet(0L) * 1000L) / elapsed
                task = task.copy(
                    totalBytes = totalRef.get(),
                    downloadedBytes = downloaded.get(),
                    speedBytesPerSec = speed,
                    streamsCount = 1,
                    status = DownloadStatus.DOWNLOADING.name
                )
                repository.upsertDownload(task)
            }
        }

        try {
            okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                val body = resp.body ?: throw IllegalStateException("Empty stream body")
                val len = body.contentLength()
                if (len > 0L) totalRef.set(len)
                val buf = ByteArray(64 * 1024)
                FileOutputStream(partFile).use { out ->
                    body.byteStream().use { input ->
                        while (true) {
                            val n = input.read(buf)
                            if (n == -1) break
                            out.write(buf, 0, n)
                            downloaded.addAndGet(n.toLong())
                            window.addAndGet(n.toLong())
                        }
                    }
                }
            }
        } finally {
            tickerJob.cancel()
        }
    }

    private data class RangeProbe(val acceptsRanges: Boolean, val contentLength: Long?)

    private fun probeRangeSupport(url: String, headers: Map<String, String>): RangeProbe {
        return runCatching {
            val builder = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-0")
                .header("User-Agent", DEFAULT_UA)
            headers.forEach { (k, v) -> builder.header(k, v) }
            okHttpClient.newCall(builder.build()).execute().use { resp ->
                if (resp.code == 206) {
                    val cr = resp.header("Content-Range") // bytes 0-0/123456
                    val total = cr?.substringAfterLast('/')?.toLongOrNull()
                    RangeProbe(acceptsRanges = true, contentLength = total)
                } else {
                    val len = resp.header("Content-Length")?.toLongOrNull()
                    RangeProbe(acceptsRanges = false, contentLength = len)
                }
            }
        }.getOrDefault(RangeProbe(acceptsRanges = false, contentLength = null))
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
        return name.replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "clearcut_media" }
    }

    companion object {
        private const val DEFAULT_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    }
}
