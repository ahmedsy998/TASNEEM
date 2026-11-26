package com.example.media

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.view.Surface
import com.example.model.MediaCropMode
import com.example.model.PhoneMediaBackground
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Hardware-accelerated OpenGL ES 2.0 / EGL14 video frame compositor feeding a MediaCodec
 * input Surface with exact monotonic presentation timestamps (EGLExt.eglPresentationTimeANDROID).
 *
 * Eliminates per-frame Bitmap allocations and Software Canvas locks during MP4 export:
 * - Video backgrounds are decoded zero-copy via an external OES SurfaceTexture.
 * - Static image backgrounds are uploaded once to a 2D texture.
 * - The Quranic typography/header/signature overlay is drawn onto a single reusable ARGB_8888
 *   Bitmap and uploaded via glTexSubImage2D.
 */
class EglVideoCompositor(
    encoderInputSurface: Surface,
    private val outputWidth: Int,
    private val outputHeight: Int,
    private val isVideoBackground: Boolean,
    staticBackgroundBitmap: Bitmap?
) {

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var oesProgram = 0
    private var tex2dProgram = 0

    private var oesTextureId = 0
    private var staticBgTextureId = 0
    private var fallbackBgTextureId = 0
    private var overlayTextureId = 0
    private var overlayTextureInitialized = false

    private var staticBgWidth = staticBackgroundBitmap?.width ?: 0
    private var staticBgHeight = staticBackgroundBitmap?.height ?: 0

    private val frameSyncLock = Object()
    @Volatile
    private var frameAvailable = false

    var surfaceTexture: SurfaceTexture? = null
        private set
    var decoderSurface: Surface? = null
        private set

    private val quadVertices: FloatBuffer = ByteBuffer
        .allocateDirect(16 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            // x, y, u, v_gl (bottom-up: y=-1 -> v=0, y=+1 -> v=1)
            put(
                floatArrayOf(
                    -1f, -1f, 0f, 0f,
                     1f, -1f, 1f, 0f,
                    -1f,  1f, 0f, 1f,
                     1f,  1f, 1f, 1f
                )
            )
            position(0)
        }

    private val stMatrix = FloatArray(16)
    private val uvTransformMatrix = FloatArray(16)
    private val cropAdjustedMatrix = FloatArray(16)
    private val identityMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }

    init {
        initEgl(encoderInputSurface)
        makeCurrent()
        oesProgram = createProgram(VERTEX_SHADER, FRAGMENT_SHADER_OES)
        tex2dProgram = createProgram(VERTEX_SHADER, FRAGMENT_SHADER_2D)

        if (isVideoBackground) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            oesTextureId = ids[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            val st = SurfaceTexture(oesTextureId)
            st.setOnFrameAvailableListener {
                synchronized(frameSyncLock) {
                    frameAvailable = true
                    frameSyncLock.notifyAll()
                }
            }
            surfaceTexture = st
            decoderSurface = Surface(st)
        } else if (staticBackgroundBitmap != null && !staticBackgroundBitmap.isRecycled) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            staticBgTextureId = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, staticBgTextureId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, staticBackgroundBitmap, 0)
        }

        val overlayIds = IntArray(1)
        GLES20.glGenTextures(1, overlayIds, 0)
        overlayTextureId = overlayIds[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTextureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun initEgl(surface: Surface) {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(eglDisplay != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) { "Unable to initialize EGL14" }

        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        check(
            EGL14.eglChooseConfig(
                eglDisplay,
                attribList,
                0,
                configs,
                0,
                configs.size,
                numConfigs,
                0
            ) && numConfigs[0] > 0 && configs[0] != null
        ) { "Unable to find RGB888+recordable ES2 EGL config" }

        val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        check(eglContext != EGL14.EGL_NO_CONTEXT) { "Failed to create EGL context" }

        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], surface, surfaceAttribs, 0)
        check(eglSurface != EGL14.EGL_NO_SURFACE) { "Failed to create EGL window surface" }
    }

    private fun makeCurrent() {
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
    }

    /**
     * Waits briefly for a newly decoded frame on the SurfaceTexture and updates the OES texture.
     */
    fun awaitAndLatchNewVideoFrame(timeoutMs: Long = 250L): Boolean {
        val st = surfaceTexture ?: return false
        synchronized(frameSyncLock) {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (!frameAvailable) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) break
                try {
                    frameSyncLock.wait(remaining)
                } catch (_: InterruptedException) {
                    break
                }
            }
            if (!frameAvailable) return false
            frameAvailable = false
        }
        makeCurrent()
        st.updateTexImage()
        st.getTransformMatrix(stMatrix)
        return true
    }

    fun resetPendingVideoFrameFlag() {
        synchronized(frameSyncLock) {
            frameAvailable = false
        }
    }

    /**
     * Composites the background (video OES frame or static 2D bitmap) + [overlayBitmap]
     * onto the MediaCodec input surface and stamps [presentationTimeUs] cleanly.
     */
    fun drawFrameAndSwap(
        presentationTimeUs: Long,
        mediaConfig: PhoneMediaBackground,
        sourceWidth: Int,
        sourceHeight: Int,
        hasVideoTexture: Boolean,
        overlayBitmap: Bitmap,
        fallbackBgBitmap: Bitmap? = null
    ) {
        makeCurrent()
        GLES20.glViewport(0, 0, outputWidth, outputHeight)
        GLES20.glDisable(GLES20.GL_BLEND)
        // Base Tasneem Deep Charcoal (#1D2227)
        GLES20.glClearColor(29f / 255f, 34f / 255f, 39f / 255f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        val brightnessShift = mediaConfig.brightness.coerceIn(-0.6f, 0.6f)

        // 1. Background layer
        if (isVideoBackground && hasVideoTexture && oesTextureId != 0) {
            buildUvTransformForSource(
                srcW = sourceWidth,
                srcH = sourceHeight,
                mediaConfig = mediaConfig,
                baseMatrix = stMatrix,
                flipVertical = false,
                outMatrix = cropAdjustedMatrix
            )
            drawTexturedQuad(
                program = oesProgram,
                textureTarget = GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                textureId = oesTextureId,
                uvMatrix = cropAdjustedMatrix,
                brightnessShift = brightnessShift,
                clampBounds = true
            )
        } else if (fallbackBgBitmap != null && !fallbackBgBitmap.isRecycled) {
            if (fallbackBgTextureId == 0) {
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                fallbackBgTextureId = ids[0]
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fallbackBgTextureId)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            } else {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fallbackBgTextureId)
            }
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, fallbackBgBitmap, 0)
            buildUvTransformForSource(
                srcW = fallbackBgBitmap.width,
                srcH = fallbackBgBitmap.height,
                mediaConfig = mediaConfig,
                baseMatrix = identityMatrix,
                flipVertical = true,
                outMatrix = cropAdjustedMatrix
            )
            drawTexturedQuad(
                program = tex2dProgram,
                textureTarget = GLES20.GL_TEXTURE_2D,
                textureId = fallbackBgTextureId,
                uvMatrix = cropAdjustedMatrix,
                brightnessShift = brightnessShift,
                clampBounds = true
            )
        } else if (!isVideoBackground && staticBgTextureId != 0 && staticBgWidth > 0 && staticBgHeight > 0) {
            buildUvTransformForSource(
                srcW = staticBgWidth,
                srcH = staticBgHeight,
                mediaConfig = mediaConfig,
                baseMatrix = identityMatrix,
                flipVertical = true,
                outMatrix = cropAdjustedMatrix
            )
            drawTexturedQuad(
                program = tex2dProgram,
                textureTarget = GLES20.GL_TEXTURE_2D,
                textureId = staticBgTextureId,
                uvMatrix = cropAdjustedMatrix,
                brightnessShift = brightnessShift,
                clampBounds = true
            )
        }

        // 2. Premultiplied ARGB_8888 Quran overlay layer (dimming vignette + verse + headers + signature)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTextureId)
        if (!overlayTextureInitialized) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, overlayBitmap, 0)
            overlayTextureInitialized = true
        } else {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, overlayBitmap)
        }
        // Flip Y for Bitmap -> GL bottom-up quad coordinates
        Matrix.setIdentityM(uvTransformMatrix, 0)
        Matrix.translateM(uvTransformMatrix, 0, 0f, 1f, 0f)
        Matrix.scaleM(uvTransformMatrix, 0, 1f, -1f, 1f)
        drawTexturedQuad(
            program = tex2dProgram,
            textureTarget = GLES20.GL_TEXTURE_2D,
            textureId = overlayTextureId,
            uvMatrix = uvTransformMatrix,
            brightnessShift = 0f,
            clampBounds = false
        )
        GLES20.glDisable(GLES20.GL_BLEND)

        EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, presentationTimeUs * 1000L)
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    /**
     * Computes a 4x4 UV matrix matching VideoFrameCanvasRenderer's crop/fit/scale/offset math,
     * composed cleanly with either SurfaceTexture.getTransformMatrix or a bitmap Y-flip.
     */
    private fun buildUvTransformForSource(
        srcW: Int,
        srcH: Int,
        mediaConfig: PhoneMediaBackground,
        baseMatrix: FloatArray,
        flipVertical: Boolean,
        outMatrix: FloatArray
    ) {
        val safeSrcW = srcW.coerceAtLeast(1).toFloat()
        val safeSrcH = srcH.coerceAtLeast(1).toFloat()
        val outW = outputWidth.toFloat().coerceAtLeast(1f)
        val outH = outputHeight.toFloat().coerceAtLeast(1f)

        val baseScale = when (mediaConfig.cropMode) {
            MediaCropMode.CENTER_CROP, MediaCropMode.CUSTOM_PAN_ZOOM -> max(outW / safeSrcW, outH / safeSrcH)
            MediaCropMode.FIT_CENTER -> min(outW / safeSrcW, outH / safeSrcH)
        }
        val finalScale = baseScale * mediaConfig.scale.coerceIn(0.4f, 4.0f)

        val renderedW = safeSrcW * finalScale
        val renderedH = safeSrcH * finalScale
        val uvScaleX = (outW / renderedW).coerceAtLeast(0.01f)
        val uvScaleY = (outH / renderedH).coerceAtLeast(0.01f)

        // Positive offsetX shifts image right -> texture sampling shifts left
        val dxFrac = (mediaConfig.offsetX * 0.35f) * (outW / renderedW)
        val dyFrac = (mediaConfig.offsetY * 0.35f) * (outH / renderedH)

        val cropMat = FloatArray(16)
        Matrix.setIdentityM(cropMat, 0)
        if (flipVertical) {
            Matrix.translateM(cropMat, 0, 0f, 1f, 0f)
            Matrix.scaleM(cropMat, 0, 1f, -1f, 1f)
        }
        Matrix.translateM(cropMat, 0, 0.5f - dxFrac, 0.5f + if (flipVertical) -dyFrac else dyFrac, 0f)
        Matrix.scaleM(cropMat, 0, uvScaleX, uvScaleY, 1f)
        Matrix.translateM(cropMat, 0, -0.5f, -0.5f, 0f)

        Matrix.multiplyMM(outMatrix, 0, baseMatrix, 0, cropMat, 0)
    }

    private fun drawTexturedQuad(
        program: Int,
        textureTarget: Int,
        textureId: Int,
        uvMatrix: FloatArray,
        brightnessShift: Float,
        clampBounds: Boolean
    ) {
        GLES20.glUseProgram(program)
        val posHandle = GLES20.glGetAttribLocation(program, "aPosition")
        val texHandle = GLES20.glGetAttribLocation(program, "aTexCoord")
        val texMatHandle = GLES20.glGetUniformLocation(program, "uTexMatrix")
        val brightnessHandle = GLES20.glGetUniformLocation(program, "uBrightness")
        val clampHandle = GLES20.glGetUniformLocation(program, "uClampBounds")

        quadVertices.position(0)
        GLES20.glEnableVertexAttribArray(posHandle)
        GLES20.glVertexAttribPointer(posHandle, 2, GLES20.GL_FLOAT, false, 16, quadVertices)

        quadVertices.position(2)
        GLES20.glEnableVertexAttribArray(texHandle)
        GLES20.glVertexAttribPointer(texHandle, 2, GLES20.GL_FLOAT, false, 16, quadVertices)

        GLES20.glUniformMatrix4fv(texMatHandle, 1, false, uvMatrix, 0)
        GLES20.glUniform1f(brightnessHandle, brightnessShift)
        GLES20.glUniform1f(clampHandle, if (clampBounds) 1.0f else 0.0f)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(textureTarget, textureId)
        val samplerHandle = GLES20.glGetUniformLocation(program, "uTexture")
        GLES20.glUniform1i(samplerHandle, 0)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(posHandle)
        GLES20.glDisableVertexAttribArray(texHandle)
    }

    fun release() {
        try {
            decoderSurface?.release()
        } catch (_: Exception) {
        }
        decoderSurface = null
        try {
            surfaceTexture?.release()
        } catch (_: Exception) {
        }
        surfaceTexture = null

        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            try {
                makeCurrent()
                val texIds = intArrayOf(oesTextureId, staticBgTextureId, fallbackBgTextureId, overlayTextureId).filter { it != 0 }.toIntArray()
                if (texIds.isNotEmpty()) GLES20.glDeleteTextures(texIds.size, texIds, 0)
                if (oesProgram != 0) GLES20.glDeleteProgram(oesProgram)
                if (tex2dProgram != 0) GLES20.glDeleteProgram(tex2dProgram)
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglReleaseThread()
                EGL14.eglTerminate(eglDisplay)
            } catch (_: Exception) {
            }
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vShader)
        GLES20.glAttachShader(program, fShader)
        GLES20.glLinkProgram(program)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        check(linkStatus[0] == GLES20.GL_TRUE) {
            "GL link failed: ${GLES20.glGetProgramInfoLog(program)}"
        }
        GLES20.glDeleteShader(vShader)
        GLES20.glDeleteShader(fShader)
        return program
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        check(compiled[0] == GLES20.GL_TRUE) {
            "GL compile failed: ${GLES20.glGetShaderInfoLog(shader)}"
        }
        return shader
    }

    companion object {
        private const val EGL_RECORDABLE_ANDROID = 0x3142

        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vRawUv;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vRawUv = aTexCoord;
                vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
            }
        """

        private const val FRAGMENT_SHADER_OES = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES uTexture;
            uniform float uBrightness;
            uniform float uClampBounds;
            varying vec2 vTexCoord;
            void main() {
                if (uClampBounds > 0.5 && (vTexCoord.x < 0.0 || vTexCoord.x > 1.0 || vTexCoord.y < 0.0 || vTexCoord.y > 1.0)) {
                    gl_FragColor = vec4(29.0/255.0, 34.0/255.0, 39.0/255.0, 1.0);
                    return;
                }
                vec4 c = texture2D(uTexture, vTexCoord);
                vec3 rgb = clamp(c.rgb + vec3(uBrightness), 0.0, 1.0);
                gl_FragColor = vec4(rgb, 1.0);
            }
        """

        private const val FRAGMENT_SHADER_2D = """
            precision mediump float;
            uniform sampler2D uTexture;
            uniform float uBrightness;
            uniform float uClampBounds;
            varying vec2 vTexCoord;
            void main() {
                if (uClampBounds > 0.5 && (vTexCoord.x < 0.0 || vTexCoord.x > 1.0 || vTexCoord.y < 0.0 || vTexCoord.y > 1.0)) {
                    gl_FragColor = vec4(29.0/255.0, 34.0/255.0, 39.0/255.0, 1.0);
                    return;
                }
                vec4 c = texture2D(uTexture, vTexCoord);
                vec3 rgb = clamp(c.rgb + vec3(uBrightness) * c.a, 0.0, 1.0);
                gl_FragColor = vec4(rgb, c.a);
            }
        """
    }
}
