package com.example.engine.inpaint

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.view.Surface
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * GPU-accelerated offline Video Watermark Remover using MediaExtractor + MediaCodec +
 * OpenGL ES 2.0 Surface-to-Surface Inpainting Shader + MediaMuxer (preserves compatible audio).
 */
object VideoWatermarkProcessor {

    data class VideoProcessResult(
        val outputFile: File,
        val width: Int,
        val height: Int,
        val durationMs: Long
    )

    private val MP4_COMPATIBLE_AUDIO_MIMES = setOf(
        MediaFormat.MIMETYPE_AUDIO_AAC,
        "audio/mp4a-latm",
        "audio/mp4"
    )

    suspend fun processVideo(
        context: Context,
        inputUri: Uri,
        outputFile: File,
        boxes: List<NormalizedBox>,
        featherPx: Int,
        smartMask: Boolean = true,
        onProgress: (Float, String) -> Unit
    ): VideoProcessResult {
        // Bind EGL + SurfaceTexture to a single dedicated thread for strict thread safety
        val glExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "ClearCutVideoGlThread")
        }
        val glDispatcher = glExecutor.asCoroutineDispatcher()

        return try {
            withContext(glDispatcher) {
                runPipeline(context, inputUri, outputFile, boxes, featherPx, smartMask, onProgress)
            }
        } finally {
            glExecutor.shutdown()
        }
    }

    private suspend fun runPipeline(
        context: Context,
        inputUri: Uri,
        outputFile: File,
        boxes: List<NormalizedBox>,
        featherPx: Int,
        smartMask: Boolean,
        onProgress: (Float, String) -> Unit
    ): VideoProcessResult {
        val retriever = MediaMetadataRetriever()
        val durationMs: Long
        val rotation: Int
        try {
            retriever.setDataSource(context, inputUri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
        } finally {
            runCatching { retriever.release() }
        }

        val extractor = MediaExtractor()
        extractor.setDataSource(context, inputUri, null)

        var videoTrackIndex = -1
        var audioTrackIndex = -1
        var videoFormat: MediaFormat? = null
        var audioFormat: MediaFormat? = null

        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("video/") && videoTrackIndex == -1) {
                videoTrackIndex = i
                videoFormat = format
            } else if (mime.startsWith("audio/") && audioTrackIndex == -1) {
                if (mime in MP4_COMPATIBLE_AUDIO_MIMES) {
                    audioTrackIndex = i
                    audioFormat = format
                }
            }
        }

        require(videoTrackIndex >= 0 && videoFormat != null) {
            "No supported video track found in this file."
        }

        val rawWidth = videoFormat.getInteger(MediaFormat.KEY_WIDTH)
        val rawHeight = videoFormat.getInteger(MediaFormat.KEY_HEIGHT)

        // Cap at 1920p on long edge so hardware H.264 encoders never fail on 4K streams
        val maxDim = max(rawWidth, rawHeight)
        val scale = if (maxDim > 1920) 1920f / maxDim.toFloat() else 1f
        val encWidth = (((rawWidth * scale).roundToInt() / 2) * 2).coerceAtLeast(16)
        val encHeight = (((rawHeight * scale).roundToInt() / 2) * 2).coerceAtLeast(16)

        val frameRate = if (videoFormat.containsKey(MediaFormat.KEY_FRAME_RATE)) {
            videoFormat.getInteger(MediaFormat.KEY_FRAME_RATE).coerceIn(15, 60)
        } else {
            30
        }
        val bitrate = max(2_000_000, min(12_000_000, (encWidth * encHeight * frameRate * 0.14f).toInt()))

        val glBoxes = boxes.take(4).map { uiBox ->
            val rawTopLeft = mapDisplayBoxToRawTopLeft(uiBox, rotation)
            floatArrayOf(
                rawTopLeft.left,
                1f - rawTopLeft.bottom,
                rawTopLeft.right,
                1f - rawTopLeft.top
            )
        }

        var encoder: MediaCodec? = null
        var decoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var eglPipeline: GlInpaintPipeline? = null

        try {
            val (configuredEncoder, finalW, finalH) = createConfiguredEncoder(encWidth, encHeight, frameRate, bitrate)
            encoder = configuredEncoder
            val encoderInputSurface = encoder.createInputSurface()
            encoder.start()

            eglPipeline = GlInpaintPipeline(
                outputSurface = encoderInputSurface,
                width = finalW,
                height = finalH,
                glBoxes = glBoxes,
                featherNormalized = (featherPx.coerceIn(1, 14) / max(finalW, finalH).toFloat()) * 2.0f,
                smartMask = smartMask
            )

            val videoMime = videoFormat.getString(MediaFormat.KEY_MIME)!!
            decoder = MediaCodec.createDecoderByType(videoMime)
            decoder.configure(videoFormat, eglPipeline.decoderSurface, null, 0)
            decoder.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            if (rotation != 0) {
                muxer.setOrientationHint(rotation)
            }

            extractor.selectTrack(videoTrackIndex)

            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()
            var muxerVideoTrack = -1
            var muxerAudioTrack = -1
            var muxerStarted = false

            if (audioTrackIndex >= 0 && audioFormat != null) {
                muxerAudioTrack = runCatching { muxer.addTrack(audioFormat) }.getOrDefault(-1)
            }

            var inputDone = false
            var decoderDone = false
            var encoderDone = false
            var frameCount = 0

            onProgress(0.02f, "Initializing GPU video pipeline...")

            while (!encoderDone) {
                currentCoroutineContext().ensureActive()

                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime.coerceAtLeast(0L)
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            extractor.advance()
                        }
                    }
                }

                var encoderDrainActive = true
                while (encoderDrainActive) {
                    val outIdx = encoder.dequeueOutputBuffer(encInfo, 5_000)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            encoderDrainActive = false
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                muxerVideoTrack = muxer.addTrack(encoder.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = encoder.getOutputBuffer(outIdx)!!
                            if ((encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                encInfo.size = 0
                            }
                            if (encInfo.size > 0 && muxerStarted) {
                                outBuf.position(encInfo.offset)
                                outBuf.limit(encInfo.offset + encInfo.size)
                                muxer.writeSampleData(muxerVideoTrack, outBuf, encInfo)
                            }
                            encoder.releaseOutputBuffer(outIdx, false)
                            if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                encoderDone = true
                                encoderDrainActive = false
                            }
                        }
                    }
                }

                if (!decoderDone) {
                    val decOutIdx = decoder.dequeueOutputBuffer(decInfo, 10_000)
                    if (decOutIdx >= 0) {
                        val doRender = decInfo.size > 0
                        decoder.releaseOutputBuffer(decOutIdx, doRender)
                        if (doRender) {
                            eglPipeline.awaitAndDrawFrame(decInfo.presentationTimeUs.coerceAtLeast(0L) * 1000L)
                            frameCount++
                            if (durationMs > 0 && frameCount % 4 == 0) {
                                val pct = ((decInfo.presentationTimeUs / 1000f) / durationMs).coerceIn(0.03f, 0.92f)
                                onProgress(pct, "Cleaning frame $frameCount...")
                            }
                        }
                        if ((decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            encoder.signalEndOfInputStream()
                            decoderDone = true
                        }
                    }
                }
            }

            if (muxerStarted && audioTrackIndex >= 0 && muxerAudioTrack >= 0 && audioFormat != null) {
                onProgress(0.95f, "Muxing original audio track...")
                extractor.unselectTrack(videoTrackIndex)
                extractor.selectTrack(audioTrackIndex)
                extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

                val maxBufSize = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    max(256 * 1024, audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                } else {
                    1024 * 1024
                }
                val audioBuf = ByteBuffer.allocate(maxBufSize)
                val audioInfo = MediaCodec.BufferInfo()
                var lastAudioPts = -1L

                while (true) {
                    currentCoroutineContext().ensureActive()
                    val sampleSize = extractor.readSampleData(audioBuf, 0)
                    if (sampleSize < 0) break
                    val pts = extractor.sampleTime
                    if (pts >= 0 && pts >= lastAudioPts) {
                        lastAudioPts = pts
                        audioInfo.offset = 0
                        audioInfo.size = sampleSize
                        audioInfo.presentationTimeUs = pts
                        audioInfo.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else {
                            0
                        }
                        muxer.writeSampleData(muxerAudioTrack, audioBuf, audioInfo)
                    }
                    extractor.advance()
                }
            }

            onProgress(1f, "Video export complete!")
            val displayW = if (rotation == 90 || rotation == 270) finalH else finalW
            val displayH = if (rotation == 90 || rotation == 270) finalW else finalH
            return VideoProcessResult(
                outputFile = outputFile,
                width = displayW,
                height = displayH,
                durationMs = durationMs
            )
        } finally {
            runCatching { decoder?.stop(); decoder?.release() }
            runCatching { encoder?.stop(); encoder?.release() }
            runCatching { eglPipeline?.release() }
            runCatching { muxer?.stop(); muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun createConfiguredEncoder(
        width: Int,
        height: Int,
        frameRate: Int,
        bitrate: Int
    ): Triple<MediaCodec, Int, Int> {
        val candidates = listOf(
            width to height,
            ((width / 16) * 16).coerceAtLeast(16) to ((height / 16) * 16).coerceAtLeast(16),
            720 to (((720f * height / width.toFloat()).roundToInt() / 16) * 16).coerceAtLeast(16)
        ).distinct()

        var lastError: Exception? = null
        for ((w, h) in candidates) {
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try {
                val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                return Triple(codec, w, h)
            } catch (e: Exception) {
                lastError = e
                runCatching { codec.release() }
            }
        }
        throw lastError ?: IllegalStateException("Device H.264 encoder rejected video dimensions.")
    }

    private class GlInpaintPipeline(
        outputSurface: Surface,
        private val width: Int,
        private val height: Int,
        private val glBoxes: List<FloatArray>,
        private val featherNormalized: Float,
        private val smartMask: Boolean
    ) : SurfaceTexture.OnFrameAvailableListener {

        private val eglDisplay: EGLDisplay
        private val eglContext: EGLContext
        private val eglSurface: EGLSurface
        private val textureId: Int
        private val surfaceTexture: SurfaceTexture
        val decoderSurface: Surface

        private val programId: Int
        private val posHandle: Int
        private val texHandle: Int
        private val stMatrixHandle: Int
        private val boxCountHandle: Int
        private val boxesHandle: Int
        private val featherHandle: Int
        private val texelSizeHandle: Int
        private val smartMaskHandle: Int

        private val vertexBuffer: FloatBuffer
        private val stMatrix = FloatArray(16)
        private val frameSync = Object()
        private var frameAvailable = false

        init {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

            val attribList = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                0x3142, 1,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0)

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)

            val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], outputSurface, surfaceAttribs, 0)
            EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)

            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            textureId = textures[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            surfaceTexture = SurfaceTexture(textureId)
            surfaceTexture.setOnFrameAvailableListener(this)
            decoderSurface = Surface(surfaceTexture)

            programId = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            posHandle = GLES20.glGetAttribLocation(programId, "aPosition")
            texHandle = GLES20.glGetAttribLocation(programId, "aTexCoord")
            stMatrixHandle = GLES20.glGetUniformLocation(programId, "uSTMatrix")
            boxCountHandle = GLES20.glGetUniformLocation(programId, "uBoxCount")
            boxesHandle = GLES20.glGetUniformLocation(programId, "uBoxes")
            featherHandle = GLES20.glGetUniformLocation(programId, "uFeather")
            texelSizeHandle = GLES20.glGetUniformLocation(programId, "uTexelSize")
            smartMaskHandle = GLES20.glGetUniformLocation(programId, "uSmartMask")

            val quadData = floatArrayOf(
                -1f, -1f, 0f, 0f,
                1f, -1f, 1f, 0f,
                -1f, 1f, 0f, 1f,
                1f, 1f, 1f, 1f
            )
            vertexBuffer = ByteBuffer.allocateDirect(quadData.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .put(quadData)
            vertexBuffer.position(0)
        }

        override fun onFrameAvailable(st: SurfaceTexture?) {
            synchronized(frameSync) {
                frameAvailable = true
                frameSync.notifyAll()
            }
        }

        fun awaitAndDrawFrame(presentationTimeNs: Long) {
            synchronized(frameSync) {
                while (!frameAvailable) {
                    frameSync.wait(2_500)
                    if (!frameAvailable) break
                }
                frameAvailable = false
            }

            surfaceTexture.updateTexImage()
            surfaceTexture.getTransformMatrix(stMatrix)

            GLES20.glViewport(0, 0, width, height)
            GLES20.glUseProgram(programId)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)

            GLES20.glUniformMatrix4fv(stMatrixHandle, 1, false, stMatrix, 0)
            GLES20.glUniform1i(boxCountHandle, glBoxes.size)
            GLES20.glUniform1f(featherHandle, featherNormalized)
            GLES20.glUniform2f(texelSizeHandle, 1f / width.toFloat(), 1f / height.toFloat())
            GLES20.glUniform1i(smartMaskHandle, if (smartMask) 1 else 0)

            val flatBoxes = FloatArray(16)
            for (i in glBoxes.indices) {
                System.arraycopy(glBoxes[i], 0, flatBoxes, i * 4, 4)
            }
            GLES20.glUniform4fv(boxesHandle, 4, flatBoxes, 0)

            vertexBuffer.position(0)
            GLES20.glEnableVertexAttribArray(posHandle)
            GLES20.glVertexAttribPointer(posHandle, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)

            vertexBuffer.position(2)
            GLES20.glEnableVertexAttribArray(texHandle)
            GLES20.glVertexAttribPointer(texHandle, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, presentationTimeNs)
            EGL14.eglSwapBuffers(eglDisplay, eglSurface)
        }

        fun release() {
            runCatching { decoderSurface.release() }
            runCatching { surfaceTexture.release() }
            runCatching { GLES20.glDeleteProgram(programId) }
            runCatching {
                EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT
                )
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglTerminate(eglDisplay)
            }
        }

        private fun createProgram(vertexSrc: String, fragmentSrc: String): Int {
            val vs = loadShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
            val fs = loadShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
            val prog = GLES20.glCreateProgram()
            GLES20.glAttachShader(prog, vs)
            GLES20.glAttachShader(prog, fs)
            GLES20.glLinkProgram(prog)
            return prog
        }

        private fun loadShader(type: Int, src: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, src)
            GLES20.glCompileShader(shader)
            return shader
        }

        companion object {
            private const val VERTEX_SHADER = """
                attribute vec2 aPosition;
                attribute vec2 aTexCoord;
                varying vec2 vRawUv;
                void main() {
                    gl_Position = vec4(aPosition, 0.0, 1.0);
                    vRawUv = aTexCoord;
                }
            """

            private const val FRAGMENT_SHADER = """
                #extension GL_OES_EGL_image_external : require
                precision highp float;
                varying vec2 vRawUv;
                uniform samplerExternalOES sTexture;
                uniform mat4 uSTMatrix;
                uniform int uBoxCount;
                uniform vec4 uBoxes[4];
                uniform float uFeather;
                uniform vec2 uTexelSize;
                uniform int uSmartMask;

                vec4 sampleRaw(vec2 uv) {
                    vec2 clamped = clamp(uv, vec2(0.002), vec2(0.998));
                    vec4 transformed = uSTMatrix * vec4(clamped, 0.0, 1.0);
                    return texture2D(sTexture, transformed.xy);
                }

                vec3 clonePatchDetail(vec2 patchUv, float stepPx) {
                    vec3 center = sampleRaw(patchUv).rgb;
                    vec3 avg = (
                        sampleRaw(patchUv + vec2(stepPx, 0.0)).rgb +
                        sampleRaw(patchUv - vec2(stepPx, 0.0)).rgb +
                        sampleRaw(patchUv + vec2(0.0, stepPx)).rgb +
                        sampleRaw(patchUv - vec2(0.0, stepPx)).rgb
                    ) * 0.25;
                    return center - avg;
                }

                vec4 inpaintFromBox(vec2 uv, vec4 box) {
                    float px = max(uTexelSize.x, uTexelSize.y);
                    float pad1 = 3.0 * px;
                    float pad2 = 8.0 * px;
                    float pad3 = 16.0 * px;
                    float tang = 5.0 * px;

                    float leftX = clamp(box.x - pad1, 0.002, 0.998);
                    float rightX = clamp(box.z + pad1, 0.002, 0.998);
                    float botY = clamp(box.y - pad1, 0.002, 0.998);
                    float topY = clamp(box.w + pad1, 0.002, 0.998);

                    float dL = max(0.0005, uv.x - leftX);
                    float dR = max(0.0005, rightX - uv.x);
                    float dB = max(0.0005, uv.y - botY);
                    float dT = max(0.0005, topY - uv.y);

                    float confL = smoothstep(0.0, 0.012, box.x);
                    float confR = smoothstep(0.0, 0.012, 1.0 - box.z);
                    float confB = smoothstep(0.0, 0.012, box.y);
                    float confT = smoothstep(0.0, 0.012, 1.0 - box.w);

                    float wL = max(0.05, confL) / (dL * dL * sqrt(dL));
                    float wR = max(0.05, confR) / (dR * dR * sqrt(dR));
                    float wB = max(0.05, confB) / (dB * dB * sqrt(dB));
                    float wT = max(0.05, confT) / (dT * dT * sqrt(dT));

                    vec3 cL = (sampleRaw(vec2(leftX, uv.y)) * 3.0 +
                               sampleRaw(vec2(leftX - pad2, uv.y)) * 2.0 +
                               sampleRaw(vec2(leftX - pad3, uv.y)) +
                               sampleRaw(vec2(leftX - pad2, uv.y + tang)) +
                               sampleRaw(vec2(leftX - pad2, uv.y - tang))).rgb / 8.0;
                    vec3 cR = (sampleRaw(vec2(rightX, uv.y)) * 3.0 +
                               sampleRaw(vec2(rightX + pad2, uv.y)) * 2.0 +
                               sampleRaw(vec2(rightX + pad3, uv.y)) +
                               sampleRaw(vec2(rightX + pad2, uv.y + tang)) +
                               sampleRaw(vec2(rightX + pad2, uv.y - tang))).rgb / 8.0;
                    vec3 cB = (sampleRaw(vec2(uv.x, botY)) * 3.0 +
                               sampleRaw(vec2(uv.x, botY - pad2)) * 2.0 +
                               sampleRaw(vec2(uv.x, botY - pad3)) +
                               sampleRaw(vec2(uv.x + tang, botY - pad2)) +
                               sampleRaw(vec2(uv.x - tang, botY - pad2))).rgb / 8.0;
                    vec3 cT = (sampleRaw(vec2(uv.x, topY)) * 3.0 +
                               sampleRaw(vec2(uv.x, topY + pad2)) * 2.0 +
                               sampleRaw(vec2(uv.x, topY + pad3)) +
                               sampleRaw(vec2(uv.x + tang, topY + pad2)) +
                               sampleRaw(vec2(uv.x - tang, topY + pad2))).rgb / 8.0;

                    float totalW = wL + wR + wB + wT;
                    vec3 smoothRgb = (cL * wL + cR * wR + cB * wB + cT * wT) / totalW;

                    // Reflected real texture cloning from strongest clean collar region (no flat paint!)
                    float band = max(px * 18.0, min(box.z - box.x, box.w - box.y) * 0.45);
                    vec2 patchUv = uv;
                    if (wT >= wB && wT >= wL && wT >= wR) {
                        patchUv = vec2(uv.x, clamp(topY + mod(dT, band), 0.004, 0.996));
                    } else if (wB >= wL && wB >= wR) {
                        patchUv = vec2(uv.x, clamp(botY - mod(dB, band), 0.004, 0.996));
                    } else if (wL >= wR) {
                        patchUv = vec2(clamp(leftX - mod(dL, band), 0.004, 0.996), uv.y);
                    } else {
                        patchUv = vec2(clamp(rightX + mod(dR, band), 0.004, 0.996), uv.y);
                    }
                    vec3 realDetail = clonePatchDetail(patchUv, 3.0 * px);
                    float grain = fract(sin(dot(uv, vec2(12.9898, 78.233))) * 43758.5453) - 0.5;
                    vec3 texturedRgb = clamp(smoothRgb + realDetail * 1.15 + vec3(grain * 0.01), 0.0, 1.0);

                    // Pack smooth luminance reference into .a for Smart Mask contrast detection
                    float smoothLuma = dot(smoothRgb, vec3(0.299, 0.587, 0.114));
                    return vec4(texturedRgb, smoothLuma);
                }

                void main() {
                    vec4 baseColor = sampleRaw(vRawUv);
                    vec3 finalRgb = baseColor.rgb;
                    float px = max(uTexelSize.x, uTexelSize.y);

                    for (int i = 0; i < 4; i++) {
                        if (i >= uBoxCount) break;
                        vec4 b = uBoxes[i];
                        if (vRawUv.x >= b.x && vRawUv.x <= b.z && vRawUv.y >= b.y && vRawUv.y <= b.w) {
                            float dx = min(vRawUv.x - b.x, b.z - vRawUv.x);
                            float dy = min(vRawUv.y - b.y, b.w - vRawUv.y);
                            float edgeDist = min(dx, dy);
                            float alpha = smoothstep(0.0, max(0.004, uFeather), edgeDist);
                            vec4 cleanSample = inpaintFromBox(vRawUv, b);

                            float maskWeight = 1.0;
                            if (uSmartMask == 1) {
                                float span = 6.0 * px;
                                vec3 cL6 = sampleRaw(vRawUv - vec2(span, 0.0)).rgb;
                                vec3 cR6 = sampleRaw(vRawUv + vec2(span, 0.0)).rgb;
                                vec3 cU6 = sampleRaw(vRawUv + vec2(0.0, span)).rgb;
                                vec3 cD6 = sampleRaw(vRawUv - vec2(0.0, span)).rgb;

                                bool contVert = length(baseColor.rgb - cU6) < 0.10 && length(baseColor.rgb - cD6) < 0.10;
                                bool contHoriz = length(baseColor.rgb - cL6) < 0.10 && length(baseColor.rgb - cR6) < 0.10;

                                float halo = 2.5 * px;
                                vec3 h1 = sampleRaw(vRawUv + vec2(halo, 0.0)).rgb;
                                vec3 h2 = sampleRaw(vRawUv - vec2(halo, 0.0)).rgb;
                                vec3 h3 = sampleRaw(vRawUv + vec2(0.0, halo)).rgb;
                                vec3 h4 = sampleRaw(vRawUv - vec2(0.0, halo)).rgb;

                                vec3 localAxisBg = (length(cL6 - cR6) < length(cU6 - cD6))
                                    ? (cL6 + cR6) * 0.5
                                    : (cU6 + cD6) * 0.5;

                                float localStroke = max(
                                    length(baseColor.rgb - localAxisBg),
                                    max(max(length(h1 - localAxisBg), length(h2 - localAxisBg)),
                                        max(length(h3 - localAxisBg), length(h4 - localAxisBg)))
                                );
                                float bgDelta = length(baseColor.rgb - cleanSample.rgb);

                                if (contVert || contHoriz) {
                                    maskWeight = 0.0;
                                } else {
                                    maskWeight = smoothstep(0.08, 0.21, max(localStroke, bgDelta * 0.65));
                                }
                            }

                            finalRgb = mix(finalRgb, cleanSample.rgb, alpha * maskWeight);
                        }
                    }

                    gl_FragColor = vec4(finalRgb, baseColor.a);
                }
            """
        }
    }
}
