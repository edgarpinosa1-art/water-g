package com.example.engine.mega

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

data class MegaResolvedFile(
    val fileId: String,
    val nodeId: String?,
    val folderId: String?,
    val fileName: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    val rawKeyBase64: String,
    val mimeType: String
)

data class MegaFolderEntry(
    val nodeId: String,
    val fileName: String,
    val sizeBytes: Long,
    val rawKeyBase64: String,
    val mimeType: String
)

sealed class MegaAnalysisResult {
    data class SingleFileReady(val file: MegaResolvedFile) : MegaAnalysisResult()
    data class FolderReady(val folderId: String, val files: List<MegaFolderEntry>) : MegaAnalysisResult()
    data class Error(val message: String) : MegaAnalysisResult()
}

class MegaApiClient(private val okHttpClient: OkHttpClient) {

    private val requestSeq = AtomicInteger(1)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun analyzeLink(url: String): MegaAnalysisResult = withContext(Dispatchers.IO) {
        val parsed = MegaCrypto.parseMegaUrl(url)
            ?: return@withContext MegaAnalysisResult.Error(
                "Invalid MEGA.nz link. Paste a link like https://mega.nz/file/ID#KEY or folder link."
            )

        when (parsed) {
            is ParsedMegaLink.SingleFile -> {
                resolveSingleFile(
                    fileId = parsed.fileId,
                    rawKeyBase64 = parsed.rawKeyBase64,
                    folderId = null,
                    nodeId = null
                )
            }
            is ParsedMegaLink.Folder -> {
                resolveFolder(parsed)
            }
        }
    }

