package com.example.engine.ai

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.example.engine.inpaint.InpaintConfig
import com.example.engine.inpaint.InpaintingEngine
import com.example.engine.inpaint.NormalizedBox
import com.example.engine.inpaint.WatermarkMaskMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

private const val TAG = "OnnxMiganInpainter"

sealed interface NeuralModelState {
    data class NotDownloaded(val approxMb: Int = 28) : NeuralModelState
    data class Downloading(
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : NeuralModelState
    data class Ready(val sizeBytes: Long, val fileName: String) : NeuralModelState
    data class Error(val message: String) : NeuralModelState
}

/**
 * Offline Open-Source Neural Inpainting powered by MI-GAN (Picsart AI Research / andraniksargsyan/migan)
 * running locally on-device via ONNX Runtime Mobile (`onnxruntime-android`).
 * Once downloaded (~28 MB) or imported, 100% of inference happens offline with zero uploads.
 */
class OnnxMiganInpainter(
    private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    companion object {
        const val MIGAN_MODEL_URL =
            "https://huggingface.co/andraniksargsyan/migan/resolve/main/migan_pipeline_v2.onnx"
        private const val MODEL_FILENAME = "migan_pipeline_v2.onnx"
        private const val MIN_VALID_ONNX_BYTES = 2_000_000L

        /**
         * Packs ARGB [pixels] into planar CHW RGB uint8 [ByteBuffer] and binary [mask] into [1, 1, H, W]
         * uint8 [ByteBuffer] following MI-GAN pipeline v2 convention:
         * `255` = known pixel to keep, `0` = watermark pixel to reconstruct.
         */
        internal fun packMiganPipelineInputs(
            pixels: IntArray,
            mask: BooleanArray,
            width: Int,
            height: Int
        ): Pair<ByteBuffer, ByteBuffer> {
            val planeSize = width * height
            val imgBuf = ByteBuffer.allocateDirect(3 * planeSize).order(ByteOrder.nativeOrder())
            val maskBuf = ByteBuffer.allocateDirect(planeSize).order(ByteOrder.nativeOrder())

            for (i in 0 until planeSize) {
                val c = pixels[i]
                imgBuf.put(i, ((c ushr 16) and 0xFF).toByte())
                imgBuf.put(planeSize + i, ((c ushr 8) and 0xFF).toByte())
                imgBuf.put(planeSize * 2 + i, (c and 0xFF).toByte())
                maskBuf.put(i, if (mask[i]) 0.toByte() else 0xFF.toByte())
            }
            imgBuf.position(0)
            maskBuf.position(0)
            return imgBuf to maskBuf
        }

        internal fun unpackMiganPipelineUint8Output(
            outBuf: ByteBuffer,
            width: Int,
            height: Int
        ): IntArray {
            val planeSize = width * height
            val result = IntArray(planeSize)
            val dup = outBuf.duplicate()
            dup.rewind()
            for (i in 0 until planeSize) {
                val r = dup.get(i).toInt() and 0xFF
                val g = dup.get(planeSize + i).toInt() and 0xFF
                val b = dup.get(planeSize * 2 + i).toInt() and 0xFF
                result[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            return result
        }

        internal fun unpackMiganFloatOutput(
            outBuf: FloatBuffer,
            width: Int,
            height: Int
        ): IntArray {
            val planeSize = width * height
            val result = IntArray(planeSize)
            val dup = outBuf.duplicate()
            dup.rewind()
            for (i in 0 until planeSize) {
                val r = ((dup.get(i) + 1f) * 127.5f).toInt().coerceIn(0, 255)
                val g = ((dup.get(planeSize + i) + 1f) * 127.5f).toInt().coerceIn(0, 255)
                val b = ((dup.get(planeSize * 2 + i) + 1f) * 127.5f).toInt().coerceIn(0, 255)
                result[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            return result
        }
    }

    private val modelDir: File by lazy { File(context.filesDir, "models").apply { mkdirs() } }
    private val modelFile: File by lazy { File(modelDir, MODEL_FILENAME) }

    private val mutex = Mutex()
    private var cachedSession: OrtSession? = null

    private val _modelState = MutableStateFlow<NeuralModelState>(detectInitialState())
    val modelState: StateFlow<NeuralModelState> = _modelState.asStateFlow()

    private fun detectInitialState(): NeuralModelState {
        return if (modelFile.exists() && modelFile.length() >= MIN_VALID_ONNX_BYTES) {
            NeuralModelState.Ready(sizeBytes = modelFile.length(), fileName = MODEL_FILENAME)
        } else {
            NeuralModelState.NotDownloaded(approxMb = 28)
        }
    }

    fun isModelReady(): Boolean = modelFile.exists() && modelFile.length() >= MIN_VALID_ONNX_BYTES

    suspend fun downloadModel() = withContext(Dispatchers.IO) {
        mutex.withLock {
            closeSessionInternal()
            val partFile = File(modelDir, "$MODEL_FILENAME.part")
            if (partFile.exists()) partFile.delete()

            _modelState.value = NeuralModelState.Downloading(0f, 0L, 28_000_000L)
            try {
                val request = Request.Builder()
                    .url(MIGAN_MODEL_URL)
                    .header("User-Agent", "ClearCut-Android/1.0")
                    .build()

                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("HTTP ${response.code} downloading MI-GAN model.")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty model download body.")
                    val total = body.contentLength().takeIf { it > 0L } ?: 28_500_000L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buffer = ByteArray(256 * 1024)
                            var downloaded = 0L
                            var lastEmitMs = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 120L || downloaded == total) {
                                    lastEmitMs = now
                                    val pct = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 0.99f)
                                    _modelState.value = NeuralModelState.Downloading(pct, downloaded, total)
                                }
                            }
                            output.flush()
                        }
                    }
                }

                if (!partFile.exists() || partFile.length() < MIN_VALID_ONNX_BYTES) {
                    throw IllegalStateException("Downloaded MI-GAN file looks incomplete (${partFile.length()} bytes).")
                }

                if (modelFile.exists()) modelFile.delete()
                if (!partFile.renameTo(modelFile)) {
                    partFile.copyTo(modelFile, overwrite = true)
                    partFile.delete()
                }

                // Warm up & validate ONNX graph immediately
                loadSessionInternal()
                _modelState.value = NeuralModelState.Ready(
                    sizeBytes = modelFile.length(),
                    fileName = MODEL_FILENAME
                )
            } catch (e: CancellationException) {
                partFile.delete()
                _modelState.value = detectInitialState()
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to download MI-GAN ONNX model", e)
                partFile.delete()
                _modelState.value = NeuralModelState.Error(
                    e.localizedMessage ?: "Failed to download MI-GAN model."
                )
            }
        }
    }

    suspend fun importModelFromUri(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            closeSessionInternal()
            val partFile = File(modelDir, "$MODEL_FILENAME.import")
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(partFile).use { output ->
                        input.copyTo(output, bufferSize = 256 * 1024)
                    }
                } ?: throw IllegalStateException("Cannot read selected .onnx file.")

                if (partFile.length() < MIN_VALID_ONNX_BYTES) {
                    throw IllegalStateException("Selected file is too small to be a valid MI-GAN ONNX model.")
                }

                if (modelFile.exists()) modelFile.delete()
                if (!partFile.renameTo(modelFile)) {
                    partFile.copyTo(modelFile, overwrite = true)
                    partFile.delete()
                }
                loadSessionInternal()
                _modelState.value = NeuralModelState.Ready(modelFile.length(), MODEL_FILENAME)
                true
            } catch (e: Exception) {
                Log.e(TAG, "Failed to import ONNX model", e)
                partFile.delete()
                _modelState.value = NeuralModelState.Error(
                    e.localizedMessage ?: "Invalid ONNX model file."
                )
                false
            }
        }
    }

    suspend fun inpaintBitmap(
        source: Bitmap,
        boxes: List<NormalizedBox>,
        config: InpaintConfig
    ): Bitmap = withContext(Dispatchers.Default) {
        if (boxes.isEmpty()) return@withContext source.copy(Bitmap.Config.ARGB_8888, true)

        val session = mutex.withLock {
            loadSessionInternal()
        }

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

            // Provide rich surrounding context for MI-GAN
            val pad = max(96, max(boxW, boxH))
            val rx0 = (bx0 - pad).coerceAtLeast(0)
            val ry0 = (by0 - pad).coerceAtLeast(0)
            val rx1 = (bx1 + pad).coerceAtMost(imgW)
            val ry1 = (by1 + pad).coerceAtMost(imgH)

            val roiW = rx1 - rx0
            val roiH = ry1 - ry0
            val roiPixels = IntArray(roiW * roiH)
            for (y in 0 until roiH) {
                System.arraycopy(fullPixels, (ry0 + y) * imgW + rx0, roiPixels, y * roiW, roiW)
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
                InpaintingEngine.detectWatermarkStrokesMask(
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

            val neuralRoi = runSessionOnRoi(
                session = session,
                roiPixels = roiPixels,
                mask = effectiveMask,
                roiW = roiW,
                roiH = roiH
            )

            InpaintingEngine.blendRoiBack(
                fullPixels = fullPixels,
                imgW = imgW,
                roiPixels = neuralRoi,
                mask = effectiveMask,
                roiW = roiW,
                rx0 = rx0,
                ry0 = ry0,
                localBx0 = localBx0,
                localBy0 = localBy0,
                localBx1 = localBx1,
                localBy1 = localBy1,
                featherPx = config.featherPx.coerceIn(0, 14)
            )
        }

        outBitmap.setPixels(fullPixels, 0, imgW, 0, 0, imgW, imgH)
        outBitmap
    }

    private fun runSessionOnRoi(
        session: OrtSession,
        roiPixels: IntArray,
        mask: BooleanArray,
        roiW: Int,
        roiH: Int
    ): IntArray {
        val env = OrtEnvironment.getEnvironment()
        val inputInfo = session.inputInfo

        val imgInputName = inputInfo.keys.firstOrNull { it.contains("image", ignoreCase = true) }
            ?: inputInfo.keys.first()
        val maskInputName = inputInfo.keys.firstOrNull { it.contains("mask", ignoreCase = true) }
            ?: inputInfo.keys.drop(1).firstOrNull()
            ?: throw IllegalStateException("Incompatible ONNX graph: missing mask input tensor.")

        val imgTensorInfo = inputInfo[imgInputName]?.info as? TensorInfo
        val isUint8Pipeline = imgTensorInfo?.type == OnnxJavaType.UINT8

        // Cap working tensor size to <= 768px for fast mobile inference while preserving aspect ratio
        val maxSide = max(roiW, roiH)
        val scale = if (maxSide > 768) 768f / maxSide.toFloat() else 1f
        val procW: Int
        val procH: Int
        if (isUint8Pipeline) {
            procW = max(64, ((roiW * scale).toInt() / 8) * 8)
            procH = max(64, ((roiH * scale).toInt() / 8) * 8)
        } else {
            val shape = imgTensorInfo?.shape
            procH = shape?.getOrNull(2)?.toInt()?.takeIf { it > 0 } ?: 512
            procW = shape?.getOrNull(3)?.toInt()?.takeIf { it > 0 } ?: 512
        }

        val scaledPixels = if (procW != roiW || procH != roiH) {
            resampleIntPixels(roiPixels, roiW, roiH, procW, procH)
        } else {
            roiPixels
        }
        val scaledMask = if (procW != roiW || procH != roiH) {
            resampleMask(mask, roiW, roiH, procW, procH)
        } else {
            mask
        }

        val imgTensor: OnnxTensor
        val maskTensor: OnnxTensor
        if (isUint8Pipeline) {
            val (imgBuf, maskBuf) = packMiganPipelineInputs(scaledPixels, scaledMask, procW, procH)
            imgTensor = OnnxTensor.createTensor(
                env,
                imgBuf,
                longArrayOf(1, 3, procH.toLong(), procW.toLong()),
                OnnxJavaType.UINT8
            )
            maskTensor = OnnxTensor.createTensor(
                env,
                maskBuf,
                longArrayOf(1, 1, procH.toLong(), procW.toLong()),
                OnnxJavaType.UINT8
            )
        } else {
            val planeSize = procW * procH
            val imgBuf = ByteBuffer.allocateDirect(3 * planeSize * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer()
            val maskBuf = ByteBuffer.allocateDirect(planeSize * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer()
            for (i in 0 until planeSize) {
                val c = scaledPixels[i]
                imgBuf.put(i, ((c ushr 16) and 0xFF) / 127.5f - 1f)
                imgBuf.put(planeSize + i, ((c ushr 8) and 0xFF) / 127.5f - 1f)
                imgBuf.put(planeSize * 2 + i, (c and 0xFF) / 127.5f - 1f)
                maskBuf.put(i, if (scaledMask[i]) 0f else 1f)
            }
            imgBuf.position(0)
            maskBuf.position(0)
            imgTensor = OnnxTensor.createTensor(
                env,
                imgBuf,
                longArrayOf(1, 3, procH.toLong(), procW.toLong())
            )
            maskTensor = OnnxTensor.createTensor(
                env,
                maskBuf,
                longArrayOf(1, 1, procH.toLong(), procW.toLong())
            )
        }

        val outputPixels: IntArray = imgTensor.use { tImg ->
            maskTensor.use { tMask ->
                session.run(mapOf(imgInputName to tImg, maskInputName to tMask)).use { results ->
                    val outTensor = results[0] as? OnnxTensor
                        ?: throw IllegalStateException("MI-GAN ONNX returned non-tensor output.")
                    val outType = (outTensor.info as? TensorInfo)?.type
                    if (outType == OnnxJavaType.UINT8) {
                        unpackMiganPipelineUint8Output(outTensor.byteBuffer, procW, procH)
                    } else {
                        unpackMiganFloatOutput(outTensor.floatBuffer, procW, procH)
                    }
                }
            }
        }

        return if (procW != roiW || procH != roiH) {
            resampleIntPixels(outputPixels, procW, procH, roiW, roiH)
        } else {
            outputPixels
        }
    }

    private fun loadSessionInternal(): OrtSession {
        cachedSession?.let { return it }
        if (!isModelReady()) {
            throw IllegalStateException("Offline Neural AI model (~28 MB) is not downloaded yet.")
        }
        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(max(2, Runtime.getRuntime().availableProcessors().coerceAtMost(4)))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val session = env.createSession(modelFile.absolutePath, opts)
        cachedSession = session
        return session
    }

    private fun closeSessionInternal() {
        runCatching { cachedSession?.close() }
        cachedSession = null
    }

    private fun resampleIntPixels(
        src: IntArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): IntArray {
        val out = IntArray(dstW * dstH)
        val xScale = (srcW - 1).toFloat() / max(1, dstW - 1).toFloat()
        val yScale = (srcH - 1).toFloat() / max(1, dstH - 1).toFloat()

        for (dy in 0 until dstH) {
            val fy = (dy * yScale).coerceIn(0f, (srcH - 1).toFloat())
            val y0 = fy.toInt()
            val y1 = min(srcH - 1, y0 + 1)
            val wy = fy - y0
            val dstRow = dy * dstW
            for (dx in 0 until dstW) {
                val fx = (dx * xScale).coerceIn(0f, (srcW - 1).toFloat())
                val x0 = fx.toInt()
                val x1 = min(srcW - 1, x0 + 1)
                val wx = fx - x0

                val c00 = src[y0 * srcW + x0]
                val c10 = src[y0 * srcW + x1]
                val c01 = src[y1 * srcW + x0]
                val c11 = src[y1 * srcW + x1]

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

                out[dstRow + dx] = (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or
                    (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
            }
        }
        return out
    }

    private fun resampleMask(
        src: BooleanArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): BooleanArray {
        val out = BooleanArray(dstW * dstH)
        for (dy in 0 until dstH) {
            val sy = ((dy * srcH) / dstH).coerceIn(0, srcH - 1)
            val dstRow = dy * dstW
            val srcRow = sy * srcW
            for (dx in 0 until dstW) {
                val sx = ((dx * srcW) / dstW).coerceIn(0, srcW - 1)
                out[dstRow + dx] = src[srcRow + sx]
            }
        }
        return out
    }
}
