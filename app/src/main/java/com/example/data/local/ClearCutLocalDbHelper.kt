package com.example.data.local

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Lightweight, zero-KSP SQLite persistence helper with reactive StateFlow emissions
 * for download tasks and cleaned media vault records.
 */
class ClearCutLocalDbHelper private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private val _downloadsFlow = MutableStateFlow<List<DownloadTaskEntity>>(emptyList())
    private val _vaultFlow = MutableStateFlow<List<VaultMediaEntity>>(emptyList())

    init {
        refreshDownloads()
        refreshVault()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS download_tasks (
                id TEXT PRIMARY KEY,
                megaUrl TEXT NOT NULL,
                fileId TEXT NOT NULL,
                nodeId TEXT,
                folderId TEXT,
                rawKeyBase64 TEXT NOT NULL,
                fileName TEXT NOT NULL,
                mimeType TEXT NOT NULL,
                totalBytes INTEGER NOT NULL,
                downloadedBytes INTEGER NOT NULL,
                status TEXT NOT NULL,
                speedBytesPerSec INTEGER NOT NULL,
                streamsCount INTEGER NOT NULL,
                localPath TEXT,
                contentUri TEXT,
                errorMessage TEXT,
                platform TEXT NOT NULL,
                createdAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS vault_media (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                fileName TEXT NOT NULL,
                mediaType TEXT NOT NULL,
                engineMode TEXT NOT NULL,
                processingTimeMs INTEGER NOT NULL,
                width INTEGER NOT NULL,
                height INTEGER NOT NULL,
                localPath TEXT NOT NULL,
                contentUri TEXT,
                createdAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS download_tasks")
        db.execSQL("DROP TABLE IF EXISTS vault_media")
        onCreate(db)
    }

    fun observeAllDownloads(): Flow<List<DownloadTaskEntity>> = _downloadsFlow.asStateFlow()

    fun observeAllVaultMedia(): Flow<List<VaultMediaEntity>> = _vaultFlow.asStateFlow()

    suspend fun getDownloadById(id: String): DownloadTaskEntity? = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            "SELECT * FROM download_tasks WHERE id = ? LIMIT 1",
            arrayOf(id)
        ).use { cursor ->
            if (cursor.moveToFirst()) readDownload(cursor) else null
        }
    }

    suspend fun upsertDownload(task: DownloadTaskEntity) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("id", task.id)
            put("megaUrl", task.megaUrl)
            put("fileId", task.fileId)
            put("nodeId", task.nodeId)
            put("folderId", task.folderId)
            put("rawKeyBase64", task.rawKeyBase64)
            put("fileName", task.fileName)
            put("mimeType", task.mimeType)
            put("totalBytes", task.totalBytes)
            put("downloadedBytes", task.downloadedBytes)
            put("status", task.status)
            put("speedBytesPerSec", task.speedBytesPerSec)
            put("streamsCount", task.streamsCount)
            put("localPath", task.localPath)
            put("contentUri", task.contentUri)
            put("errorMessage", task.errorMessage)
            put("platform", task.platform)
            put("createdAt", task.createdAt)
        }
        writableDatabase.insertWithOnConflict(
            "download_tasks",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
        refreshDownloads()
    }

    suspend fun deleteDownloadById(id: String) = withContext(Dispatchers.IO) {
        writableDatabase.delete("download_tasks", "id = ?", arrayOf(id))
        refreshDownloads()
    }

    suspend fun clearCompletedDownloads() = withContext(Dispatchers.IO) {
        writableDatabase.delete("download_tasks", "status = ?", arrayOf(DownloadStatus.COMPLETED.name))
        refreshDownloads()
    }

    suspend fun insertVaultItem(item: VaultMediaEntity): Long = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("fileName", item.fileName)
            put("mediaType", item.mediaType)
            put("engineMode", item.engineMode)
            put("processingTimeMs", item.processingTimeMs)
            put("width", item.width)
            put("height", item.height)
            put("localPath", item.localPath)
            put("contentUri", item.contentUri)
            put("createdAt", item.createdAt)
        }
        val rowId = writableDatabase.insertWithOnConflict(
            "vault_media",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
        refreshVault()
        rowId
    }

    suspend fun deleteVaultById(id: Long) = withContext(Dispatchers.IO) {
        writableDatabase.delete("vault_media", "id = ?", arrayOf(id.toString()))
        refreshVault()
    }

    private fun refreshDownloads() {
        val list = ArrayList<DownloadTaskEntity>()
        readableDatabase.rawQuery(
            "SELECT * FROM download_tasks ORDER BY createdAt DESC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(readDownload(cursor))
            }
        }
        _downloadsFlow.value = list
    }

    private fun refreshVault() {
        val list = ArrayList<VaultMediaEntity>()
        readableDatabase.rawQuery(
            "SELECT * FROM vault_media ORDER BY createdAt DESC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(
                    VaultMediaEntity(
                        id = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                        fileName = cursor.getString(cursor.getColumnIndexOrThrow("fileName")),
                        mediaType = cursor.getString(cursor.getColumnIndexOrThrow("mediaType")),
                        engineMode = cursor.getString(cursor.getColumnIndexOrThrow("engineMode")),
                        processingTimeMs = cursor.getLong(cursor.getColumnIndexOrThrow("processingTimeMs")),
                        width = cursor.getInt(cursor.getColumnIndexOrThrow("width")),
                        height = cursor.getInt(cursor.getColumnIndexOrThrow("height")),
                        localPath = cursor.getString(cursor.getColumnIndexOrThrow("localPath")),
                        contentUri = cursor.getString(cursor.getColumnIndexOrThrow("contentUri")),
                        createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("createdAt"))
                    )
                )
            }
        }
        _vaultFlow.value = list
    }

    private fun readDownload(cursor: android.database.Cursor): DownloadTaskEntity {
        return DownloadTaskEntity(
            id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
            megaUrl = cursor.getString(cursor.getColumnIndexOrThrow("megaUrl")),
            fileId = cursor.getString(cursor.getColumnIndexOrThrow("fileId")),
            nodeId = cursor.getString(cursor.getColumnIndexOrThrow("nodeId")),
            folderId = cursor.getString(cursor.getColumnIndexOrThrow("folderId")),
            rawKeyBase64 = cursor.getString(cursor.getColumnIndexOrThrow("rawKeyBase64")),
            fileName = cursor.getString(cursor.getColumnIndexOrThrow("fileName")),
            mimeType = cursor.getString(cursor.getColumnIndexOrThrow("mimeType")),
            totalBytes = cursor.getLong(cursor.getColumnIndexOrThrow("totalBytes")),
            downloadedBytes = cursor.getLong(cursor.getColumnIndexOrThrow("downloadedBytes")),
            status = cursor.getString(cursor.getColumnIndexOrThrow("status")),
            speedBytesPerSec = cursor.getLong(cursor.getColumnIndexOrThrow("speedBytesPerSec")),
            streamsCount = cursor.getInt(cursor.getColumnIndexOrThrow("streamsCount")),
            localPath = cursor.getString(cursor.getColumnIndexOrThrow("localPath")),
            contentUri = cursor.getString(cursor.getColumnIndexOrThrow("contentUri")),
            errorMessage = cursor.getString(cursor.getColumnIndexOrThrow("errorMessage")),
            platform = cursor.getString(cursor.getColumnIndexOrThrow("platform")),
            createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("createdAt"))
        )
    }

    companion object {
        private const val DB_NAME = "clearcut_local.db"
        private const val DB_VERSION = 2

        @Volatile
        private var INSTANCE: ClearCutLocalDbHelper? = null

        fun getInstance(context: Context): ClearCutLocalDbHelper {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: ClearCutLocalDbHelper(context).also { INSTANCE = it }
            }
        }
    }
}
