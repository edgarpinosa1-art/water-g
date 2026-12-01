package com.example.engine.mega

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

sealed class ParsedMegaLink {
    data class SingleFile(
        val fileId: String,
        val rawKeyBase64: String,
        val originalUrl: String
    ) : ParsedMegaLink()

    data class Folder(
        val folderId: String,
        val folderKeyBase64: String,
        val targetNodeId: String? = null,
        val originalUrl: String
    ) : ParsedMegaLink()
}

data class MegaFileKeyMaterial(
    val aesKey: ByteArray,
    val ctrNonce: ByteArray
)

object MegaCrypto {

    private val FILE_V2_REGEX = Regex("""https?://mega\.(?:nz|co\.nz)/file/([A-Za-z0-9_-]+)#([A-Za-z0-9_-]+)""")
    private val FILE_V1_REGEX = Regex("""https?://mega\.(?:nz|co\.nz)/#!([A-Za-z0-9_-]+)!([A-Za-z0-9_-]+)""")
    private val FOLDER_V2_REGEX = Regex("""https?://mega\.(?:nz|co\.nz)/folder/([A-Za-z0-9_-]+)#([A-Za-z0-9_-]+)(?:/file/([A-Za-z0-9_-]+))?""")
    private val FOLDER_V1_REGEX = Regex("""https?://mega\.(?:nz|co\.nz)/#F!([A-Za-z0-9_-]+)!([A-Za-z0-9_-]+)""")

    fun parseMegaUrl(rawUrl: String): ParsedMegaLink? {
        val url = rawUrl.trim()
        FILE_V2_REGEX.find(url)?.let { m ->
            return ParsedMegaLink.SingleFile(m.groupValues[1], m.groupValues[2], url)
        }
        FILE_V1_REGEX.find(url)?.let { m ->
            return ParsedMegaLink.SingleFile(m.groupValues[1], m.groupValues[2], url)
        }
        FOLDER_V2_REGEX.find(url)?.let { m ->
            val targetFile = m.groupValues.getOrNull(3)?.takeIf { it.isNotBlank() }
            return ParsedMegaLink.Folder(m.groupValues[1], m.groupValues[2], targetFile, url)
        }
        FOLDER_V1_REGEX.find(url)?.let { m ->
            return ParsedMegaLink.Folder(m.groupValues[1], m.groupValues[2], null, url)
        }
        return null
    }

    /**
     * Pure Kotlin Base64URL decoder compatible with Android API 24+ and JVM unit tests.
     */
    fun decodeBase64Url(input: String): ByteArray {
        val clean = input.trim()
            .replace('-', '+')
            .replace('_', '/')
        val padded = when (clean.length % 4) {
            2 -> "$clean=="
            3 -> "$clean="
            else -> clean
        }
        val out = ByteArray((padded.length * 3) / 4)
        var outIdx = 0
        var i = 0
        while (i + 3 < padded.length) {
            val c0 = base64CharValue(padded[i])
            val c1 = base64CharValue(padded[i + 1])
            val c2 = if (padded[i + 2] == '=') 0 else base64CharValue(padded[i + 2])
            val c3 = if (padded[i + 3] == '=') 0 else base64CharValue(padded[i + 3])

            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            out[outIdx++] = ((triple ushr 16) and 0xFF).toByte()
            if (padded[i + 2] != '=') {
                out[outIdx++] = ((triple ushr 8) and 0xFF).toByte()
            }
            if (padded[i + 3] != '=') {
                out[outIdx++] = (triple and 0xFF).toByte()
            }
            i += 4
        }
        return out.copyOf(outIdx)
    }

    fun encodeBase64Url(bytes: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val sb = StringBuilder((bytes.size * 4 + 2) / 3)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val hasB1 = i + 1 < bytes.size
            val hasB2 = i + 2 < bytes.size
            val b1 = if (hasB1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) bytes[i + 2].toInt() and 0xFF else 0

            sb.append(alphabet[b0 ushr 2])
            sb.append(alphabet[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            if (hasB1) sb.append(alphabet[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
            if (hasB2) sb.append(alphabet[b2 and 0x3F])
            i += 3
        }
        return sb.toString()
    }

    private fun base64CharValue(c: Char): Int = when (c) {
        in 'A'..'Z' -> c.code - 'A'.code
        in 'a'..'z' -> c.code - 'a'.code + 26
        in '0'..'9' -> c.code - '0'.code + 52
        '+' -> 62
        '/' -> 63
        else -> 0
    }

    /**
     * Derives the 16-byte AES key and 8-byte CTR nonce from a 32-byte MEGA file key.
     */
    fun deriveFileKeyMaterial(rawKeyBytes: ByteArray): MegaFileKeyMaterial {
        require(rawKeyBytes.size >= 24) { "Invalid MEGA file key length: ${rawKeyBytes.size}" }
        val aesKey = ByteArray(16)
        if (rawKeyBytes.size >= 32) {
            for (i in 0 until 16) {
                aesKey[i] = (rawKeyBytes[i].toInt() xor rawKeyBytes[i + 16].toInt()).toByte()
            }
        } else {
            System.arraycopy(rawKeyBytes, 0, aesKey, 0, 16)
        }
        val nonce = ByteArray(8)
        System.arraycopy(rawKeyBytes, 16, nonce, 0, 8)
        return MegaFileKeyMaterial(aesKey = aesKey, ctrNonce = nonce)
    }

    /**
     * Decrypts a folder node's `k` field using the 16-byte folder key via AES-128-ECB.
     */
    fun decryptFolderNodeKey(encryptedNodeKeyField: String, folderKeyBytes: ByteArray): ByteArray? {
        val rawPart = encryptedNodeKeyField.split('/').firstOrNull()?.substringAfter(':', "") ?: return null
        if (rawPart.isBlank()) return null
        val encBytes = decodeBase64Url(rawPart)
        if (encBytes.isEmpty() || encBytes.size % 16 != 0) return null

        val key16 = folderKeyBytes.copyOf(16)
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key16, "AES"))
        return cipher.doFinal(encBytes)
    }

    /**
     * Decrypts MEGA node attributes (`at` / `a`) using AES-128-CBC with zero IV and extracts filename.
     */
    fun decryptAttributesFileName(encryptedAtBase64Url: String, aesKey: ByteArray): String? {
        return try {
            val encBytes = decodeBase64Url(encryptedAtBase64Url)
            if (encBytes.isEmpty() || encBytes.size % 16 != 0) return null

            val cipher = Cipher.getInstance("AES/CBC/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(aesKey, "AES"),
                IvParameterSpec(ByteArray(16))
            )
            val plain = cipher.doFinal(encBytes)
            val text = String(plain, Charsets.UTF_8).trimEnd('\u0000')
            if (!text.startsWith("MEGA{")) return null
            val json = JSONObject(text.removePrefix("MEGA"))
            json.optString("n").takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Creates a random-access AES-128-CTR Cipher positioned at [byteOffset] (must be multiple of 16).
     */
    fun createCtrCipherAtOffset(material: MegaFileKeyMaterial, byteOffset: Long): Cipher {
        require(byteOffset % 16L == 0L) { "CTR offset must be 16-byte aligned" }
        val blockIndex = byteOffset ushr 4
        val counterBlock = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
            put(material.ctrNonce)
            putLong(blockIndex)
        }.array()

        return Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(material.aesKey, "AES"), IvParameterSpec(counterBlock))
        }
    }
}
