package com.example.engine.social

import com.example.engine.mega.MegaFolderEntry
import com.example.engine.mega.MegaResolvedFile

enum class SocialPlatform(val displayName: String, val shortBadge: String) {
    MEGA("MEGA.nz", "MEGA"),
    YOUTUBE("YouTube", "YT"),
    TIKTOK("TikTok", "TIKTOK"),
    INSTAGRAM("Instagram", "IG"),
    FACEBOOK("Facebook", "FB"),
    PINTEREST("Pinterest", "PIN"),
    DIRECT("Direct Link", "HTTP")
}

data class MediaStreamOption(
    val id: String,
    val label: String,
    val quality: String,
    val mimeType: String,
    val url: String,
    val sizeBytes: Long? = null,
    val headers: Map<String, String> = emptyMap(),
    val fileExtension: String = "mp4"
)

data class SocialExtractResult(
    val platform: SocialPlatform,
    val title: String,
    val author: String? = null,
    val thumbnailUrl: String? = null,
    val originalUrl: String,
    val streams: List<MediaStreamOption>
)

sealed class UnifiedAnalyzeResult {
    data class MegaFile(val file: MegaResolvedFile) : UnifiedAnalyzeResult()
    data class MegaFolder(val folderId: String, val files: List<MegaFolderEntry>) : UnifiedAnalyzeResult()
    data class SocialMedia(val media: SocialExtractResult) : UnifiedAnalyzeResult()
    data class Error(val message: String) : UnifiedAnalyzeResult()
}
