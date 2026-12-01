package com.example.engine.inpaint

import android.net.Uri

enum class InpaintEngineMode(
    val displayName: String,
    val shortLabel: String,
    val description: String
) {
    HYBRID_PATCH_AI(
        displayName = "LaMa-Style Hybrid AI",
        shortLabel = "Hybrid AI",
        description = "Multi-scale FMM structure + exemplar patch texture synthesis. Best for complex textures."
    ),
    FAST_TELEA_FMM(
        displayName = "Fast Telea FMM",
        shortLabel = "Turbo FMM",
        description = "Ultra-fast gradient-weighted marching fill. Best for dates, logos & text."
    ),
    HARMONIC_DIFFUSION(
        displayName = "Harmonic Diffusion",
        shortLabel = "Smooth AI",
        description = "Edge-aware anisotropic diffusion. Best for gradients, skies & translucent watermarks."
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

    fun clamped(minSize: Float = 0.03f): NormalizedBox {
        val l = left.coerceIn(0f, 1f - minSize)
        val t = top.coerceIn(0f, 1f - minSize)
        val r = right.coerceIn(l + minSize, 1f)
        val b = bottom.coerceIn(t + minSize, 1f)
        return copy(left = l, top = t, right = r, bottom = b)
    }
}

data class InpaintConfig(
    val mode: InpaintEngineMode = InpaintEngineMode.HYBRID_PATCH_AI,
    val featherPx: Int = 4,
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
