package com.example.data.local

enum class DownloadStatus {
    QUEUED,
    ANALYZING,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED
}

enum class VaultMediaType {
    IMAGE,
    VIDEO,
    AUDIO
}

data class DownloadTaskEntity(
    val id: String,
    val megaUrl: String,
    val fileId: String,
    val nodeId: String?,
    val folderId: String?,
    val rawKeyBase64: String,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val status: String = DownloadStatus.QUEUED.name,
    val speedBytesPerSec: Long = 0L,
    val streamsCount: Int = 6,
    val localPath: String? = null,
    val contentUri: String? = null,
    val errorMessage: String? = null,
    val platform: String = "MEGA",
    val createdAt: Long = System.currentTimeMillis()
)

data class VaultMediaEntity(
    val id: Long = 0L,
    val fileName: String,
    val mediaType: String,
    val engineMode: String,
    val processingTimeMs: Long,
    val width: Int,
    val height: Int,
    val localPath: String,
    val contentUri: String?,
    val createdAt: Long = System.currentTimeMillis()
)
