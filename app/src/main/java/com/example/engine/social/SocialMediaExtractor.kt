package com.example.engine.social

import com.example.engine.mega.MegaApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Pure-Kotlin on-device media link extractor for YouTube, TikTok, Facebook,
 * Instagram, Pinterest, and direct HTTP media URLs.
 */
class SocialMediaExtractor(private val okHttpClient: OkHttpClient) {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val desktopUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    private val mobileUa =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    suspend fun extract(rawUrl: String): Result<SocialExtractResult> = withContext(Dispatchers.IO) {
        val url = rawUrl.trim()
        val platform = detectPlatform(url)
        try {
            val result = when (platform) {
                SocialPlatform.YOUTUBE -> extractYouTube(url)
                SocialPlatform.TIKTOK -> extractTikTok(url)
                SocialPlatform.PINTEREST -> extractPinterest(url)
                SocialPlatform.INSTAGRAM -> extractInstagram(url)
                SocialPlatform.FACEBOOK -> extractFacebook(url)
                SocialPlatform.DIRECT -> extractDirectUrl(url)
                SocialPlatform.MEGA -> throw IllegalArgumentException("Use MegaApiClient for MEGA links.")
            }
            if (result.streams.isEmpty()) {
                Result.failure(IllegalStateException("No downloadable media stream found for this ${platform.displayName} link."))
            } else {
                Result.success(result)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun extractYouTube(url: String): SocialExtractResult {
        val videoId = parseYouTubeVideoId(url)
            ?: throw IllegalArgumentException("Invalid YouTube link. Paste a video or Shorts link.")

        // Try iOS and Android InnerTube player clients first (often returns direct non-ciphered MP4 URLs)
        val clients = listOf(
            Triple("IOS", "19.29.1", "com.google.ios.youtube/19.29.1 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)"),
            Triple("ANDROID", "19.29.37", "com.google.android.youtube/19.29.37 (Linux; U; Android 14) gzip")
        )

        for ((clientName, clientVersion, userAgent) in clients) {
            val payload = JSONObject().apply {
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
                put("context", JSONObject().apply {
                    put("client", JSONObject().apply {
                        put("clientName", clientName)
                        put("clientVersion", clientVersion)
                        put("hl", "en")
                        put("gl", "US")
                    })
                })
            }.toString()

            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                .post(payload.toRequestBody(jsonMediaType))
                .header("User-Agent", userAgent)
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()

            runCatching {
                okHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string() ?: return@use null
                    val json = JSONObject(body)
                    val videoDetails = json.optJSONObject("videoDetails")
                    val title = videoDetails?.optString("title")?.takeIf { it.isNotBlank() }
                        ?: "YouTube_$videoId"
                    val author = videoDetails?.optString("author")?.takeIf { it.isNotBlank() }
                    val thumb = videoDetails?.optJSONObject("thumbnail")
                        ?.optJSONArray("thumbnails")
                        ?.let { arr -> if (arr.length() > 0) arr.getJSONObject(arr.length() - 1).optString("url") else null }
                        ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

                    val streamingData = json.optJSONObject("streamingData") ?: return@use null
                    val options = ArrayList<MediaStreamOption>()

                    // Progressive muxed formats (video + audio in a single MP4!)
                    streamingData.optJSONArray("formats")?.let { formats ->
                        for (i in 0 until formats.length()) {
                            val f = formats.getJSONObject(i)
                            val directUrl = f.optString("url")
                            if (directUrl.isBlank()) continue
                            val qualityLabel = f.optString("qualityLabel").ifBlank { "${f.optInt("height")}p" }
                            val mime = f.optString("mimeType").substringBefore(';').ifBlank { "video/mp4" }
                            val size = f.optString("contentLength").toLongOrNull()
                            options.add(
                                MediaStreamOption(
                                    id = "yt_prog_${f.optInt("itag")}",
                                    label = "MP4 Video + Audio",
                                    quality = qualityLabel,
                                    mimeType = mime,
                                    url = directUrl,
                                    sizeBytes = size,
                                    fileExtension = if (mime.contains("webm")) "webm" else "mp4"
                                )
                            )
                        }
                    }

                    // Best audio-only stream
                    streamingData.optJSONArray("adaptiveFormats")?.let { adaptive ->
                        var bestAudio: MediaStreamOption? = null
                        var bestBitrate = 0
                        for (i in 0 until adaptive.length()) {
                            val f = adaptive.getJSONObject(i)
                            val directUrl = f.optString("url")
                            if (directUrl.isBlank()) continue
                            val mime = f.optString("mimeType").substringBefore(';')
                            if (mime.startsWith("audio/")) {
                                val bitrate = f.optInt("bitrate", 0)
                                if (bitrate > bestBitrate) {
                                    bestBitrate = bitrate
                                    val ext = if (mime.contains("mp4")) "m4a" else "webm"
                                    bestAudio = MediaStreamOption(
                                        id = "yt_audio_${f.optInt("itag")}",
                                        label = "Audio Track (${bitrate / 1000} kbps)",
                                        quality = "Audio",
                                        mimeType = mime,
                                        url = directUrl,
                                        sizeBytes = f.optString("contentLength").toLongOrNull(),
                                        fileExtension = ext
                                    )
                                }
                            }
                        }
                        if (bestAudio != null) options.add(bestAudio)
                    }

                    if (options.isNotEmpty()) {
                        return SocialExtractResult(
                            platform = SocialPlatform.YOUTUBE,
                            title = title,
                            author = author,
                            thumbnailUrl = thumb,
                            originalUrl = url,
                            streams = options
                        )
                    }
                    null
                }
            }
        }

        // Fallback: Piped public instances / Cobalt
        val pipedMirrors = listOf(
            "https://pipedapi.kavin.rocks/streams/$videoId",
            "https://pipedapi.tokhmi.xyz/streams/$videoId"
        )
        for (mirror in pipedMirrors) {
            runCatching {
                val req = Request.Builder().url(mirror).header("User-Agent", desktopUa).build()
                okHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val json = JSONObject(resp.body?.string() ?: return@use)
                    val title = json.optString("title", "YouTube_$videoId")
                    val author = json.optString("uploader").takeIf { it.isNotBlank() }
                    val thumb = json.optString("thumbnailUrl").takeIf { it.isNotBlank() }
                    val options = ArrayList<MediaStreamOption>()
                    json.optJSONArray("videoStreams")?.let { vs ->
                        for (i in 0 until vs.length()) {
                            val s = vs.getJSONObject(i)
                            if (s.optBoolean("videoOnly", true)) continue
                            val streamUrl = s.optString("url")
                            if (streamUrl.isBlank()) continue
                            options.add(
                                MediaStreamOption(
                                    id = "piped_v_$i",
                                    label = "MP4 Video + Audio",
                                    quality = s.optString("quality", "HD"),
                                    mimeType = s.optString("mimeType", "video/mp4"),
                                    url = streamUrl,
                                    sizeBytes = s.optLong("contentLength", -1L).takeIf { it > 0 },
                                    fileExtension = "mp4"
                                )
                            )
                        }
                    }
                    if (options.isNotEmpty()) {
                        return SocialExtractResult(
                            platform = SocialPlatform.YOUTUBE,
                            title = title,
                            author = author,
                            thumbnailUrl = thumb,
                            originalUrl = url,
                            streams = options
                        )
                    }
                }
            }
        }

        // Final fallback via Cobalt API
        extractViaCobalt(url, SocialPlatform.YOUTUBE)?.let { return it }

        throw IllegalStateException("YouTube restricted direct stream extraction for this video. Try another link or retry shortly.")
    }

