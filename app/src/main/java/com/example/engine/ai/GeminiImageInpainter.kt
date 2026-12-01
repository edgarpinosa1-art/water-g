package com.example.engine.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import com.example.engine.inpaint.InpaintConfig
import com.example.engine.inpaint.NormalizedBox
import com.example.engine.inpaint.WatermarkMaskMode
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

private const val TAG = "GeminiImageInpainter"

internal data class SquareContextBatch(
    val contextBitmap: Bitmap,
    val maskBitmap: Bitmap,
    val cropLeft: Int,
    val cropTop: Int,
    val cropSide: Int,
    val localBoxes: List<PixelRect>
)

internal data class PixelRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

class GeminiImageInpainter {

    // Lazy initialization per firebase-ai-logic-android guidelines
    private val model by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    suspend fun inpaintBitmap(
        source: Bitmap,
        boxes: List<NormalizedBox>,
        config: InpaintConfig
    ): Bitmap = withContext(Dispatchers.Default) {
        if (boxes.isEmpty()) return@withContext source.copy(Bitmap.Config.ARGB_8888, true)

        val batch = buildSquareContextAndMask(source, boxes)
        val promptSide = batch.cropSide.coerceAtMost(1024)
        val promptContext = if (batch.contextBitmap.width != promptSide) {
            Bitmap.createScaledBitmap(batch.contextBitmap, promptSide, promptSide, true)
        } else {
            batch.contextBitmap
        }
        val promptMask = if (batch.maskBitmap.width != promptSide) {
            Bitmap.createScaledBitmap(batch.maskBitmap, promptSide, promptSide, false)
        } else {
            batch.maskBitmap
        }

        val maskInstruction = if (config.maskMode == WatermarkMaskMode.SMART_TEXT_LOGO) {
            "Remove ONLY the watermark text, logos, timestamps, or overlays located inside the white regions of the second mask image. Reconstruct the natural underlying background, skin, clothing, textures, and lighting seamlessly."
        } else {
            "Erase everything inside the white regions of the second mask image and photorealistically reconstruct the hidden background, textures, lighting, and scene geometry."
        }

        val fullPrompt = "$maskInstruction Keep all areas corresponding to black pixels in the mask image completely unchanged in framing, colors, and detail. Return only the single cleaned photograph without borders or text."

        try {
            val editedRaw = withTimeout(60_000L) {
                val response = model.generateContent(
                    content {
                        image(promptContext)
                        image(promptMask)
                        text(fullPrompt)
                    }
                )
                val imagePart = response.candidates.firstOrNull()
                    ?.content?.parts?.filterIsInstance<ImagePart>()
                    ?.firstOrNull()
                imagePart?.image
            } ?: throw IllegalStateException("Gemini AI returned no edited image.")

            compositeEditedSquarePatch(
                originalSource = source,
                editedSquare = editedRaw,
                batch = batch,
                featherPx = config.featherPx
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini AI inpainting timed out", e)
            throw IllegalStateException("Gemini AI timed out after 60 seconds. Please try again.")
        } catch (e: QuotaExceededException) {
            Log.e(TAG, "Gemini AI quota or billing error", e)
            throw IllegalStateException(
                "Gemini AI quota exceeded or Firebase Blaze billing plan required for gemini-nano-banana-2.1."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini AI watermark removal failed", e)
            throw IllegalStateException(e.localizedMessage ?: "Gemini AI reconstruction failed.")
        } finally {
            if (promptContext != batch.contextBitmap) promptContext.recycle()
            if (promptMask != batch.maskBitmap) promptMask.recycle()
            batch.contextBitmap.recycle()
            batch.maskBitmap.recycle()
        }
    }

    companion object {
        /**
         * Extracts an exact 1:1 square context window centered around the union of watermark boxes
         * (with clamped border padding if near edges or larger than the short side) plus a matching
         * black/white mask image so Gemini's default 1:1 output geometry maps 1:1 without distortion.
         */
        internal fun buildSquareContextAndMask(
            source: Bitmap,
            boxes: List<NormalizedBox>
        ): SquareContextBatch {
            val imgW = source.width
            val imgH = source.height

            val rects = boxes.map { raw ->
                val b = raw.clamped(0.012f)
                val x0 = (b.left * imgW).toInt().coerceIn(0, imgW - 2)
                val y0 = (b.top * imgH).toInt().coerceIn(0, imgH - 2)
                val x1 = (b.right * imgW).toInt().coerceIn(x0 + 2, imgW)
                val y1 = (b.bottom * imgH).toInt().coerceIn(y0 + 2, imgH)
                PixelRect(x0, y0, x1, y1)
            }

            val ux0 = rects.minOf { it.left }
            val uy0 = rects.minOf { it.top }
            val ux1 = rects.maxOf { it.right }
            val uy1 = rects.maxOf { it.bottom }

            val unionW = ux1 - ux0
            val unionH = uy1 - uy0
            val centerX = (ux0 + ux1) / 2
            val centerY = (uy0 + uy1) / 2

            val desiredSide = max(max(unionW, unionH) * 2.2f, 448f).toInt()
            val cropSide = desiredSide.coerceIn(max(unionW, unionH) + 32, max(imgW, imgH).coerceAtLeast(448))

            val cropLeft = (centerX - cropSide / 2).let { rawL ->
                if (cropSide <= imgW) rawL.coerceIn(0, imgW - cropSide) else rawL
            }
            val cropTop = (centerY - cropSide / 2).let { rawT ->
                if (cropSide <= imgH) rawT.coerceIn(0, imgH - cropSide) else rawT
            }

            val srcPixels = IntArray(imgW * imgH)
            source.getPixels(srcPixels, 0, imgW, 0, 0, imgW, imgH)

            val ctxPixels = IntArray(cropSide * cropSide)
            for (cy in 0 until cropSide) {
                val sy = (cropTop + cy).coerceIn(0, imgH - 1)
                val sRow = sy * imgW
                val cRow = cy * cropSide
                for (cx in 0 until cropSide) {
                    val sx = (cropLeft + cx).coerceIn(0, imgW - 1)
                    ctxPixels[cRow + cx] = srcPixels[sRow + sx]
                }
            }

            val contextBitmap = Bitmap.createBitmap(cropSide, cropSide, Bitmap.Config.ARGB_8888).apply {
                setPixels(ctxPixels, 0, cropSide, 0, 0, cropSide, cropSide)
            }

            val maskBitmap = Bitmap.createBitmap(cropSide, cropSide, Bitmap.Config.ARGB_8888)
            val maskCanvas = Canvas(maskBitmap)
            maskCanvas.drawColor(Color.BLACK)
            val whitePaint = Paint().apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            rects.forEach { r ->
                maskCanvas.drawRect(
                    (r.left - cropLeft).toFloat(),
                    (r.top - cropTop).toFloat(),
                    (r.right - cropLeft).toFloat(),
                    (r.bottom - cropTop).toFloat(),
                    whitePaint
                )
            }

            return SquareContextBatch(
                contextBitmap = contextBitmap,
                maskBitmap = maskBitmap,
                cropLeft = cropLeft,
                cropTop = cropTop,
                cropSide = cropSide,
                localBoxes = rects
            )
        }

        internal fun compositeEditedSquarePatch(
            originalSource: Bitmap,
            editedSquare: Bitmap,
            batch: SquareContextBatch,
            featherPx: Int
        ): Bitmap {
            val imgW = originalSource.width
            val imgH = originalSource.height
            val cropSide = batch.cropSide

            val scaledEdit = if (editedSquare.width != cropSide || editedSquare.height != cropSide) {
                Bitmap.createScaledBitmap(editedSquare, cropSide, cropSide, true)
            } else {
                editedSquare
            }

            val editPixels = IntArray(cropSide * cropSide)
            scaledEdit.getPixels(editPixels, 0, cropSide, 0, 0, cropSide, cropSide)
            if (scaledEdit != editedSquare) scaledEdit.recycle()

            val outBitmap = originalSource.copy(Bitmap.Config.ARGB_8888, true)
            val fullPixels = IntArray(imgW * imgH)
            outBitmap.getPixels(fullPixels, 0, imgW, 0, 0, imgW, imgH)

            val f = featherPx.coerceIn(0, 14)

            for (rect in batch.localBoxes) {
                for (y in rect.top until rect.bottom) {
                    val cy = y - batch.cropTop
                    if (cy !in 0 until cropSide) continue
                    val dyEdge = min(y - rect.top, rect.bottom - 1 - y)
                    val fullRow = y * imgW
                    val editRow = cy * cropSide

                    for (x in rect.left until rect.right) {
                        val cx = x - batch.cropLeft
                        if (cx !in 0 until cropSide) continue
                        val newC = editPixels[editRow + cx]

                        if (f <= 0) {
                            fullPixels[fullRow + x] = newC
                        } else {
                            val dxEdge = min(x - rect.left, rect.right - 1 - x)
                            val edgeDist = min(dxEdge, dyEdge)
                            if (edgeDist >= f) {
                                fullPixels[fullRow + x] = newC
                            } else {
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

            outBitmap.setPixels(fullPixels, 0, imgW, 0, 0, imgW, imgH)
            return outBitmap
        }
    }
}
