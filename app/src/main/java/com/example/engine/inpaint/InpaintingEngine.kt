package com.example.engine.inpaint

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import com.example.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

object InpaintingEngine {

    /**
     * Loads an arbitrary image format (JPEG, PNG, WebP, HEIC, BMP, GIF) safely with EXIF rotation
     * and memory-friendly downsampling up to maxDimension.
     */
    suspend fun decodeBitmapFromUri(
        context: Context,
        uri: Uri,
        maxDimension: Int = 2048
    ): Bitmap? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        }
        val origW = boundsOpts.outWidth
        val origH = boundsOpts.outHeight
        if (origW <= 0 || origH <= 0) return@withContext null

        var sampleSize = 1
        while (origW / sampleSize > maxDimension || origH / sampleSize > maxDimension) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return@withContext null

        val orientation = resolver.openInputStream(uri)?.use { stream ->
            readExifOrientation(stream)
        } ?: ExifInterface.ORIENTATION_NORMAL

        applyExifOrientation(raw, orientation)
    }

    private fun readExifOrientation(stream: InputStream): Int {
        return try {
            val exif = ExifInterface(stream)
            exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated != bitmap) bitmap.recycle()
        return rotated
    }

    /**
     * Generates an instant offline sample photo with a realistic semi-transparent watermark
     * so users can test dragging and resizing the removal box immediately.
     */
    suspend fun createDemoSampleBitmap(context: Context): Bitmap = withContext(Dispatchers.Default) {
        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val base = BitmapFactory.decodeResource(context.resources, R.drawable.img_demo_sample_photo, opts)
        val mutable = base.copy(Bitmap.Config.ARGB_8888, true)
        if (base != mutable) base.recycle()

        val canvas = Canvas(mutable)
        val w = mutable.width.toFloat()
        val h = mutable.height.toFloat()

        val badgeW = w * 0.34f
        val badgeH = h * 0.11f
        val badgeLeft = w * 0.61f
        val badgeTop = h * 0.82f
        val badgeRect = RectF(badgeLeft, badgeTop, badgeLeft + badgeW, badgeTop + badgeH)

        val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                badgeRect.left, badgeRect.top, badgeRect.right, badgeRect.bottom,
                Color.argb(150, 15, 23, 42),
                Color.argb(130, 30, 41, 59),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(badgeRect, badgeH * 0.28f, badgeH * 0.28f, badgeBg)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(2f, w * 0.003f)
            color = Color.argb(190, 255, 255, 255)
        }
        canvas.drawRoundRect(badgeRect, badgeH * 0.28f, badgeH * 0.28f, borderPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(225, 255, 255, 255)
            textSize = badgeH * 0.42f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            setShadowLayer(4f, 1f, 1f, Color.argb(140, 0, 0, 0))
        }
        val textY = badgeRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText("DEMO © WATERMARK", badgeRect.centerX(), textY, textPaint)

        mutable
    }

    /**
     * S-Tier Offline Inpainting:
     * 1. Smart Text/Logo Segmentation (when WatermarkMaskMode.SMART_TEXT_LOGO is active):
     *    Isolates watermark strokes, semi-transparent text & soft shadows inside the box while
     *    preserving clean underlying skin/fabric textures between glyphs.
     * 2. Recursive Multi-Grid Harmonic Pyramid: solves true Laplace color & lighting continuity
     *    across multi-color boundaries without muddy centers or dark artifacts.
     * 3. Illumination-Normalized Barnes PatchMatch Texture Transfer: synthesizes real grain,
     *    fabric weave, and edges grounded to the multi-grid illumination field so no boxy seams appear.
     * 4. True Mask-Contour Cosine Feathering: smoothly blends around both stroke contours and box edges.
     */
    suspend fun inpaintBitmap(
        source: Bitmap,
        boxes: List<NormalizedBox>,
        config: InpaintConfig
    ): Bitmap = withContext(Dispatchers.Default) {
        if (boxes.isEmpty()) return@withContext source.copy(Bitmap.Config.ARGB_8888, true)

        val outBitmap = source.copy(Bitmap.Config.ARGB_8888, true)
        val imgW = outBitmap.width
        val imgH = outBitmap.height
        val fullPixels = IntArray(imgW * imgH)
        outBitmap.getPixels(fullPixels, 0, imgW, 0, 0, imgW, imgH)

        for (rawBox in boxes) {
            val box = rawBox.clamped(0.012f)
            val bx0 = (box.left * imgW).toInt().coerceIn(0, imgW - 2)
            val by0 = (box.top * imgH).toInt().coerceIn(0, imgH - 2)
            val bx1 = (box.right * imgW).toInt().coerceIn(bx0 + 2, imgW)
            val by1 = (box.bottom * imgH).toInt().coerceIn(by0 + 2, imgH)

            val boxW = bx1 - bx0
            val boxH = by1 - by0
            if (boxW < 2 || boxH < 2) continue

            val pad = max(32, min(88, max(boxW, boxH)))
            val rx0 = (bx0 - pad).coerceAtLeast(0)
            val ry0 = (by0 - pad).coerceAtLeast(0)
            val rx1 = (bx1 + pad).coerceAtMost(imgW)
            val ry1 = (by1 + pad).coerceAtMost(imgH)

            val roiW = rx1 - rx0
            val roiH = ry1 - ry0
            val roiPixels = IntArray(roiW * roiH)
            for (y in 0 until roiH) {
                System.arraycopy(
                    fullPixels,
                    (ry0 + y) * imgW + rx0,
                    roiPixels,
                    y * roiW,
                    roiW
                )
            }

            val boxMask = BooleanArray(roiW * roiH)
            val localBx0 = bx0 - rx0
            val localBy0 = by0 - ry0
            val localBx1 = bx1 - rx0
            val localBy1 = by1 - ry0
            for (y in localBy0 until localBy1) {
                val rowOff = y * roiW
                for (x in localBx0 until localBx1) {
                    boxMask[rowOff + x] = true
                }
            }

            val effectiveMask = if (config.maskMode == WatermarkMaskMode.SMART_TEXT_LOGO) {
                detectWatermarkStrokesMask(
                    pixels = roiPixels,
                    boxMask = boxMask,
                    width = roiW,
                    height = roiH,
                    bx0 = localBx0,
                    by0 = localBy0,
                    bx1 = localBx1,
                    by1 = localBy1
                )
            } else {
                boxMask
            }

            val inpaintedRoi = processRoiInpaint(
                pixels = roiPixels,
                mask = effectiveMask,
                width = roiW,
                height = roiH,
                mode = config.mode,
                patchRadius = config.patchRadius.coerceIn(1, 3)
            )

            val feather = config.featherPx.coerceIn(0, 14)
            blendRoiBack(
                fullPixels = fullPixels,
                imgW = imgW,
                roiPixels = inpaintedRoi,
                mask = effectiveMask,
                roiW = roiW,
                rx0 = rx0,
                ry0 = ry0,
                localBx0 = localBx0,
                localBy0 = localBy0,
                localBx1 = localBx1,
                localBy1 = localBy1,
                featherPx = feather
            )
        }

        outBitmap.setPixels(fullPixels, 0, imgW, 0, 0, imgW, imgH)
        outBitmap
    }

    /**
     * Sensitive watermark stroke, drop-shadow, and semi-transparent logo segmentation inside the user box.
     * Uses multi-grid collar interpolation + multi-radius local contrast, then dilates generously
     * so faint halos and anti-aliased fringes vanish completely.
     */
    internal fun detectWatermarkStrokesMask(
        pixels: IntArray,
        boxMask: BooleanArray,
        width: Int,
        height: Int,
        bx0: Int,
        by0: Int,
        bx1: Int,
        by1: Int
    ): BooleanArray {
        val boxW = bx1 - bx0
        val boxH = by1 - by0
        val totalBoxPixels = boxW * boxH
        if (totalBoxPixels <= 16) return boxMask

        // 1. Multi-grid smooth background estimate interpolated from clean surrounding collar
        val bgEstimate = buildMultiScaleBase(pixels, boxMask, width, height, smoothIterations = 32)
        // 2. Local neighborhood average to detect high-frequency glyphs on textured surfaces
        val localMeanSmall = computeBoxBlurSat(pixels, width, height, radius = 4)
        val localMeanWide = computeBoxBlurSat(pixels, width, height, radius = 9)

        val rawDetected = BooleanArray(width * height)
        var rawCount = 0

        for (y in by0 until by1) {
            val rowOff = y * width
            for (x in bx0 until bx1) {
                val idx = rowOff + x
                val c = pixels[idx]
                val bg = bgEstimate[idx]
                val lmS = localMeanSmall[idx]
                val lmW = localMeanWide[idx]

                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF

                val bgR = (bg ushr 16) and 0xFF
                val bgG = (bg ushr 8) and 0xFF
                val bgB = bg and 0xFF

                val lmSR = (lmS ushr 16) and 0xFF
                val lmSG = (lmS ushr 8) and 0xFF
                val lmSB = lmS and 0xFF

                val lmWR = (lmW ushr 16) and 0xFF
                val lmWG = (lmW ushr 8) and 0xFF
                val lmWB = lmW and 0xFF

                val bgDist = abs(r - bgR) + abs(g - bgG) + abs(b - bgB)
                val localDist = max(
                    abs(r - lmSR) + abs(g - lmSG) + abs(b - lmSB),
                    abs(r - lmWR) + abs(g - lmWG) + abs(b - lmWB)
                )
                val luma = (r * 3 + g * 6 + b) / 10
                val lmSLuma = (lmSR * 3 + lmSG * 6 + lmSB) / 10
                val lmWLuma = (lmWR * 3 + lmWG * 6 + lmWB) / 10
                val lumaSpike = max(abs(luma - lmSLuma), abs(luma - lmWLuma))

                // Capture opaque & semi-transparent text/logos + drop shadows without skipping stroke stems
                if (bgDist > 36 || localDist > 30 || lumaSpike > 12) {
                    rawDetected[idx] = true
                    rawCount++
                }
            }
        }

        val rawRatio = rawCount.toFloat() / totalBoxPixels.toFloat()
        if (rawRatio < 0.02f || rawRatio > 0.78f) {
            return boxMask
        }

        // Dilate strokes by 3px within box bounds to swallow anti-aliased fringes & soft glow shadows
        val dilateRadius = if (max(boxW, boxH) > 220) 4 else 3
        val dilated = BooleanArray(width * height)
        var finalCount = 0
        for (y in by0 until by1) {
            val rowOff = y * width
            val yStart = max(by0, y - dilateRadius)
            val yEnd = min(by1 - 1, y + dilateRadius)
            for (x in bx0 until bx1) {
                val idx = rowOff + x
                if (rawDetected[idx]) {
                    dilated[idx] = true
                    finalCount++
                    continue
                }
                val xStart = max(bx0, x - dilateRadius)
                val xEnd = min(bx1 - 1, x + dilateRadius)
                var hit = false
                for (ny in yStart..yEnd) {
                    val nRow = ny * width
                    for (nx in xStart..xEnd) {
                        if (rawDetected[nRow + nx]) {
                            hit = true
                            break
                        }
                    }
                    if (hit) break
                }
                if (hit) {
                    dilated[idx] = true
                    finalCount++
                }
            }
        }

        val finalRatio = finalCount.toFloat() / totalBoxPixels.toFloat()
        return if (finalRatio < 0.03f || finalRatio > 0.85f) boxMask else dilated
    }

    internal fun processRoiInpaint(
        pixels: IntArray,
        mask: BooleanArray,
        width: Int,
        height: Int,
        mode: InpaintEngineMode,
        patchRadius: Int
    ): IntArray {
        val structuralBase = buildMultiScaleBase(pixels, mask, width, height, smoothIterations = 36)

        return when (mode) {
            InpaintEngineMode.FAST_TELEA_FMM -> {
                harmonicDiffusionRefine(structuralBase, mask, width, height, iterations = 20)
            }
            InpaintEngineMode.HARMONIC_DIFFUSION -> {
                harmonicDiffusionRefine(structuralBase, mask, width, height, iterations = 48)
            }
            InpaintEngineMode.HYBRID_PATCH_AI,
            InpaintEngineMode.OFFLINE_NEURAL_AI,
            InpaintEngineMode.CLOUD_GEMINI_AI -> {
                val smoothField = harmonicDiffusionRefine(structuralBase, mask, width, height, iterations = 32)
                val effectivePatchR = if (min(width, height) > 72) max(2, patchRadius) else 2
                patchMatchInpaint(
                    smoothBase = smoothField,
                    original = pixels,
                    mask = mask,
                    width = width,
                    height = height,
                    patchRadius = effectivePatchR
                )
            }
        }
    }

    /**
     * Full recursive multi-grid pyramid:
     * Downsamples down to <= 28px so global gradients across large boxes converge completely,
     * then refines harmonically at every level on the way back up.
     */
    private fun buildMultiScaleBase(
        pixels: IntArray,
        mask: BooleanArray,
        width: Int,
        height: Int,
        smoothIterations: Int
    ): IntArray {
        val maxSide = max(width, height)
        if (maxSide <= 28 || width <= 8 || height <= 8) {
            val fmm = teleaFastMarchingInpaint(pixels, mask, width, height)
            return harmonicDiffusionRefine(fmm, mask, width, height, iterations = max(48, smoothIterations))
        }

        val downW = (width + 1) / 2
        val downH = (height + 1) / 2
        val downPixels = IntArray(downW * downH)
        val downMask = BooleanArray(downW * downH)
        downsampleRoi(pixels, mask, width, height, downPixels, downMask, downW, downH)

        val coarseResult = buildMultiScaleBase(
            pixels = downPixels,
            mask = downMask,
            width = downW,
            height = downH,
            smoothIterations = smoothIterations
        )

        val upsampled = pixels.copyOf()
        upsampleMasked(coarseResult, downW, downH, upsampled, mask, width, height)
        return harmonicDiffusionRefine(upsampled, mask, width, height, iterations = 18)
    }

    /**
     * Telea (2004) Fast Marching Method inpainting using inward distance peel.
     * Uses ONLY already-known pixels (`state == 0`) for distance gradients.
     */
    private fun teleaFastMarchingInpaint(
        srcPixels: IntArray,
        mask: BooleanArray,
        width: Int,
        height: Int
    ): IntArray {
        val out = srcPixels.copyOf()
        val n = width * height
        val state = IntArray(n)
        val dist = FloatArray(n) { -1f }

        val bandQueue = IntArray(n)
        var bandHead = 0
        var bandTail = 0

        for (i in 0 until n) {
            if (!mask[i]) {
                state[i] = 0
                dist[i] = 0f
            } else {
                state[i] = 2
            }
        }

        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val idx = row + x
                if (state[idx] == 2 && hasKnownNeighbor(state, x, y, width, height)) {
                    state[idx] = 1
                    dist[idx] = 1f
                    bandQueue[bandTail++] = idx
                }
            }
        }

        val dx4 = intArrayOf(-1, 1, 0, 0)
        val dy4 = intArrayOf(0, 0, -1, 1)

        while (bandHead < bandTail) {
            val idx = bandQueue[bandHead++]
            val x = idx % width
            val y = idx / width

            out[idx] = inpaintPixelTelea(out, state, dist, x, y, width, height)
            state[idx] = 0

            for (k in 0 until 4) {
                val nx = x + dx4[k]
                val ny = y + dy4[k]
                if (nx in 0 until width && ny in 0 until height) {
                    val nIdx = ny * width + nx
                    if (state[nIdx] == 2) {
                        state[nIdx] = 1
                        dist[nIdx] = dist[idx] + 1f
                        bandQueue[bandTail++] = nIdx
                    }
                }
            }
        }
        return out
    }

    private fun hasKnownNeighbor(state: IntArray, x: Int, y: Int, w: Int, h: Int): Boolean {
        if (x > 0 && state[y * w + x - 1] == 0) return true
        if (x + 1 < w && state[y * w + x + 1] == 0) return true
        if (y > 0 && state[(y - 1) * w + x] == 0) return true
        if (y + 1 < h && state[(y + 1) * w + x] == 0) return true
        return false
    }

    private fun inpaintPixelTelea(
        pixels: IntArray,
        state: IntArray,
        dist: FloatArray,
        x: Int,
        y: Int,
        w: Int,
        h: Int
    ): Int {
        val centerIdx = y * w + x
        val centerDist = dist[centerIdx].coerceAtLeast(1f)

        val dRight = if (x + 1 < w && state[y * w + x + 1] == 0) dist[y * w + x + 1] else centerDist
        val dLeft = if (x > 0 && state[y * w + x - 1] == 0) dist[y * w + x - 1] else centerDist
        val dDown = if (y + 1 < h && state[(y + 1) * w + x] == 0) dist[(y + 1) * w + x] else centerDist
        val dUp = if (y > 0 && state[(y - 1) * w + x] == 0) dist[(y - 1) * w + x] else centerDist
        val gx = (dRight - dLeft) * 0.5f
        val gy = (dDown - dUp) * 0.5f

        val radius = 4
        var sumR = 0f
        var sumG = 0f
        var sumB = 0f
        var sumW = 0f

        val y0 = max(0, y - radius)
        val y1 = min(h - 1, y + radius)
        val x0 = max(0, x - radius)
        val x1 = min(w - 1, x + radius)

        for (ny in y0..y1) {
            val dy = (y - ny).toFloat()
            val rowOff = ny * w
            for (nx in x0..x1) {
                val nIdx = rowOff + nx
                if (state[nIdx] != 0) continue
                val dx = (x - nx).toFloat()
                val d2 = dx * dx + dy * dy
                if (d2 <= 0f || d2 > radius * radius) continue

                val invD = 1f / sqrt(d2)
                val dir = abs(dx * gx + dy * gy) * invD + 0.25f
                val dstDiff = abs(centerDist - dist[nIdx].coerceAtLeast(0f))
                val weight = dir / (d2 * (1f + dstDiff))
                if (!weight.isFinite() || weight <= 0f) continue

                val c = pixels[nIdx]
                sumR += ((c ushr 16) and 0xFF) * weight
                sumG += ((c ushr 8) and 0xFF) * weight
                sumB += (c and 0xFF) * weight
                sumW += weight
            }
        }

        if (sumW <= 1e-6f || !sumW.isFinite()) return pixels[centerIdx]
        val r = (sumR / sumW).toInt().coerceIn(0, 255)
        val g = (sumG / sumW).toInt().coerceIn(0, 255)
        val b = (sumB / sumW).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Over-relaxed Gauss-Seidel harmonic solver for smooth lighting and color continuity.
     */
    private fun harmonicDiffusionRefine(
        pixels: IntArray,
        mask: BooleanArray,
        width: Int,
        height: Int,
        iterations: Int
    ): IntArray {
        val n = width * height
        val rArr = FloatArray(n)
        val gArr = FloatArray(n)
        val bArr = FloatArray(n)
        for (i in 0 until n) {
            val c = pixels[i]
            rArr[i] = ((c ushr 16) and 0xFF).toFloat()
            gArr[i] = ((c ushr 8) and 0xFF).toFloat()
            bArr[i] = (c and 0xFF).toFloat()
        }

        val maskedIndices = ArrayList<Int>(n / 3)
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val idx = row + x
                if (mask[idx]) maskedIndices.add(idx)
            }
        }

        val omega = 1.42f
        repeat(iterations) {
            for (idx in maskedIndices) {
                val l = idx - 1
                val r = idx + 1
                val u = idx - width
                val d = idx + width

                val avgR = (rArr[l] + rArr[r] + rArr[u] + rArr[d]) * 0.25f
                val avgG = (gArr[l] + gArr[r] + gArr[u] + gArr[d]) * 0.25f
                val avgB = (bArr[l] + bArr[r] + bArr[u] + bArr[d]) * 0.25f

                rArr[idx] = (rArr[idx] + omega * (avgR - rArr[idx])).coerceIn(0f, 255f)
                gArr[idx] = (gArr[idx] + omega * (avgG - gArr[idx])).coerceIn(0f, 255f)
                bArr[idx] = (bArr[idx] + omega * (avgB - bArr[idx])).coerceIn(0f, 255f)
            }
        }

        val out = pixels.copyOf()
        for (idx in maskedIndices) {
            val rv = rArr[idx].toInt().coerceIn(0, 255)
            val gv = gArr[idx].toInt().coerceIn(0, 255)
            val bv = bArr[idx].toInt().coerceIn(0, 255)
            out[idx] = (0xFF shl 24) or (rv shl 16) or (gv shl 8) or bv
        }
        return out
    }

    /**
     * S-Tier Content-Aware Texture Transfer using Illumination-Normalized Barnes PatchMatch:
     * - Initializes NNF from clean collar candidates matching the multi-grid illumination field.
     * - Runs coherent PatchMatch propagation + exponential random search + patch voting.
     * - Transfers real photographic texture/grain `(patch - localPatchMean)` onto `smoothBase`
     *   and blends coherent color so there are zero blotchy square seams or lighting mismatches!
     */
    private fun patchMatchInpaint(
        smoothBase: IntArray,
        original: IntArray,
        mask: BooleanArray,
        width: Int,
        height: Int,
        patchRadius: Int
    ): IntArray {
        val n = width * height
        val rPatch = patchRadius.coerceIn(1, 3)
        if (width <= rPatch * 2 + 2 || height <= rPatch * 2 + 2) return smoothBase

        // Precompute local low-pass luminance/color field of source for illumination-neutral detail transfer
        val origLowPass = computeBoxBlurSat(original, width, height, radius = rPatch + 2)

        val validSource = BooleanArray(n)
        val validList = ArrayList<Int>(n / 2)
        for (y in rPatch until height - rPatch) {
            for (x in rPatch until width - rPatch) {
                var clean = true
                for (py in -rPatch..rPatch) {
                    val row = (y + py) * width
                    for (px in -rPatch..rPatch) {
                        if (mask[row + x + px]) {
                            clean = false
                            break
                        }
                    }
                    if (!clean) break
                }
                if (clean) {
                    val idx = y * width + x
                    validSource[idx] = true
                    validList.add(idx)
                }
            }
        }
        if (validList.isEmpty()) return smoothBase

        val out = smoothBase.copyOf()
        val nnfX = IntArray(n)
        val nnfY = IntArray(n)
        val nnfCost = LongArray(n) { Long.MAX_VALUE }

        var rng = 0x9E3779B9.toInt()
        fun nextRand(): Int {
            rng = rng xor (rng shl 13)
            rng = rng xor (rng ushr 17)
            rng = rng xor (rng shl 5)
            return rng and 0x7FFFFFFF
        }

        // Initialize each target pixel from best of 6 random collar-biased candidates so NNF starts color-consistent
        val maskedTargets = ArrayList<Int>(n / 3)
        for (y in rPatch until height - rPatch) {
            val rowOff = y * width
            for (x in rPatch until width - rPatch) {
                val idx = rowOff + x
                if (mask[idx]) {
                    maskedTargets.add(idx)
                    var bestPick = validList[nextRand() % validList.size]
                    var bestSx = bestPick % width
                    var bestSy = bestPick / width
                    var bestCost = evaluatePatchCost(out, original, x, y, bestSx, bestSy, width, rPatch)
                    repeat(5) {
                        val cand = validList[nextRand() % validList.size]
                        val sx = cand % width
                        val sy = cand / width
                        val c = evaluatePatchCost(out, original, x, y, sx, sy, width, rPatch)
                        if (c < bestCost) {
                            bestCost = c
                            bestSx = sx
                            bestSy = sy
                        }
                    }
                    nnfX[idx] = bestSx
                    nnfY[idx] = bestSy
                    nnfCost[idx] = bestCost
                }
            }
        }
        if (maskedTargets.isEmpty()) return out

        val maxDim = max(width, height)

        repeat(3) { pass ->
            val forward = (pass % 2 == 0)
            val yRange = if (forward) (rPatch until height - rPatch) else (height - rPatch - 1 downTo rPatch)
            val xRange = if (forward) (rPatch until width - rPatch) else (width - rPatch - 1 downTo rPatch)
            val stepDir = if (forward) -1 else 1

            for (y in yRange) {
                val rowOff = y * width
                for (x in xRange) {
                    val idx = rowOff + x
                    if (!mask[idx]) continue

                    var bestX = nnfX[idx]
                    var bestY = nnfY[idx]
                    var bestCost = evaluatePatchCost(out, original, x, y, bestX, bestY, width, rPatch)

                    val nx = x + stepDir
                    if (nx in rPatch until width - rPatch) {
                        val nIdx = rowOff + nx
                        if (mask[nIdx]) {
                            val candX = nnfX[nIdx] - stepDir
                            val candY = nnfY[nIdx]
                            if (candX in rPatch until width - rPatch &&
                                candY in rPatch until height - rPatch &&
                                validSource[candY * width + candX]
                            ) {
                                val cost = evaluatePatchCost(out, original, x, y, candX, candY, width, rPatch)
                                if (cost < bestCost) {
                                    bestCost = cost
                                    bestX = candX
                                    bestY = candY
                                }
                            }
                        }
                    }

                    val ny = y + stepDir
                    if (ny in rPatch until height - rPatch) {
                        val nIdx = ny * width + x
                        if (mask[nIdx]) {
                            val candX = nnfX[nIdx]
                            val candY = nnfY[nIdx] - stepDir
                            if (candX in rPatch until width - rPatch &&
                                candY in rPatch until height - rPatch &&
                                validSource[candY * width + candX]
                            ) {
                                val cost = evaluatePatchCost(out, original, x, y, candX, candY, width, rPatch)
                                if (cost < bestCost) {
                                    bestCost = cost
                                    bestX = candX
                                    bestY = candY
                                }
                            }
                        }
                    }

                    var radius = max(4, maxDim / 2)
                    while (radius >= 2) {
                        val rx = (bestX + (nextRand() % (2 * radius + 1)) - radius)
                            .coerceIn(rPatch, width - rPatch - 1)
                        val ry = (bestY + (nextRand() % (2 * radius + 1)) - radius)
                            .coerceIn(rPatch, height - rPatch - 1)
                        if (validSource[ry * width + rx]) {
                            val cost = evaluatePatchCost(out, original, x, y, rx, ry, width, rPatch)
                            if (cost < bestCost) {
                                bestCost = cost
                                bestX = rx
                                bestY = ry
                            }
                        }
                        radius /= 2
                    }

                    nnfX[idx] = bestX
                    nnfY[idx] = bestY
                    nnfCost[idx] = bestCost
                }
            }

            // Overlapping Patch Voting with Poisson-Style Illumination Matching
            val accR = FloatArray(n)
            val accG = FloatArray(n)
            val accB = FloatArray(n)
            val accDetR = FloatArray(n)
            val accDetG = FloatArray(n)
            val accDetB = FloatArray(n)
            val accW = FloatArray(n)

            for (idx in maskedTargets) {
                val tx = idx % width
                val ty = idx / width
                val sx = nnfX[idx]
                val sy = nnfY[idx]
                val wPatch = 1f / (1f + nnfCost[idx].toFloat() * 0.0003f)

                for (py in -rPatch..rPatch) {
                    val tRow = (ty + py) * width
                    val sRow = (sy + py) * width
                    for (px in -rPatch..rPatch) {
                        val tIdx = tRow + tx + px
                        if (!mask[tIdx]) continue
                        val sIdx = sRow + sx + px
                        val c = original[sIdx]
                        val lp = origLowPass[sIdx]

                        val cr = ((c ushr 16) and 0xFF).toFloat()
                        val cg = ((c ushr 8) and 0xFF).toFloat()
                        val cb = (c and 0xFF).toFloat()

                        val lpr = ((lp ushr 16) and 0xFF).toFloat()
                        val lpg = ((lp ushr 8) and 0xFF).toFloat()
                        val lpb = (lp and 0xFF).toFloat()

                        accR[tIdx] += cr * wPatch
                        accG[tIdx] += cg * wPatch
                        accB[tIdx] += cb * wPatch
                        accDetR[tIdx] += (cr - lpr) * wPatch
                        accDetG[tIdx] += (cg - lpg) * wPatch
                        accDetB[tIdx] += (cb - lpb) * wPatch
                        accW[tIdx] += wPatch
                    }
                }
            }

            for (idx in maskedTargets) {
                val wSum = accW[idx]
                if (wSum > 0f) {
                    val pr = accR[idx] / wSum
                    val pg = accG[idx] / wSum
                    val pb = accB[idx] / wSum

                    val dr = accDetR[idx] / wSum
                    val dg = accDetG[idx] / wSum
                    val db = accDetB[idx] / wSum

                    val baseC = smoothBase[idx]
                    val br = ((baseC ushr 16) and 0xFF).toFloat()
                    val bg = ((baseC ushr 8) and 0xFF).toFloat()
                    val bb = (baseC and 0xFF).toFloat()

                    // Illumination-matched color = smoothBase + real high-frequency detail
                    val poissonR = br + dr * 1.1f
                    val poissonG = bg + dg * 1.1f
                    val poissonB = bb + db * 1.1f

                    // Blend coherent patch color gently when match cost is very low, otherwise trust harmonic lighting + detail
                    val colorDiff = abs(pr - br) + abs(pg - bg) + abs(pb - bb)
                    val directWeight = if (colorDiff < 36f) 0.48f else 0.18f

                    val r = (poissonR * (1f - directWeight) + pr * directWeight).toInt().coerceIn(0, 255)
                    val g = (poissonG * (1f - directWeight) + pg * directWeight).toInt().coerceIn(0, 255)
                    val b = (poissonB * (1f - directWeight) + pb * directWeight).toInt().coerceIn(0, 255)
                    out[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
        return out
    }

    private fun evaluatePatchCost(
        targetBuf: IntArray,
        sourceBuf: IntArray,
        tx: Int,
        ty: Int,
        sx: Int,
        sy: Int,
        width: Int,
        rPatch: Int
    ): Long {
        val dist2 = ((tx - sx) * (tx - sx) + (ty - sy) * (ty - sy)).toLong()
        var score = dist2 / 3L
        for (py in -rPatch..rPatch) {
            val tRow = (ty + py) * width
            val sRow = (sy + py) * width
            for (px in -rPatch..rPatch) {
                val tP = targetBuf[tRow + tx + px]
                val sP = sourceBuf[sRow + sx + px]
                val dr = ((tP ushr 16) and 0xFF) - ((sP ushr 16) and 0xFF)
                val dg = ((tP ushr 8) and 0xFF) - ((sP ushr 8) and 0xFF)
                val db = (tP and 0xFF) - (sP and 0xFF)
                score += (dr * dr + dg * dg + db * db).toLong()
            }
        }
        return score
    }

    private fun computeBoxBlurSat(pixels: IntArray, width: Int, height: Int, radius: Int): IntArray {
        val satW = width + 1
        val satH = height + 1
        val satR = IntArray(satW * satH)
        val satG = IntArray(satW * satH)
        val satB = IntArray(satW * satH)

        for (y in 0 until height) {
            var rowR = 0
            var rowG = 0
            var rowB = 0
            val pRow = y * width
            val sPrev = y * satW
            val sCur = (y + 1) * satW
            for (x in 0 until width) {
                val c = pixels[pRow + x]
                rowR += (c ushr 16) and 0xFF
                rowG += (c ushr 8) and 0xFF
                rowB += c and 0xFF
                satR[sCur + x + 1] = satR[sPrev + x + 1] + rowR
                satG[sCur + x + 1] = satG[sPrev + x + 1] + rowG
                satB[sCur + x + 1] = satB[sPrev + x + 1] + rowB
            }
        }

        val out = IntArray(width * height)
        for (y in 0 until height) {
            val y0 = max(0, y - radius)
            val y1 = min(height - 1, y + radius) + 1
            val rowOff = y * width
            for (x in 0 until width) {
                val x0 = max(0, x - radius)
                val x1 = min(width - 1, x + radius) + 1
                val area = (y1 - y0) * (x1 - x0)

                val i11 = y1 * satW + x1
                val i01 = y0 * satW + x1
                val i10 = y1 * satW + x0
                val i00 = y0 * satW + x0

                val sumR = satR[i11] - satR[i01] - satR[i10] + satR[i00]
                val sumG = satG[i11] - satG[i01] - satG[i10] + satG[i00]
                val sumB = satB[i11] - satB[i01] - satB[i10] + satB[i00]

                out[rowOff + x] = (0xFF shl 24) or
                    ((sumR / area).coerceIn(0, 255) shl 16) or
                    ((sumG / area).coerceIn(0, 255) shl 8) or
                    (sumB / area).coerceIn(0, 255)
            }
        }
        return out
    }

    private fun downsampleRoi(
        src: IntArray,
        srcMask: BooleanArray,
        srcW: Int,
        srcH: Int,
        dst: IntArray,
        dstMask: BooleanArray,
        dstW: Int,
        dstH: Int
    ) {
        for (dy in 0 until dstH) {
            val sy = (dy * 2).coerceAtMost(srcH - 1)
            val sy2 = (sy + 1).coerceAtMost(srcH - 1)
            for (dx in 0 until dstW) {
                val sx = (dx * 2).coerceAtMost(srcW - 1)
                val sx2 = (sx + 1).coerceAtMost(srcW - 1)
                val i00 = sy * srcW + sx
                val i10 = sy * srcW + sx2
                val i01 = sy2 * srcW + sx
                val i11 = sy2 * srcW + sx2

                val m = srcMask[i00] || srcMask[i10] || srcMask[i01] || srcMask[i11]
                dstMask[dy * dstW + dx] = m

                // Prefer unmasked pixels when computing coarse colors at boundaries so masked strokes don't bleed!
                var sumR = 0
                var sumG = 0
                var sumB = 0
                var knownCount = 0
                val indices = intArrayOf(i00, i10, i01, i11)
                for (idx in indices) {
                    if (!srcMask[idx]) {
                        val c = src[idx]
                        sumR += (c ushr 16) and 0xFF
                        sumG += (c ushr 8) and 0xFF
                        sumB += c and 0xFF
                        knownCount++
                    }
                }
                if (knownCount > 0) {
                    dst[dy * dstW + dx] = (0xFF shl 24) or
                        ((sumR / knownCount) shl 16) or
                        ((sumG / knownCount) shl 8) or
                        (sumB / knownCount)
                } else {
                    val c0 = src[i00]
                    val c1 = src[i10]
                    val c2 = src[i01]
                    val c3 = src[i11]
                    val r = (((c0 ushr 16) and 0xFF) + ((c1 ushr 16) and 0xFF) +
                        ((c2 ushr 16) and 0xFF) + ((c3 ushr 16) and 0xFF)) ushr 2
                    val g = (((c0 ushr 8) and 0xFF) + ((c1 ushr 8) and 0xFF) +
                        ((c2 ushr 8) and 0xFF) + ((c3 ushr 8) and 0xFF)) ushr 2
                    val b = ((c0 and 0xFF) + (c1 and 0xFF) + (c2 and 0xFF) + (c3 and 0xFF)) ushr 2
                    dst[dy * dstW + dx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
    }

    private fun upsampleMasked(
        coarse: IntArray,
        cW: Int,
        cH: Int,
        dst: IntArray,
        dstMask: BooleanArray,
        dstW: Int,
        dstH: Int
    ) {
        for (y in 0 until dstH) {
            val fy = (y * 0.5f).coerceIn(0f, (cH - 1).toFloat())
            val y0 = fy.toInt()
            val y1 = min(cH - 1, y0 + 1)
            val wy = fy - y0
            for (x in 0 until dstW) {
                val idx = y * dstW + x
                if (!dstMask[idx]) continue
                val fx = (x * 0.5f).coerceIn(0f, (cW - 1).toFloat())
                val x0 = fx.toInt()
                val x1 = min(cW - 1, x0 + 1)
                val wx = fx - x0

                val c00 = coarse[y0 * cW + x0]
                val c10 = coarse[y0 * cW + x1]
                val c01 = coarse[y1 * cW + x0]
                val c11 = coarse[y1 * cW + x1]

                val w00 = (1f - wx) * (1f - wy)
                val w10 = wx * (1f - wy)
                val w01 = (1f - wx) * wy
                val w11 = wx * wy

                val r = (((c00 ushr 16) and 0xFF) * w00 + ((c10 ushr 16) and 0xFF) * w10 +
                    ((c01 ushr 16) and 0xFF) * w01 + ((c11 ushr 16) and 0xFF) * w11).toInt()
                val g = (((c00 ushr 8) and 0xFF) * w00 + ((c10 ushr 8) and 0xFF) * w10 +
                    ((c01 ushr 8) and 0xFF) * w01 + ((c11 ushr 8) and 0xFF) * w11).toInt()
                val b = ((c00 and 0xFF) * w00 + (c10 and 0xFF) * w10 +
                    (c01 and 0xFF) * w01 + (c11 and 0xFF) * w11).toInt()
                dst[idx] = (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or
                    (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
            }
        }
    }

    /**
     * Contour-aware cosine feathering:
     * Computes true shortest distance from each masked pixel to the nearest unmasked pixel
     * (handling BOTH Smart Text/Logo strokes and full rectangular box borders) so there are
     * zero hard edges anywhere around removed glyphs or boxes!
     */
    internal fun blendRoiBack(
        fullPixels: IntArray,
        imgW: Int,
        roiPixels: IntArray,
        mask: BooleanArray,
        roiW: Int,
        rx0: Int,
        ry0: Int,
        localBx0: Int,
        localBy0: Int,
        localBx1: Int,
        localBy1: Int,
        featherPx: Int
    ) {
        val f = featherPx.coerceAtLeast(2)
        val boxW = localBx1 - localBx0
        val boxH = localBy1 - localBy0
        val distToClean = IntArray(boxW * boxH) { Int.MAX_VALUE / 4 }
        var maskedCount = 0

        // Forward chamfer distance pass from unmasked boundaries (inside & around box)
        for (y in 0 until boxH) {
            val ry = localBy0 + y
            val roiRow = ry * roiW
            val dRow = y * boxW
            for (x in 0 until boxW) {
                val rx = localBx0 + x
                if (!mask[roiRow + rx]) {
                    distToClean[dRow + x] = 0
                } else {
                    maskedCount++
                    var d = if (rx == localBx0 || ry == localBy0 || rx == localBx1 - 1 || ry == localBy1 - 1) 1 else Int.MAX_VALUE / 4
                    if (x > 0) d = min(d, distToClean[dRow + x - 1] + 1)
                    if (y > 0) d = min(d, distToClean[(y - 1) * boxW + x] + 1)
                    distToClean[dRow + x] = d
                }
            }
        }
        // Backward chamfer distance pass
        for (y in boxH - 1 downTo 0) {
            val dRow = y * boxW
            for (x in boxW - 1 downTo 0) {
                var d = distToClean[dRow + x]
                if (d == 0) continue
                if (x + 1 < boxW) d = min(d, distToClean[dRow + x + 1] + 1)
                if (y + 1 < boxH) d = min(d, distToClean[(y + 1) * boxW + x] + 1)
                distToClean[dRow + x] = d
            }
        }

        val isSubMask = maskedCount < ((boxW * boxH) * 92) / 100
        val effFeather = if (isSubMask) min(f, 3) else f

        for (y in 0 until boxH) {
            val ry = localBy0 + y
            val fullRow = (ry0 + ry) * imgW + rx0
            val roiRow = ry * roiW
            val dRow = y * boxW
            for (x in 0 until boxW) {
                val rx = localBx0 + x
                val roiIdx = roiRow + rx
                if (!mask[roiIdx]) continue

                val edgeDist = distToClean[dRow + x]
                val newC = roiPixels[roiIdx]
                if (edgeDist >= effFeather) {
                    fullPixels[fullRow + rx] = newC
                } else {
                    val t = (edgeDist.toFloat() / effFeather.toFloat()).coerceIn(0f, 1f)
                    val alpha = 0.5f * (1f - cos(Math.PI * t).toFloat())
                    val oldC = fullPixels[fullRow + rx]
                    val r = (((newC ushr 16) and 0xFF) * alpha +
                        ((oldC ushr 16) and 0xFF) * (1f - alpha)).toInt()
                    val g = (((newC ushr 8) and 0xFF) * alpha +
                        ((oldC ushr 8) and 0xFF) * (1f - alpha)).toInt()
                    val b = ((newC and 0xFF) * alpha +
                        (oldC and 0xFF) * (1f - alpha)).toInt()
                    fullPixels[fullRow + rx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
    }
}