    suspend fun resolveFolderFileDownloadUrl(
        folderId: String,
        nodeId: String,
        rawKeyBase64: String,
        knownFileName: String
    ): Result<MegaResolvedFile> = withContext(Dispatchers.IO) {
        try {
            val seq = requestSeq.getAndIncrement()
            val payload = JSONArray().put(
                JSONObject().apply {
                    put("a", "g")
                    put("g", 1)
                    put("ssl", 2)
                    put("n", nodeId)
                }
            ).toString()

            val responseJson = postMegaRpc("https://g.api.mega.co.nz/cs?id=$seq&n=$folderId", payload)
            val obj = parseFirstObjectOrThrow(responseJson)
            val size = obj.getLong("s")
            val downloadUrl = obj.getString("g")

            Result.success(
                MegaResolvedFile(
                    fileId = nodeId,
                    nodeId = nodeId,
                    folderId = folderId,
                    fileName = knownFileName,
                    sizeBytes = size,
                    downloadUrl = downloadUrl,
                    rawKeyBase64 = rawKeyBase64,
                    mimeType = guessMimeType(knownFileName)
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun resolveSingleFile(
        fileId: String,
        rawKeyBase64: String,
        folderId: String?,
        nodeId: String?
    ): MegaAnalysisResult {
        return try {
            val rawKeyBytes = MegaCrypto.decodeBase64Url(rawKeyBase64)
            if (rawKeyBytes.size < 24) {
                return MegaAnalysisResult.Error("Corrupted or incomplete MEGA decryption key in link.")
            }
            val keyMaterial = MegaCrypto.deriveFileKeyMaterial(rawKeyBytes)
            val seq = requestSeq.getAndIncrement()
            val payload = JSONArray().put(
                JSONObject().apply {
                    put("a", "g")
                    put("g", 1)
                    put("ssl", 2)
                    put("p", fileId)
                }
            ).toString()

            val responseText = postMegaRpc("https://g.api.mega.co.nz/cs?id=$seq", payload)
            val obj = parseFirstObjectOrThrow(responseText)
            val size = obj.getLong("s")
            val encAt = obj.getString("at")
            val downloadUrl = obj.getString("g")
            val fileName = MegaCrypto.decryptAttributesFileName(encAt, keyMaterial.aesKey)
                ?: "mega_file_$fileId"

            MegaAnalysisResult.SingleFileReady(
                MegaResolvedFile(
                    fileId = fileId,
                    nodeId = nodeId,
                    folderId = folderId,
                    fileName = fileName,
                    sizeBytes = size,
                    downloadUrl = downloadUrl,
                    rawKeyBase64 = rawKeyBase64,
                    mimeType = guessMimeType(fileName)
                )
            )
        } catch (e: Exception) {
            MegaAnalysisResult.Error(e.message ?: "Failed to resolve MEGA file metadata.")
        }
    }

    private fun resolveFolder(folder: ParsedMegaLink.Folder): MegaAnalysisResult {
        return try {
            val folderKeyBytes = MegaCrypto.decodeBase64Url(folder.folderKeyBase64)
            if (folderKeyBytes.size < 16) {
                return MegaAnalysisResult.Error("Invalid MEGA folder decryption key.")
            }
            val seq = requestSeq.getAndIncrement()
            val payload = JSONArray().put(
                JSONObject().apply {
                    put("a", "f")
                    put("c", 1)
                    put("r", 1)
                }
            ).toString()

            val responseText = postMegaRpc("https://g.api.mega.co.nz/cs?id=$seq&n=${folder.folderId}", payload)
            val rootObj = parseFirstObjectOrThrow(responseText)
            val nodes = rootObj.optJSONArray("f")
                ?: return MegaAnalysisResult.Error("No files found inside this MEGA folder.")

            val entries = ArrayList<MegaFolderEntry>()
            for (i in 0 until nodes.length()) {
                val node = nodes.getJSONObject(i)
                if (node.optInt("t", -1) != 0) continue // only files (t == 0)
                val nodeId = node.optString("h")
                val encKeyField = node.optString("k")
                val encAttr = node.optString("a")
                val size = node.optLong("s", 0L)

                val nodeRawKey = MegaCrypto.decryptFolderNodeKey(encKeyField, folderKeyBytes) ?: continue
                if (nodeRawKey.size < 24) continue
                val keyMaterial = MegaCrypto.deriveFileKeyMaterial(nodeRawKey)
                val fileName = MegaCrypto.decryptAttributesFileName(encAttr, keyMaterial.aesKey)
                    ?: "file_$nodeId"

                entries.add(
                    MegaFolderEntry(
                        nodeId = nodeId,
                        fileName = fileName,
                        sizeBytes = size,
                        rawKeyBase64 = MegaCrypto.encodeBase64Url(nodeRawKey),
                        mimeType = guessMimeType(fileName)
                    )
                )
            }

            if (entries.isEmpty()) {
                return MegaAnalysisResult.Error("Folder is empty or could not be decrypted with this link key.")
            }

            // If URL directly pointed to a specific /file/NODE_ID inside the folder, resolve it immediately
            if (folder.targetNodeId != null) {
                val target = entries.firstOrNull { it.nodeId == folder.targetNodeId }
                if (target != null) {
                    val resolved = resolveSingleFolderEntrySync(folder.folderId, target)
                    if (resolved != null) return MegaAnalysisResult.SingleFileReady(resolved)
                }
            }

            MegaAnalysisResult.FolderReady(folderId = folder.folderId, files = entries.sortedBy { it.fileName })
        } catch (e: Exception) {
            MegaAnalysisResult.Error(e.message ?: "Failed to read MEGA folder.")
        }
    }

    private fun resolveSingleFolderEntrySync(folderId: String, entry: MegaFolderEntry): MegaResolvedFile? {
        return try {
            val seq = requestSeq.getAndIncrement()
            val payload = JSONArray().put(
                JSONObject().apply {
                    put("a", "g")
                    put("g", 1)
                    put("ssl", 2)
                    put("n", entry.nodeId)
                }
            ).toString()
            val responseJson = postMegaRpc("https://g.api.mega.co.nz/cs?id=$seq&n=$folderId", payload)
            val obj = parseFirstObjectOrThrow(responseJson)
            MegaResolvedFile(
                fileId = entry.nodeId,
                nodeId = entry.nodeId,
                folderId = folderId,
                fileName = entry.fileName,
                sizeBytes = obj.getLong("s"),
                downloadUrl = obj.getString("g"),
                rawKeyBase64 = entry.rawKeyBase64,
                mimeType = entry.mimeType
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun postMegaRpc(endpoint: String, bodyJson: String): String {
        val req = Request.Builder()
            .url(endpoint)
            .post(bodyJson.toRequestBody(jsonMediaType))
            .header("User-Agent", "Mozilla/5.0 (Android) ClearCutTurbo/1.0")
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("MEGA API HTTP ${resp.code}")
            }
            return resp.body?.string() ?: throw IllegalStateException("Empty MEGA API response")
        }
    }

    private fun parseFirstObjectOrThrow(responseText: String): JSONObject {
        val trimmed = responseText.trim()
        if (trimmed.startsWith("-")) {
            throw IllegalStateException(mapMegaErrorCode(trimmed.toIntOrNull() ?: -1))
        }
        val arr = JSONArray(trimmed)
        if (arr.length() == 0) throw IllegalStateException("Empty response from MEGA.")
        val first = arr.get(0)
        if (first is Int || first is Long) {
            throw IllegalStateException(mapMegaErrorCode((first as Number).toInt()))
        }
        val obj = first as JSONObject
        if (obj.has("e")) {
            throw IllegalStateException(mapMegaErrorCode(obj.getInt("e")))
        }
        return obj
    }

    private fun mapMegaErrorCode(code: Int): String = when (code) {
        -2 -> "Invalid MEGA request parameters."
        -3 -> "MEGA server busy — please retry in a moment."
        -9 -> "File or folder no longer exists on MEGA."
        -11 -> "Access denied for this MEGA resource."
        -14 -> "Invalid decryption key."
        -16 -> "Link blocked or taken down on MEGA."
        -17 -> "MEGA bandwidth quota temporarily exceeded."
        -18 -> "Resource temporarily unavailable — retry shortly."
        else -> "MEGA API error ($code)."
    }

    companion object {
        fun guessMimeType(fileName: String): String {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            return when (ext) {
                "mp4", "m4v" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "webm" -> "video/webm"
                "mov" -> "video/quicktime"
                "avi" -> "video/x-msvideo"
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "heic", "heif" -> "image/heic"
                "gif" -> "image/gif"
                "zip" -> "application/zip"
                "rar" -> "application/vnd.rar"
                "7z" -> "application/x-7z-compressed"
                "pdf" -> "application/pdf"
                "apk" -> "application/vnd.android.package-archive"
                else -> "application/octet-stream"
            }
        }
    }
}
