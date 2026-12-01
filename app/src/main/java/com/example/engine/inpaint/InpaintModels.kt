package com.example.engine.inpaint

import android.net.Uri

enum class InpaintEngineMode(
    val displayName: String,
    val shortLabel: String,
    val description: String,
    val isOffline: Boolean
) {
    HYBRID_PATCH_AI(
        displayName = "PatchMatch Content-Aware",
        shortLabel = "PatchMatch AI",
        description = "Instant 100% offline Barnes PatchMatch + harmonic lighting blend.",
        isOffline = true
    ),
    OFFLINE_NEURAL_AI(
        displayName = "MI-GAN Neural AI (ONNX)",
        shortLabel = "Neural AI",
        description = "Open-source deep neural inpainting model running 100% offline on device.",
        isOffline = true
    ),
    CLOUD_GEMINI_AI(
        displayName = "Gemini Generative AI",
        shortLabel = "Gemini AI",
        description = "Cloud generative reconstruction via Firebase AI Logic for complex scenes.",
        isOffline = false
    ),
    FAST_TELEA_FMM(
        displayName = "Fast Telea FMM",
        shortLabel = "Turbo FMM",
        description = "Ultra-fast offline gradient-weighted marching fill for text & dates.",
        isOffline = true
    ),
    HARMONIC_DIFFUSION(
        displayName = "Harmonic Diffusion",
        shortLabel = "Smooth AI",
        description = "Offline edge-aware anisotropic diffusion for skies & smooth gradients.",
        isOffline = true
    )
}

data class NormalizedBox(
    val id: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)

    fun clamped(minSize: Float = 0.015f): NormalizedBox {
        val l = left.coerceIn(0f, 1f - minSize)
        val t = top.coerceIn(0f, 1f - minSize)
        val r = right.coerceIn(l + minSize, 1f)
        val b = bottom.coerceIn(t + minSize, 1f)
        return copy(left = l, top = t, right = r, bottom = b)
    }
}

enum class WatermarkMaskMode(
    val shortLabel: String,
    val description: String
) {
    SMART_TEXT_LOGO(
        shortLabel = "Smart Text/Logo",
        description = "Masks only watermark strokes/logos inside the box, keeping real background textures intact."
    ),
    FULL_BOX(
        shortLabel = "Full Area",
        description = "Reconstructs the entire box using structure-guided or generative synthesis."
    )
}

data class InpaintConfig(
    val mode: InpaintEngineMode = InpaintEngineMode.HYBRID_PATCH_AI,
    val maskMode: WatermarkMaskMode = WatermarkMaskMode.SMART_TEXT_LOGO,
    val featherPx: Int = 6,
    val patchRadius: Int = 2,
    val qualityScale: Float = 1.0f
)

enum class LoadedMediaKind {
    NONE,
    IMAGE,
    VIDEO
}

data class LoadedMediaInfo(
    val kind: LoadedMediaKind = LoadedMediaKind.NONE,
    val uri: Uri? = null,
    val fileName: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0L,
    val rotationDegrees: Int = 0,
    val isSampleDemo: Boolean = false
)

data class VideoExportState(
    val isExporting: Boolean = false,
    val progress: Float = 0f,
    val statusText: String = "",
    val elapsedMs: Long = 0L
)

/**
 * Transforms a UI-normalized box (origin top-left in display orientation) into
 * raw coded frame normalized coordinates (origin top-left in unrotated buffer)
 * based on video rotation metadata (0, 90, 180, 270).
 */
fun mapDisplayBoxToRawTopLeft(box: NormalizedBox, rotationDegrees: Int): NormalizedBox {
    val rot = ((rotationDegrees % 360) + 360) % 360
    return when (rot) {
        90 -> NormalizedBox(
            id = box.id,
            left = box.top,
            top = 1f - box.right,
            right = box.bottom,
            bottom = 1f - box.left
        )
        180 -> NormalizedBox(
            id = box.id,
            left = 1f - box.right,
            top = 1f - box.bottom,
            right = 1f - box.left,
            bottom = 1f - box.top
        )
        270 -> NormalizedBox(
            id = box.id,
            left = 1f - box.bottom,
            top = box.left,
            right = 1f - box.top,
            bottom = box.right
        )
        else -> box
    }.clamped(minSize = 0.01f)
}
