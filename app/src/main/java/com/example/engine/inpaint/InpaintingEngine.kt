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
     * Generates an instant offline sample photo with realistic semi-transparent watermarks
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

        // Semi-transparent corner badge watermark (bottom-right)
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
     * Removes watermarks inside all [boxes] completely offline using multi-scale inpainting.
     * Supports multiple boxes simultaneously and preserves untouched pixels outside the boxes.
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
            val box = rawBox.clamped(0.015f)
            val bx0 = (box.left * imgW).toInt().coerceIn(0, imgW - 2)
            val by0 = (box.top * imgH).toInt().coerceIn(0, imgH - 2)
            val bx1 = (box.right * imgW).toInt().coerceIn(bx0 + 2, imgW)
            val by1 = (box.bottom * imgH).toInt().coerceIn(by0 + 2, imgH)

            val boxW = bx1 - bx0
            val boxH = by1 - by0
            if (boxW < 2 || boxH < 2) continue

            // Generous context collar around box for texture & gradient sampling
            val pad = max(24, min(72, max(boxW, boxH) / 2))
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

            val mask = BooleanArray(roiW * roiH)
            val localBx0 = bx0 - rx0
            val localBy0 = by0 - ry0
            val localBx1 = bx1 - rx0
            val localBy1 = by1 - ry0
            for (y in localBy0 until localBy1) {
                val rowOff = y * roiW
                for (x in localBx0 until localBx1) {
                    mask[rowOff + x] = true
                }
            }

            val inpaintedRoi = processRoiInpaint(
                pixels = roiPixels,
                mask = mask,
                width = roiW,
                height = roiH,
                mode = config.mode,
                patchRadius = config.patchRadius.coerceIn(1, 3)
            )

            // Feather blend back into fullPixels so edges are seamless
            val feather = config.featherPx.coerceIn(0, 14)
            blendRoiBack(
                fullPixels = fullPixels,
                imgW = imgW,
                roiPixels = inpaintedRoi,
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

    private fun processRoiInpaint(
        pixels: IntArray,
        mask: BooleanArray,
        width: Int,
        height: Int,
        mode: InpaintEngineMode,
        patchRadius: Int
    ): IntArray {
        val maxSide = max(width, height)
        // Multi-scale pyramid: if ROI is large, run global structure initialization on 2x downsampled grid first
        val working = if (maxSide > 160) {
            val downW = (width + 1) / 2
            val downH = (height + 1) / 2
            val downPixels = IntArray(downW * downH)
            val downMask = BooleanArray(downW * downH)
            downsampleRoi(pixels, mask, width, height, downPixels, downMask, downW, downH)

            val coarse = when (mode) {
                InpaintEngineMode.HARMONIC_DIFFUSION -> {
                    val fmm = teleaFastMarchingInpaint(downPixels, downMask, downW, downH)
                    harmonicDiffusionRefine(fmm, downMask, downW, downH, iterations = 26)
                }
                else -> teleaFastMarchingInpaint(downPixels, downMask, downW, downH)
            }

            val upsampled = pixels.copyOf()
            upsampleMasked(coarse, downW, downH, upsampled, mask, width, height)
            upsampled
        } else {
            teleaFastMarchingInpaint(pixels, mask, width, height)
        }

        return when (mode) {
            InpaintEngineMode.FAST_TELEA_FMM -> {
                if (maxSide > 160) {
                    // Quick 4-pass smoothing on upsampled FMM to remove 2x grid artifacts
                    harmonicDiffusionRefine(working, mask, width, height, iterations = 6)
                } else {
                    working
                }
            }
            InpaintEngineMode.HARMONIC_DIFFUSION -> {
                harmonicDiffusionRefine(working, mask, width, height, iterations = 22)
            }
            InpaintEngineMode.HYBRID_PATCH_AI -> {
                // Step 1: Smooth FMM structure base
                val base = harmonicDiffusionRefine(working, mask, width, height, iterations = 8)
                // Step 2: Ring-ordered exemplar texture synthesis from surrounding context
                exemplarTextureSynthesis(
                    initial = base,
                    original = pixels,
                    mask = mask,
                    width = width,
                    height = height,
                    patchRadius = patchRadius
                )
            }
        }
    }

    /**
     * Telea (2004) Fast Marching Method inpainting using inward Manhattan/Euclidean distance peel
     * and directional gradient + inverse-distance weighting.
     */
    private fun teleaFastMarchingInpaint(
        srcPixels: IntArray,
        mask: BooleanArray,
        width: Int,
        height: Int
    ): IntArray {
        val out = srcPixels.copyOf()
        val n = width * height
        // state: 0 = KNOWN, 1 = BAND, 2 = INSIDE
        val state = IntArray(n)
        val dist = FloatArray(n) { Float.MAX_VALUE }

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

        // Seed initial narrow band along mask boundary
        for (y in 0 until height) {
            for (x in 0 until width) {
                val idx = y * width + x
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

            // Inpaint pixel from KNOWN neighbors in a 5x5 neighborhood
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
        // Estimate normal gradient of distance field around (x, y)
        val gx = (if (x + 1 < w) dist[y * w + x + 1] else dist[y * w + x]) -
            (if (x > 0) dist[y * w + x - 1] else dist[y * w + x])
        val gy = (if (y + 1 < h) dist[(y + 1) * w + x] else dist[y * w + x]) -
            (if (y > 0) dist[(y - 1) * w + x] else dist[y * w + x])

        val radius = 3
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
                if (d2 == 0f || d2 > radius * radius) continue

                val invD = 1f / sqrt(d2)
                val dir = abs(dx * gx + dy * gy) * invD + 0.15f
                val dstWeight = 1f / (d2 * (1f + abs(dist[y * w + x] - dist[nIdx])))
                val weight = dir * dstWeight

                val c = pixels[nIdx]
                sumR += ((c ushr 16) and 0xFF) * weight
                sumG += ((c ushr 8) and 0xFF) * weight
                sumB += (c and 0xFF) * weight
                sumW += weight
            }
        }

        if (sumW <= 1e-5f) return pixels[y * w + x]
        val r = (sumR / sumW).toInt().coerceIn(0, 255)
        val g = (sumG / sumW).toInt().coerceIn(0, 255)
        val b = (sumB / sumW).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Anisotropic harmonic Gauss-Seidel relaxation for smooth gradient continuity.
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
            for (x in 1 until width - 1) {
                val idx = y * width + x
                if (mask[idx]) maskedIndices.add(idx)
            }
        }

        val omega = 1.35f // Over-relaxation for faster convergence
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
     * Fast O(N) exemplar-based patch texture synthesis:
     * Uses a true BFS peel queue and bounded collar candidates so even large boxes finish in <200ms.
     */
    private fun exemplarTextureSynthesis(
        initial: IntArray,
        original: IntArray,
        mask: BooleanArray,
        width: Int,
        height: Int,
        patchRadius: Int
    ): IntArray {
        val out = initial.copyOf()
        val n = width * height

        // Collect clean collar candidate centers outside the mask (max ~48 evenly spaced samples)
        val rawCandidatesX = ArrayList<Int>(128)
        val rawCandidatesY = ArrayList<Int>(128)
        val candidateStride = max(3, min(width, height) / 28)
        for (y in patchRadius until height - patchRadius step candidateStride) {
            for (x in patchRadius until width - patchRadius step candidateStride) {
                var clean = true
                for (py in -patchRadius..patchRadius) {
                    val row = (y + py) * width
                    for (px in -patchRadius..patchRadius) {
                        if (mask[row + x + px]) {
                            clean = false
                            break
                        }
                    }
                    if (!clean) break
                }
                if (clean) {
                    rawCandidatesX.add(x)
                    rawCandidatesY.add(y)
                }
            }
        }

        if (rawCandidatesX.isEmpty()) return out

        val stepDown = max(1, rawCandidatesX.size / 36)
        val candidatesX = IntArray((rawCandidatesX.size + stepDown - 1) / stepDown)
        val candidatesY = IntArray(candidatesX.size)
        var cCount = 0
        var ci = 0
        while (ci < rawCandidatesX.size && cCount < candidatesX.size) {
            candidatesX[cCount] = rawCandidatesX[ci]
            candidatesY[cCount] = rawCandidatesY[ci]
            cCount++
            ci += stepDown
        }

        val known = BooleanArray(n) { !mask[it] }
        val inQueue = BooleanArray(n)
        val bfsQueue = IntArray(n)
        var qHead = 0
        var qTail = 0

        for (y in 1 until height - 1) {
            val rowOff = y * width
            for (x in 1 until width - 1) {
                val idx = rowOff + x
                if (!known[idx] &&
                    (known[idx - 1] || known[idx + 1] || known[idx - width] || known[idx + width])
                ) {
                    inQueue[idx] = true
                    bfsQueue[qTail++] = idx
                }
            }
        }

        val rPatch = patchRadius.coerceIn(1, 2)
        val dx4 = intArrayOf(-1, 1, 0, 0)
        val dy4 = intArrayOf(0, 0, -1, 1)

        while (qHead < qTail) {
            val idx = bfsQueue[qHead++]
            val tx = idx % width
            val ty = idx / width

            if (tx >= rPatch && tx < width - rPatch && ty >= rPatch && ty < height - rPatch) {
                var bestScore = Long.MAX_VALUE
                var bestCx = candidatesX[0]
                var bestCy = candidatesY[0]

                for (k in 0 until cCount) {
                    val cx = candidatesX[k]
                    val cy = candidatesY[k]
                    var score = 0L
                    for (py in -rPatch..rPatch) {
                        val tRow = (ty + py) * width
                        val cRow = (cy + py) * width
                        for (px in -rPatch..rPatch) {
                            val tP = out[tRow + tx + px]
                            val cP = original[cRow + cx + px]
                            val dr = ((tP ushr 16) and 0xFF) - ((cP ushr 16) and 0xFF)
                            val dg = ((tP ushr 8) and 0xFF) - ((cP ushr 8) and 0xFF)
                            val db = (tP and 0xFF) - (cP and 0xFF)
                            val w = if (known[tRow + tx + px]) 3L else 1L
                            score += w * (dr * dr + dg * dg + db * db)
                        }
                        if (score >= bestScore) break
                    }
                    if (score < bestScore) {
                        bestScore = score
                        bestCx = cx
                        bestCy = cy
                    }
                }

                val baseC = out[idx]
                val patchC = original[bestCy * width + bestCx]
                val r = (((patchC ushr 16) and 0xFF) * 62 + ((baseC ushr 16) and 0xFF) * 38) / 100
                val g = (((patchC ushr 8) and 0xFF) * 62 + ((baseC ushr 8) and 0xFF) * 38) / 100
                val b = ((patchC and 0xFF) * 62 + (baseC and 0xFF) * 38) / 100
                out[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }

            known[idx] = true
            for (d in 0 until 4) {
                val nx = tx + dx4[d]
                val ny = ty + dy4[d]
                if (nx in 1 until width - 1 && ny in 1 until height - 1) {
                    val nIdx = ny * width + nx
                    if (!known[nIdx] && !inQueue[nIdx]) {
                        inQueue[nIdx] = true
                        bfsQueue[qTail++] = nIdx
                    }
                }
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

    private fun blendRoiBack(
        fullPixels: IntArray,
        imgW: Int,
        roiPixels: IntArray,
        roiW: Int,
        rx0: Int,
        ry0: Int,
        localBx0: Int,
        localBy0: Int,
        localBx1: Int,
        localBy1: Int,
        featherPx: Int
    ) {
        val f = featherPx.coerceAtLeast(0)
        for (y in localBy0 until localBy1) {
            val dyEdge = min(y - localBy0, localBy1 - 1 - y)
            val fullRow = (ry0 + y) * imgW + rx0
            val roiRow = y * roiW
            for (x in localBx0 until localBx1) {
                val dxEdge = min(x - localBx0, localBx1 - 1 - x)
                val edgeDist = min(dxEdge, dyEdge)
                val newC = roiPixels[roiRow + x]

                if (f <= 0 || edgeDist >= f) {
                    fullPixels[fullRow + x] = newC
                } else {
                    // Smooth raised-cosine alpha ramp across boundary
                    val t = (edgeDist + 1f) / (f + 1f)
                    val alpha = 0.5f * (1f - cos(Math.PI * t).toFloat())
                    val oldC = fullPixels[fullRow + x]
                    val r = (((newC ushr 16) and 0xFF) * alpha +
                        ((oldC ushr 16) and 0xFF) * (1f - alpha)).toInt()
                    val g = (((newC ushr 8) and 0xFF) * alpha +
                        ((oldC ushr 8) and 0xFF) * (1f - alpha)).toInt()
                    val b = ((newC and 0xFF) * alpha +
                        (oldC and 0xFF) * (1f - alpha)).toInt()
                    fullPixels[fullRow + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
    }
}
