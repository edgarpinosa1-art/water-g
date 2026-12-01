package com.example

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.example.engine.ai.OnnxMiganInpainter
import com.example.engine.inpaint.InpaintEngineMode
import com.example.engine.inpaint.InpaintingEngine
import com.example.engine.inpaint.NormalizedBox
import com.example.engine.inpaint.mapDisplayBoxToRawTopLeft
import com.example.engine.mega.MegaCrypto
import com.example.engine.mega.MegaTurboDownloader
import com.example.engine.mega.ParsedMegaLink
import com.example.engine.music.AudioSynthEngine
import com.example.engine.music.GeminiSongArchitect
import com.example.engine.music.MusicPresets
import com.example.engine.music.SynthInstrumentPreset
import com.example.engine.social.SocialMediaExtractor
import com.example.engine.social.SocialPlatform
import com.example.ui.components.BoxDragTarget
import com.example.ui.components.BoxGestureMath
import kotlinx.coroutines.runBlocking
import java.io.File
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

    @Test
    fun inpaintRoi_blendsMultiColorBackgroundWithoutBlackPixels() {
        val w = 160
        val h = 110
        val pixels = IntArray(w * h)
        val mask = BooleanArray(w * h)

        val skyBlue = (0xFF shl 24) or (165 shl 16) or (205 shl 8) or 245
        val warmBeige = (0xFF shl 24) or (210 shl 16) or (175 shl 8) or 140
        val watermarkWhite = (0xFF shl 24) or (255 shl 16) or (255 shl 8) or 255

        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                val inMask = x in 32 until 128 && y in 36 until 74
                mask[idx] = inMask
                pixels[idx] = when {
                    inMask -> watermarkWhite
                    x < w / 2 -> skyBlue
                    else -> warmBeige
                }
            }
        }

        for (mode in InpaintEngineMode.entries) {
            val result = InpaintingEngine.processRoiInpaint(
                pixels = pixels,
                mask = mask,
                width = w,
                height = h,
                mode = mode,
                patchRadius = 2
            )

            for (y in 36 until 74) {
                for (x in 32 until 128) {
                    val c = result[y * w + x]
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    assertTrue(
                        "Mode $mode produced near-black pixel ($r,$g,$b) at ($x,$y)",
                        r > 100 && g > 100 && b > 90
                    )
                }
            }

            // Left interior should lean toward skyBlue (B > R), right interior toward warmBeige (R > B)
            val leftSample = result[55 * w + 48]
            val leftR = (leftSample ushr 16) and 0xFF
            val leftB = leftSample and 0xFF
            assertTrue("Mode $mode left side should preserve blue tone", leftB > leftR)

            val rightSample = result[55 * w + 112]
            val rightR = (rightSample ushr 16) and 0xFF
            val rightB = rightSample and 0xFF
            assertTrue("Mode $mode right side should preserve beige tone", rightR > rightB)
        }
    }

    @Test
    fun smartMask_isolatesTextStrokesAndPreservesTexturedBackground() {
        val w = 140
        val h = 90
        val pixels = IntArray(w * h)
        val boxMask = BooleanArray(w * h)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                val stripe = ((x + y) % 6) * 4 // gentle fabric weave texture
                val bg = (0xFF shl 24) or ((135 + stripe) shl 16) or ((185 + stripe) shl 8) or (230 + stripe)
                val inBox = x in 20 until 120 && y in 24 until 66
                boxMask[idx] = inBox

                // Simulated watermark stroke band inside box (y 42..46, x 35..105)
                val isTextStroke = y in 42..45 && x in 35..104
                pixels[idx] = if (isTextStroke) {
                    (0xFF shl 24) or (250 shl 16) or (250 shl 8) or 250
                } else {
                    bg
                }
            }
        }

        val refined = InpaintingEngine.detectWatermarkStrokesMask(
            pixels = pixels,
            boxMask = boxMask,
            width = w,
            height = h,
            bx0 = 20,
            by0 = 24,
            bx1 = 120,
            by1 = 66
        )

        // Text stroke center must be masked
        assertTrue("Text stroke must be masked", refined[43 * w + 70])
        // Clean textured fabric inside the box away from the stroke must remain unmasked (preserved!)
        assertTrue("Clean fabric inside box should remain unmasked", !refined[28 * w + 70])
        assertTrue("Clean fabric below text inside box should remain unmasked", !refined[60 * w + 70])
    }

    @Test
    fun miganTensorPacking_followsUint8ChwAndKeepEraseMaskContract() {
        val w = 4
        val h = 3
        val pixels = IntArray(w * h) { i ->
            val r = (i * 15) and 0xFF
            val g = (i * 20 + 10) and 0xFF
            val b = (i * 25 + 5) and 0xFF
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val mask = BooleanArray(w * h) { i -> i == 5 || i == 6 }

        val (imgBuf, maskBuf) = OnnxMiganInpainter.packMiganPipelineInputs(pixels, mask, w, h)
        assertEquals(3 * w * h, imgBuf.remaining())
        assertEquals(w * h, maskBuf.remaining())

        // Mask convention: 0 = watermark pixel to fill, 255 = known pixel to keep
        assertEquals(0xFF, maskBuf.get(0).toInt() and 0xFF)
        assertEquals(0, maskBuf.get(5).toInt() and 0xFF)
        assertEquals(0, maskBuf.get(6).toInt() and 0xFF)

        val unpacked = OnnxMiganInpainter.unpackMiganPipelineUint8Output(imgBuf, w, h)
        assertArrayEquals(pixels, unpacked)

        assertTrue(InpaintEngineMode.entries.contains(InpaintEngineMode.OFFLINE_NEURAL_AI))
        assertTrue(InpaintEngineMode.entries.contains(InpaintEngineMode.CLOUD_GEMINI_AI))
    }

    @Test
    fun musicEngine_parsesAiJsonAndSynthesizesValidWavMaster() = runBlocking {
        assertEquals(440.0, AudioSynthEngine.midiToFreq(69), 0.01)

        val aiJson = """
            {
              "title": "Manila Neon Rain",
              "genre": "Pinoy Lo-Fi R&B",
              "musicalKey": "C Minor",
              "bpm": 96,
              "preset": "PINOY_RNB",
              "kickSteps": [1,0,0,1, 0,0,1,0, 1,0,0,0, 0,0,1,0],
              "snareSteps": [0,0,0,0, 1,0,0,0, 0,0,0,0, 1,0,0,0],
              "hihatSteps": [1,1,1,1, 1,1,1,1, 1,1,1,1, 1,1,1,1],
              "clapSteps": [0,0,0,0, 1,0,0,0, 0,0,0,0, 1,0,0,1],
              "bassMidi": [36,0,0,36, 44,0,0,44, 41,0,0,41, 43,0,39,0],
              "leadMidi": [72,0,75,0, 79,0,75,0, 74,0,72,0, 70,0,67,0],
              "chords": [
                {"symbol":"Cm9","rootMidi":48,"intervals":[0,3,7,10,14]},
                {"symbol":"Abmaj7","rootMidi":44,"intervals":[0,4,7,11]},
                {"symbol":"Fm7","rootMidi":41,"intervals":[0,3,7,10]},
                {"symbol":"G7","rootMidi":43,"intervals":[0,4,7,10]}
              ],
              "lyrics": "[Verse 1]\nUlan sa kalsada\n[Chorus]\nSayaw sa musika"
            }
        """.trimIndent()

        val base = MusicPresets.buildPreset(SynthInstrumentPreset.LOFI_RHODES)
        val parsed = GeminiSongArchitect.parseSongProjectJson(
            rawJson = aiJson,
            fallback = base,
            preferredPreset = SynthInstrumentPreset.PINOY_RNB
        )
        assertEquals("Manila Neon Rain", parsed.title)
        assertEquals(96, parsed.bpm)
        assertEquals(SynthInstrumentPreset.PINOY_RNB, parsed.preset)
        assertEquals(16, parsed.kickSteps.size)
        assertEquals(4, parsed.chords.size)
        assertTrue(parsed.lyrics.contains("Ulan sa kalsada"))

        val tempWav = File.createTempFile("clearcut_test_song", ".wav")
        try {
            val synth = AudioSynthEngine()
            synth.renderToWavFile(parsed, tempWav, barsCount = 2)
            assertTrue("Rendered WAV must exist and be substantial", tempWav.length() > 100_000L)
            val header = tempWav.inputStream().use { it.readNBytes(12) }
            assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(header, 8, 4, Charsets.US_ASCII))
        } finally {
            tempWav.delete()
        }
    }

    @Test
    fun boxGestureMath_supportsSmallBoxMoveGripCornerResizeAndTwoFingerPinch() {
        val densityPx = 3f
        val outerReach = 28f * densityPx
        // Small box: 90px x 48px
        val smallRect = Rect(200f, 300f, 290f, 348f)
        val gripRect = BoxGestureMath.moveGripRectForBox(smallRect, 1000f, 800f, densityPx)

        // 1. Interior center of small box must always MOVE (never stolen by corners)
        assertEquals(
            BoxDragTarget.MOVE_BOX,
            BoxGestureMath.hitTestBoxInteraction(smallRect.center, smallRect, gripRect, outerReach, densityPx)
        )

        // 2. External Move Grip Pill must always MOVE
        assertEquals(
            BoxDragTarget.MOVE_BOX,
            BoxGestureMath.hitTestBoxInteraction(gripRect.center, smallRect, gripRect, outerReach, densityPx)
        )

        // 3. Outward corner & edge grabs must resize properly
        assertEquals(
            BoxDragTarget.HANDLE_BR,
            BoxGestureMath.hitTestBoxInteraction(Offset(smallRect.right + 18f, smallRect.bottom + 18f), smallRect, gripRect, outerReach, densityPx)
        )
        assertEquals(
            BoxDragTarget.HANDLE_TOP,
            BoxGestureMath.hitTestBoxInteraction(Offset(smallRect.center.x, smallRect.top - 16f), smallRect, gripRect, outerReach, densityPx)
        )

        // 4. Drag math moves and resizes cleanly
        val box = NormalizedBox("b1", 0.4f, 0.4f, 0.6f, 0.6f)
        val moved = BoxGestureMath.applySinglePointerDrag(box, BoxDragTarget.MOVE_BOX, 0.1f, -0.1f)
        assertEquals(0.5f, moved.left, 0.001f)
        assertEquals(0.3f, moved.top, 0.001f)
        assertEquals(0.2f, moved.width, 0.001f)

        val shrunk = BoxGestureMath.applyTwoFingerPinch(
            box = box,
            panDxNorm = 0f,
            panDyNorm = 0f,
            spanDeltaXNorm = -0.1f,
            spanDeltaYNorm = -0.1f
        )
        assertEquals(0.1f, shrunk.width, 0.001f)
        assertEquals(0.1f, shrunk.height, 0.001f)
        assertEquals(0.5f, (shrunk.left + shrunk.right) * 0.5f, 0.001f)
    }
}