    private fun extractTikTok(url: String): SocialExtractResult {
        val resolvedUrl = resolveRedirectUrl(url)
        val encoded = URLEncoder.encode(resolvedUrl, "UTF-8")

        // Strategy 1: TikWM public JSON API (supports HD No-Watermark MP4, Audio & Photo slideshows)
        runCatching {
            val req = Request.Builder()
                .url("https://www.tikwm.com/api/?url=$encoded&hd=1")
                .header("User-Agent", desktopUa)
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string() ?: "")
                    if (json.optInt("code", -1) == 0) {
                        val data = json.optJSONObject("data")
                        if (data != null) {
                            val title = data.optString("title").ifBlank { "TikTok_${data.optString("id")}" }
                            val author = data.optJSONObject("author")?.optString("nickname")
                            val thumb = data.optString("cover").takeIf { it.isNotBlank() }
                            val streams = ArrayList<MediaStreamOption>()

                            data.optString("hdplay").takeIf { it.startsWith("http") }?.let { hd ->
                                streams.add(
                                    MediaStreamOption(
                                        id = "tt_hd",
                                        label = "HD No-Watermark MP4",
                                        quality = "HD",
                                        mimeType = "video/mp4",
                                        url = hd,
                                        sizeBytes = data.optLong("hd_size", -1L).takeIf { it > 0 },
                                        fileExtension = "mp4"
                                    )
                                )
                            }
                            data.optString("play").takeIf { it.startsWith("http") }?.let { sd ->
                                streams.add(
                                    MediaStreamOption(
                                        id = "tt_sd",
                                        label = "Standard No-Watermark MP4",
                                        quality = "SD",
                                        mimeType = "video/mp4",
                                        url = sd,
                                        sizeBytes = data.optLong("size", -1L).takeIf { it > 0 },
                                        fileExtension = "mp4"
                                    )
                                )
                            }
                            data.optString("wmplay").takeIf { it.startsWith("http") }?.let { wm ->
                                streams.add(
                                    MediaStreamOption(
                                        id = "tt_wm",
                                        label = "Original MP4 (Watermarked)",
                                        quality = "Orig",
                                        mimeType = "video/mp4",
                                        url = wm,
                                        fileExtension = "mp4"
                                    )
                                )
                            }
                            data.optString("music").takeIf { it.startsWith("http") }?.let { mp3 ->
                                streams.add(
                                    MediaStreamOption(
                                        id = "tt_audio",
                                        label = "Original Audio MP3",
                                        quality = "MP3",
                                        mimeType = "audio/mpeg",
                                        url = mp3,
                                        fileExtension = "mp3"
                                    )
                                )
                            }
                            data.optJSONArray("images")?.let { imgs ->
                                for (i in 0 until imgs.length()) {
                                    val imgUrl = imgs.optString(i)
                                    if (imgUrl.startsWith("http")) {
                                        streams.add(
                                            MediaStreamOption(
                                                id = "tt_img_$i",
                                                label = "Slide Photo ${i + 1}",
                                                quality = "IMG",
                                                mimeType = "image/jpeg",
                                                url = imgUrl,
                                                fileExtension = "jpg"
                                            )
                                        )
                                    }
                                }
                            }

                            if (streams.isNotEmpty()) {
                                return SocialExtractResult(
                                    platform = SocialPlatform.TIKTOK,
                                    title = title,
                                    author = author,
                                    thumbnailUrl = thumb,
                                    originalUrl = url,
                                    streams = streams
                                )
                            }
                        }
                    }
                }
            }
        }

        // Strategy 2: Direct TikTok HTML rehydration JSON
        runCatching {
            val html = fetchText(resolvedUrl, desktopUa)
            val parsed = parseTikTokHtml(html, resolvedUrl)
            if (parsed != null) return parsed
        }

        extractViaCobalt(resolvedUrl, SocialPlatform.TIKTOK)?.let { return it }
        throw IllegalStateException("Could not extract TikTok video. Make sure the post is public.")
    }

    private fun extractPinterest(url: String): SocialExtractResult {
        val resolvedUrl = resolveRedirectUrl(url)
        val html = fetchText(resolvedUrl, desktopUa)
        val parsed = parsePinterestHtml(html, resolvedUrl)
        if (parsed != null && parsed.streams.isNotEmpty()) return parsed

        extractViaCobalt(resolvedUrl, SocialPlatform.PINTEREST)?.let { return it }
        throw IllegalStateException("Could not extract media from this Pinterest pin.")
    }

    private fun extractInstagram(url: String): SocialExtractResult {
        val cleanUrl = url.substringBefore("?")
        val shortcodeMatch = Regex("""instagram\.com/(?:reel|reels|p|tv)/([A-Za-z0-9_-]+)""").find(cleanUrl)
        val shortcode = shortcodeMatch?.groupValues?.getOrNull(1)

        if (shortcode != null) {
            // Try public embed page first
            runCatching {
                val embedHtml = fetchText("https://www.instagram.com/p/$shortcode/embed/captioned/", desktopUa)
                val parsed = parseInstagramHtml(embedHtml, url, shortcode)
                if (parsed != null && parsed.streams.isNotEmpty()) return parsed
            }
        }

        // Fallback: Cobalt API handles IG Reels, Posts & Carousels cleanly
        extractViaCobalt(url, SocialPlatform.INSTAGRAM)?.let { return it }
        throw IllegalStateException("Could not extract Instagram post. Private accounts cannot be downloaded.")
    }

    private fun extractFacebook(url: String): SocialExtractResult {
        val resolvedUrl = resolveRedirectUrl(url)
        // Fetch desktop HTML to read embedded video JSON fields
        runCatching {
            val html = fetchText(
                resolvedUrl,
                desktopUa,
                extraHeaders = mapOf("Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            )
            val parsed = parseFacebookHtml(html, resolvedUrl)
            if (parsed != null && parsed.streams.isNotEmpty()) return parsed
        }

        // Mobile fallback
        runCatching {
            val mobileUrl = resolvedUrl.replace("://www.facebook.com", "://m.facebook.com")
            val html = fetchText(mobileUrl, mobileUa)
            val parsed = parseFacebookHtml(html, resolvedUrl)
            if (parsed != null && parsed.streams.isNotEmpty()) return parsed
        }

        extractViaCobalt(resolvedUrl, SocialPlatform.FACEBOOK)?.let { return it }
        throw IllegalStateException("Could not extract Facebook video. Check that the video is public.")
    }

    private fun extractDirectUrl(url: String): SocialExtractResult {
        val headReq = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", desktopUa)
            .build()

        var contentType = "application/octet-stream"
        var contentLength: Long? = null
        runCatching {
            okHttpClient.newCall(headReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    contentType = resp.header("Content-Type")?.substringBefore(';')?.trim() ?: contentType
                    contentLength = resp.header("Content-Length")?.toLongOrNull()
                }
            }
        }
        val rawName = url.substringBefore('?').substringAfterLast('/', "download_file").ifBlank { "download_file" }
        val mime = if (contentType == "application/octet-stream") MegaApiClient.guessMimeType(rawName) else contentType
        val ext = rawName.substringAfterLast('.', "").ifBlank {
            when {
                mime.startsWith("video/") -> "mp4"
                mime.startsWith("image/") -> "jpg"
                mime.startsWith("audio/") -> "mp3"
                else -> "bin"
            }
        }
        return SocialExtractResult(
            platform = SocialPlatform.DIRECT,
            title = rawName,
            originalUrl = url,
            streams = listOf(
                MediaStreamOption(
                    id = "direct_0",
                    label = "Direct Turbo Stream",
                    quality = ext.uppercase(),
                    mimeType = mime,
                    url = url,
                    sizeBytes = contentLength,
                    fileExtension = ext
                )
            )
        )
    }

    private fun extractViaCobalt(url: String, platform: SocialPlatform): SocialExtractResult? {
        val cobaltEndpoints = listOf("https://api.cobalt.tools/")
        val bodyStr = JSONObject().apply {
            put("url", url)
            put("videoQuality", "1080")
        }.toString()

        for (endpoint in cobaltEndpoints) {
            val result = runCatching {
                val req = Request.Builder()
                    .url(endpoint)
                    .post(bodyStr.toRequestBody(jsonMediaType))
                    .header("Accept", "application/json")
                    .header("User-Agent", desktopUa)
                    .build()
                okHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val json = JSONObject(resp.body?.string() ?: return@use null)
                    val status = json.optString("status")
                    val streams = ArrayList<MediaStreamOption>()
                    when (status) {
                        "tunnel", "redirect", "stream" -> {
                            val streamUrl = json.optString("url")
                            if (streamUrl.startsWith("http")) {
                                val fileName = json.optString("filename").ifBlank { "${platform.shortBadge}_media.mp4" }
                                val mime = MegaApiClient.guessMimeType(fileName)
                                val ext = fileName.substringAfterLast('.', "mp4")
                                streams.add(
                                    MediaStreamOption(
                                        id = "cobalt_main",
                                        label = "HD Direct Stream",
                                        quality = "HD",
                                        mimeType = mime,
                                        url = streamUrl,
                                        fileExtension = ext
                                    )
                                )
                            }
                        }
                        "picker" -> {
                            val picker: JSONArray? = json.optJSONArray("picker")
                            if (picker != null) {
                                for (i in 0 until picker.length()) {
                                    val item = picker.getJSONObject(i)
                                    val itemUrl = item.optString("url")
                                    val type = item.optString("type", "video")
                                    if (itemUrl.startsWith("http")) {
                                        val isPhoto = type == "photo"
                                        streams.add(
                                            MediaStreamOption(
                                                id = "cobalt_pick_$i",
                                                label = if (isPhoto) "Photo ${i + 1}" else "Video ${i + 1}",
                                                quality = if (isPhoto) "IMG" else "HD",
                                                mimeType = if (isPhoto) "image/jpeg" else "video/mp4",
                                                url = itemUrl,
                                                fileExtension = if (isPhoto) "jpg" else "mp4"
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (streams.isNotEmpty()) {
                        SocialExtractResult(
                            platform = platform,
                            title = "${platform.displayName} Media",
                            originalUrl = url,
                            streams = streams
                        )
                    } else null
                }
            }.getOrNull()
            if (result != null) return result
        }
        return null
    }

    private fun resolveRedirectUrl(url: String): String {
        return runCatching {
            val req = Request.Builder().url(url).head().header("User-Agent", desktopUa).build()
            okHttpClient.newCall(req).execute().use { resp ->
                resp.request.url.toString()
            }
        }.getOrDefault(url)
    }

    private fun fetchText(
        url: String,
        userAgent: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): String {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept-Language", "en-US,en;q=0.9")
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        okHttpClient.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            return resp.body?.string() ?: ""
        }
    }

    companion object {
        fun detectPlatform(rawUrl: String): SocialPlatform {
            val lower = rawUrl.trim().lowercase()
            return when {
                lower.contains("mega.nz") || lower.contains("mega.co.nz") || lower.contains("mega.io") -> SocialPlatform.MEGA
                lower.contains("youtube.com") || lower.contains("youtu.be") -> SocialPlatform.YOUTUBE
                lower.contains("tiktok.com") -> SocialPlatform.TIKTOK
                lower.contains("instagram.com") || lower.contains("instagr.am") -> SocialPlatform.INSTAGRAM
                lower.contains("facebook.com") || lower.contains("fb.watch") || lower.contains("fb.com") -> SocialPlatform.FACEBOOK
                lower.contains("pinterest.") || lower.contains("pin.it") -> SocialPlatform.PINTEREST
                else -> SocialPlatform.DIRECT
            }
        }

        fun parseYouTubeVideoId(url: String): String? {
            val patterns = listOf(
                Regex("""(?:v=|/videos/|embed/|youtu\.be/|/shorts/|/live/)([A-Za-z0-9_-]{11})""")
            )
            for (p in patterns) {
                p.find(url)?.groupValues?.getOrNull(1)?.let { return it }
            }
            return null
        }

        fun parsePinterestHtml(html: String, originalUrl: String): SocialExtractResult? {
            val streams = ArrayList<MediaStreamOption>()
            val seen = HashSet<String>()

            // Look for HD MP4 video streams on v1.pinimg.com
            val videoRegex = Regex("""https://v[0-9]*\.pinimg\.com/videos/[^\s"'\\<>]+\.mp4""")
            videoRegex.findAll(html.replace("\\/", "/")).forEachIndexed { idx, match ->
                val vUrl = match.value
                if (seen.add(vUrl)) {
                    val quality = if (vUrl.contains("720")) "720p" else "MP4"
                    streams.add(
                        MediaStreamOption(
                            id = "pin_vid_$idx",
                            label = "Pinterest Video",
                            quality = quality,
                            mimeType = "video/mp4",
                            url = vUrl,
                            fileExtension = "mp4"
                        )
                    )
                }
            }

            // Look for original full-res images
            val origImgRegex = Regex("""https://i\.pinimg\.com/originals/[^\s"'\\<>]+\.(?:jpg|jpeg|png|webp)""")
            origImgRegex.findAll(html.replace("\\/", "/")).take(3).forEachIndexed { idx, match ->
                val iUrl = match.value
                if (seen.add(iUrl)) {
                    val ext = iUrl.substringAfterLast('.', "jpg")
                    streams.add(
                        MediaStreamOption(
                            id = "pin_orig_$idx",
                            label = "Original HD Image",
                            quality = "ORIG",
                            mimeType = MegaApiClient.guessMimeType(iUrl),
                            url = iUrl,
                            fileExtension = ext
                        )
                    )
                }
            }

            // Secondary fallback: og:video / og:image meta tags
            val ogVideo = extractMetaContent(html, "og:video")
            if (ogVideo != null && ogVideo.startsWith("http") && seen.add(ogVideo)) {
                streams.add(
                    MediaStreamOption(
                        id = "pin_og_vid",
                        label = "Pinterest Video",
                        quality = "HD",
                        mimeType = "video/mp4",
                        url = ogVideo,
                        fileExtension = "mp4"
                    )
                )
            }
            val ogImage = extractMetaContent(html, "og:image")
            if (ogImage != null && ogImage.startsWith("http") && seen.add(ogImage)) {
                streams.add(
                    MediaStreamOption(
                        id = "pin_og_img",
                        label = "Pin Image",
                        quality = "IMG",
                        mimeType = "image/jpeg",
                        url = ogImage,
                        fileExtension = "jpg"
                    )
                )
            }

            if (streams.isEmpty()) return null
            val title = extractMetaContent(html, "og:title")?.ifBlank { null } ?: "Pinterest_Pin"
            return SocialExtractResult(
                platform = SocialPlatform.PINTEREST,
                title = title,
                thumbnailUrl = ogImage,
                originalUrl = originalUrl,
                streams = streams
            )
        }

        fun parseFacebookHtml(html: String, originalUrl: String): SocialExtractResult? {
            val streams = ArrayList<MediaStreamOption>()
            val seen = HashSet<String>()

            fun extractJsonUrl(key: String): String? {
                val regex = Regex(""""$key"\s*:\s*"([^"]+)"""")
                val raw = regex.find(html)?.groupValues?.getOrNull(1) ?: return null
                return decodeJsonEscapes(raw).takeIf { it.startsWith("http") }
            }

            listOf(
                "browser_native_hd_url" to "HD Video",
                "playable_url_quality_hd" to "HD Video",
                "hd_src" to "HD Video",
                "browser_native_sd_url" to "SD Video",
                "playable_url" to "SD Video",
                "sd_src" to "SD Video"
            ).forEachIndexed { idx, (key, label) ->
                val found = extractJsonUrl(key)
                if (found != null && seen.add(found)) {
                    streams.add(
                        MediaStreamOption(
                            id = "fb_$idx",
                            label = "Facebook $label",
                            quality = if (label.startsWith("HD")) "HD" else "SD",
                            mimeType = "video/mp4",
                            url = found,
                            fileExtension = "mp4"
                        )
                    )
                }
            }

            if (streams.isEmpty()) return null
            val title = extractMetaContent(html, "og:title")?.ifBlank { null } ?: "Facebook_Video"
            val thumb = extractMetaContent(html, "og:image")
            return SocialExtractResult(
                platform = SocialPlatform.FACEBOOK,
                title = title,
                thumbnailUrl = thumb,
                originalUrl = originalUrl,
                streams = streams
            )
        }

        fun parseInstagramHtml(html: String, originalUrl: String, shortcode: String): SocialExtractResult? {
            val streams = ArrayList<MediaStreamOption>()
            val seen = HashSet<String>()

            val videoRegex = Regex(""""video_url"\s*:\s*"([^"]+)"""")
            videoRegex.findAll(html).forEachIndexed { idx, match ->
                val decoded = decodeJsonEscapes(match.groupValues[1])
                if (decoded.startsWith("http") && seen.add(decoded)) {
                    streams.add(
                        MediaStreamOption(
                            id = "ig_vid_$idx",
                            label = "Instagram Reel/Video",
                            quality = "HD",
                            mimeType = "video/mp4",
                            url = decoded,
                            fileExtension = "mp4"
                        )
                    )
                }
            }

            val imgRegex = Regex(""""display_url"\s*:\s*"([^"]+)"""")
            imgRegex.findAll(html).take(4).forEachIndexed { idx, match ->
                val decoded = decodeJsonEscapes(match.groupValues[1])
                if (decoded.startsWith("http") && seen.add(decoded)) {
                    streams.add(
                        MediaStreamOption(
                            id = "ig_img_$idx",
                            label = "Instagram Photo",
                            quality = "HD",
                            mimeType = "image/jpeg",
                            url = decoded,
                            fileExtension = "jpg"
                        )
                    )
                }
            }

            if (streams.isEmpty()) return null
            return SocialExtractResult(
                platform = SocialPlatform.INSTAGRAM,
                title = "Instagram_$shortcode",
                originalUrl = originalUrl,
                streams = streams
            )
        }

        fun parseTikTokHtml(html: String, originalUrl: String): SocialExtractResult? {
            val playRegex = Regex(""""playAddr"\s*:\s*"([^"]+)"""")
            val found = playRegex.find(html)?.groupValues?.getOrNull(1)?.let(::decodeJsonEscapes)
                ?: return null
            if (!found.startsWith("http")) return null
            return SocialExtractResult(
                platform = SocialPlatform.TIKTOK,
                title = "TikTok_Video",
                originalUrl = originalUrl,
                streams = listOf(
                    MediaStreamOption(
                        id = "tt_html",
                        label = "TikTok MP4",
                        quality = "HD",
                        mimeType = "video/mp4",
                        url = found,
                        headers = mapOf("Referer" to "https://www.tiktok.com/"),
                        fileExtension = "mp4"
                    )
                )
            )
        }

        private fun extractMetaContent(html: String, propertyName: String): String? {
            val p1 = Regex("""<meta[^>]+(?:property|name)=["']${Regex.escape(propertyName)}["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            val p2 = Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']${Regex.escape(propertyName)}["']""", RegexOption.IGNORE_CASE)
            val raw = p1.find(html)?.groupValues?.getOrNull(1)
                ?: p2.find(html)?.groupValues?.getOrNull(1)
                ?: return null
            return raw.replace("&amp;", "&").replace("&#x2F;", "/")
        }

        private fun decodeJsonEscapes(raw: String): String {
            return raw
                .replace("\\/", "/")
                .replace("\\u0026", "&")
                .replace("\\u0025", "%")
                .replace("\\u003d", "=")
                .replace("\\u003D", "=")
                .replace("\\u003a", ":")
                .replace("\\u003A", ":")
        }
    }
}
