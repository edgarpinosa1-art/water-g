package com.example.data.local

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

class ClearCutRepository(
    private val context: Context,
    private val dbHelper: ClearCutLocalDbHelper
) {
    val downloads: Flow<List<DownloadTaskEntity>> = dbHelper.observeAllDownloads()
    val vaultMedia: Flow<List<VaultMediaEntity>> = dbHelper.observeAllVaultMedia()

    fun getVaultDir(): File = File(context.filesDir, "clearcut_vault").apply { mkdirs() }
    fun getDownloadsDir(): File = File(context.filesDir, "mega_downloads").apply { mkdirs() }
    fun getTempDir(): File = File(context.cacheDir, "clearcut_temp").apply { mkdirs() }

    suspend fun getDownloadById(id: String): DownloadTaskEntity? = dbHelper.getDownloadById(id)

    suspend fun upsertDownload(task: DownloadTaskEntity) = dbHelper.upsertDownload(task)

    suspend fun deleteDownload(task: DownloadTaskEntity) {
        withContext(Dispatchers.IO) {
            task.localPath?.let { path ->
                runCatching { File(path).delete() }
            }
            File(getTempDir(), "${task.id}.part").delete()
            File(getTempDir(), "${task.id}.chunks").delete()
        }
        dbHelper.deleteDownloadById(task.id)
    }

    suspend fun clearCompletedDownloads() = dbHelper.clearCompletedDownloads()

    suspend fun saveCleanedBitmap(
        bitmap: Bitmap,
        baseName: String,
        engineMode: String,
        processingTimeMs: Long
    ): VaultMediaEntity = withContext(Dispatchers.IO) {
        val fileName = "${baseName}_clean_${System.currentTimeMillis()}.png"
        val localFile = File(getVaultDir(), fileName)
        FileOutputStream(localFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }

        val galleryUri = exportImageToMediaStore(localFile, fileName)
        val entity = VaultMediaEntity(
            fileName = fileName,
            mediaType = VaultMediaType.IMAGE.name,
            engineMode = engineMode,
            processingTimeMs = processingTimeMs,
            width = bitmap.width,
            height = bitmap.height,
            localPath = localFile.absolutePath,
            contentUri = galleryUri?.toString()
        )
        val id = dbHelper.insertVaultItem(entity)
        entity.copy(id = id)
    }

    suspend fun saveCleanedVideo(
        tempVideoFile: File,
        baseName: String,
        width: Int,
        height: Int,
        engineMode: String,
        processingTimeMs: Long
    ): VaultMediaEntity = withContext(Dispatchers.IO) {
        val fileName = "${baseName}_clean_${System.currentTimeMillis()}.mp4"
        val localFile = File(getVaultDir(), fileName)
        tempVideoFile.copyTo(localFile, overwrite = true)
        tempVideoFile.delete()

        val galleryUri = exportVideoToMediaStore(localFile, fileName)
        val entity = VaultMediaEntity(
            fileName = fileName,
            mediaType = VaultMediaType.VIDEO.name,
            engineMode = engineMode,
            processingTimeMs = processingTimeMs,
            width = width,
            height = height,
            localPath = localFile.absolutePath,
            contentUri = galleryUri?.toString()
        )
        val id = dbHelper.insertVaultItem(entity)
        entity.copy(id = id)
    }

    suspend fun saveExportedAudio(
        tempAudioFile: File,
        baseName: String,
        extension: String,
        mimeType: String,
        genreMode: String,
        processingTimeMs: Long
    ): VaultMediaEntity = withContext(Dispatchers.IO) {
        val safeBase = baseName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(36).ifBlank { "track" }
        val fileName = "${safeBase}_${System.currentTimeMillis()}.$extension"
        val localFile = File(getVaultDir(), fileName)
        tempAudioFile.copyTo(localFile, overwrite = true)
        tempAudioFile.delete()

        val musicUri = exportAudioToMediaStore(localFile, fileName, mimeType)
        val entity = VaultMediaEntity(
            fileName = fileName,
            mediaType = VaultMediaType.AUDIO.name,
            engineMode = genreMode,
            processingTimeMs = processingTimeMs,
            width = 0,
            height = 0,
            localPath = localFile.absolutePath,
            contentUri = musicUri?.toString()
        )
        val id = dbHelper.insertVaultItem(entity)
        entity.copy(id = id)
    }

    suspend fun deleteVaultItem(item: VaultMediaEntity) {
        withContext(Dispatchers.IO) {
            runCatching { File(item.localPath).delete() }
        }
        dbHelper.deleteVaultById(item.id)
    }

    fun exportFileToDownloadsMediaStore(sourceFile: File, fileName: String, mimeType: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ClearCut")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    private fun exportImageToMediaStore(sourceFile: File, fileName: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ClearCut")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    private fun exportVideoToMediaStore(sourceFile: File, fileName: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ClearCut")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    private fun exportAudioToMediaStore(sourceFile: File, fileName: String, mimeType: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/ClearCut")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            }
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    fun getShareUri(localPath: String): Uri {
        val file = File(localPath)
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    fun createShareIntent(localPath: String, mimeType: String): Intent {
        val uri = getShareUri(localPath)
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun createOpenIntent(localPath: String, mimeType: String): Intent {
        val uri = getShareUri(localPath)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
