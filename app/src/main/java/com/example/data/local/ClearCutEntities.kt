package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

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
    VIDEO
}

@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey val id: String,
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

@Entity(tableName = "vault_media")
data class VaultMediaEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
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
