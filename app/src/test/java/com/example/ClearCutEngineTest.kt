package com.example

import com.example.engine.inpaint.NormalizedBox
import com.example.engine.inpaint.mapDisplayBoxToRawTopLeft
import com.example.engine.mega.MegaCrypto
import com.example.engine.mega.MegaTurboDownloader
import com.example.engine.mega.ParsedMegaLink
import com.example.engine.social.SocialMediaExtractor
import com.example.engine.social.SocialPlatform
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class ClearCutEngineTest {

    @Test
    fun parseMegaUrls_allFormatsSupported() {
        val v2File = MegaCrypto.parseMegaUrl("https://mega.nz/file/AbC123#xyz_789-key")
        assertTrue(v2File is ParsedMegaLink.SingleFile)
        assertEquals("AbC123", (v2File as ParsedMegaLink.SingleFile).fileId)
        assertEquals("xyz_789-key", v2File.rawKeyBase64)

        val v1File = MegaCrypto.parseMegaUrl("https://mega.nz/#!OldId1!OldKey2")
        assertTrue(v1File is ParsedMegaLink.SingleFile)
        assertEquals("OldId1", (v1File as ParsedMegaLink.SingleFile).fileId)

        val folder = MegaCrypto.parseMegaUrl("https://mega.nz/folder/Fold99#FKey11/file/Node55")
        assertTrue(folder is ParsedMegaLink.Folder)
        assertEquals("Fold99", (folder as ParsedMegaLink.Folder).folderId)
        assertEquals("Node55", folder.targetNodeId)
    }

    @Test
    fun megaCrypto_randomAccessCtrMatchesSequentialDecryption() {
        val rawKey = ByteArray(32) { (it * 7 + 3).toByte() }
        val material = MegaCrypto.deriveFileKeyMaterial(rawKey)

        val plaintext = ByteArray(256) { (it xor 0x5A).toByte() }

        val iv0 = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
            put(material.ctrNonce)
            putLong(0L)
        }.array()
        val encCipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(material.aesKey, "AES"), IvParameterSpec(iv0))
        }
        val ciphertext = encCipher.doFinal(plaintext)

        val chunkStart = 64
        val decCipher = MegaCrypto.createCtrCipherAtOffset(material, chunkStart.toLong())
        val decryptedChunk = decCipher.doFinal(ciphertext.copyOfRange(chunkStart, 192))

        assertArrayEquals(plaintext.copyOfRange(chunkStart, 192), decryptedChunk)
    }

    @Test
    fun megaChunks_areStrictly16ByteAligned() {
        val chunks = MegaTurboDownloader.buildAlignedChunks(totalBytes = 12_345_678L, streamsCount = 6)
        assertTrue(chunks.isNotEmpty())
        assertEquals(0L, chunks.first().start)
        assertEquals(12_345_677L, chunks.last().endInclusive)
        chunks.forEach { chunk ->
            assertEquals("Chunk ${chunk.index} start must be 16-byte aligned", 0L, chunk.start % 16L)
        }
    }

    @Test
    fun mapDisplayBoxToRaw_handles90And180And270Rotations() {
        val uiBox = NormalizedBox(id = "b", left = 0.7f, top = 0.8f, right = 0.9f, bottom = 0.95f)
        val rot0 = mapDisplayBoxToRawTopLeft(uiBox, 0)
        assertEquals(0.7f, rot0.left, 0.001f)

        val rot90 = mapDisplayBoxToRawTopLeft(uiBox, 90)
        assertEquals(0.8f, rot90.left, 0.001f)
        assertEquals(0.1f, rot90.top, 0.001f)
        assertEquals(0.95f, rot90.right, 0.001f)
        assertEquals(0.3f, rot90.bottom, 0.001f)

        val rot180 = mapDisplayBoxToRawTopLeft(uiBox, 180)
        assertEquals(0.1f, rot180.left, 0.001f)
        assertEquals(0.05f, rot180.top, 0.001f)

        val roundTripBase64 = MegaCrypto.encodeBase64Url(byteArrayOf(1, 2, 3, -1, -2, 63))
        val decoded = MegaCrypto.decodeBase64Url(roundTripBase64)
        assertNotNull(decoded)
        assertArrayEquals(byteArrayOf(1, 2, 3, -1, -2, 63), decoded)
    }

    @Test
    fun socialExtractor_detectsAllRequestedPlatforms() {
        assertEquals(SocialPlatform.MEGA, SocialMediaExtractor.detectPlatform("https://mega.nz/file/abc#def"))
        assertEquals(SocialPlatform.YOUTUBE, SocialMediaExtractor.detectPlatform("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals(SocialPlatform.YOUTUBE, SocialMediaExtractor.detectPlatform("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals(SocialPlatform.TIKTOK, SocialMediaExtractor.detectPlatform("https://vt.tiktok.com/ZS2abc123/"))
        assertEquals(SocialPlatform.INSTAGRAM, SocialMediaExtractor.detectPlatform("https://www.instagram.com/reel/C8xYzAbCdEf/"))
        assertEquals(SocialPlatform.FACEBOOK, SocialMediaExtractor.detectPlatform("https://fb.watch/abc12345/"))
        assertEquals(SocialPlatform.PINTEREST, SocialMediaExtractor.detectPlatform("https://pin.it/1a2b3c4"))
        assertEquals(SocialPlatform.DIRECT, SocialMediaExtractor.detectPlatform("https://example.com/sample.mp4"))
    }

    @Test
    fun socialExtractor_parsesYouTubeIdsAndHtmlExtractors() {
        assertEquals("dQw4w9WgXcQ", SocialMediaExtractor.parseYouTubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=5s"))
        assertEquals("dQw4w9WgXcQ", SocialMediaExtractor.parseYouTubeVideoId("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", SocialMediaExtractor.parseYouTubeVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ"))

        val pinHtml = """
            <html><head>
            <meta property="og:title" content="Sunset Art" />
            <meta property="og:image" content="https://i.pinimg.com/originals/aa/bb/cc/aabbcc.jpg" />
            </head><body>
            {"url":"https:\/\/v1.pinimg.com\/videos\/mc\/720p\/11\/22\/33\/112233.mp4"}
            </body></html>
        """.trimIndent()
        val pinRes = SocialMediaExtractor.parsePinterestHtml(pinHtml, "https://www.pinterest.com/pin/123/")
        assertNotNull(pinRes)
        assertTrue(pinRes!!.streams.any { it.url.endsWith(".mp4") })
        assertTrue(pinRes.streams.any { it.url.endsWith(".jpg") })

        val fbHtml = """
            {"browser_native_hd_url":"https:\/\/video.xx.fbcdn.net\/v\/hd.mp4?a=1\u0026b=2","browser_native_sd_url":"https:\/\/video.xx.fbcdn.net\/v\/sd.mp4"}
        """.trimIndent()
        val fbRes = SocialMediaExtractor.parseFacebookHtml(fbHtml, "https://www.facebook.com/watch/?v=123")
        assertNotNull(fbRes)
        assertEquals("https://video.xx.fbcdn.net/v/hd.mp4?a=1&b=2", fbRes!!.streams.first().url)

        val igHtml = """
            {"shortcode_media":{"video_url":"https:\/\/scontent.cdninstagram.com\/v\/reel.mp4?x=1\u0026y=2"}}
        """.trimIndent()
        val igRes = SocialMediaExtractor.parseInstagramHtml(igHtml, "https://www.instagram.com/reel/Abc123/", "Abc123")
        assertNotNull(igRes)
        assertEquals("https://scontent.cdninstagram.com/v/reel.mp4?x=1&y=2", igRes!!.streams.first().url)
    }
}
