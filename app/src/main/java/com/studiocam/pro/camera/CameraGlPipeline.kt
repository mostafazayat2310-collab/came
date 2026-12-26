package com.studiocam.pro.camera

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
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import com.studiocam.pro.model.StudioUiState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Dual-surface OpenGL ES 2.0 pipeline using EGL14.
 * Renders the CameraX external OES texture with real-time bilateral skin beauty,
 * ML Kit Portrait AI bokeh, 8 cinematic color grading filters, letterbox, and
 * burned-in Arabic captions to BOTH the preview surface and the MP4 encoder surface.
 */
class CameraGlPipeline(
    private val onCameraSurfaceReady: (SurfaceTexture) -> Unit
) {
    private val glThread = HandlerThread("StudioGlPipeline").apply { start() }
    private val glHandler = Handler(glThread.looper)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var previewSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var encoderSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var previewWidth = 1080
    private var previewHeight = 1920

    private var program = 0
    private var cameraTexId = 0
    private var maskTexId = 0
    private var captionTexId = 0
    private var cameraSurfaceTexture: SurfaceTexture? = null
    private val texMatrix = FloatArray(16)

    @Volatile var uiState: StudioUiState = StudioUiState()
    @Volatile var segmenter: PortraitSegmenter? = null
    @Volatile private var activeRecorder: StudioMediaRecorder? = null
    private var recordStartNs = -1L

    private var lastMaskRef: Bitmap? = null
    private var lastCaptionText = ""
    private var captionUploaded = false

    private val quadVertices: FloatBuffer = createFloatBuffer(
        floatArrayOf(
            -1f, -1f,
             1f, -1f,
            -1f,  1f,
             1f,  1f
        )
    )
    private val quadTexCoords: FloatBuffer = createFloatBuffer(
        floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )
    )

    // Uniform/attrib locations
    private var aPosition = 0
    private var aTexCoord = 0
    private var uTexMatrix = 0
    private var sCamera = 0
    private var sMask = 0
    private var sCaption = 0
    private var uFilterId = 0
    private var uSmooth = 0
    private var uBrighten = 0
    private var uWarmth = 0
    private var uBokehStrength = 0
    private var uUseBokeh = 0
    private var uUseCaption = 0
    private var uLetterbox = 0
    private var uTexelSize = 0

    fun attachPreviewSurface(surface: Surface, width: Int, height: Int) {
        glHandler.post {
            previewWidth = width.coerceAtLeast(1)
            previewHeight = height.coerceAtLeast(1)
            initEglIfNeeded()
            if (previewSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, previewSurface)
            }
            val attribs = intArrayOf(EGL14.EGL_NONE)
            previewSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, attribs, 0)
            makeCurrent(previewSurface)
            if (program == 0) {
                setupGlObjects()
            }
        }
    }

    fun updatePreviewSize(width: Int, height: Int) {
        previewWidth = width.coerceAtLeast(1)
        previewHeight = height.coerceAtLeast(1)
    }

    fun detachPreviewSurface() {
        glHandler.post {
            if (previewSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, previewSurface)
                previewSurface = EGL14.EGL_NO_SURFACE
            }
        }
    }

    fun attachRecorder(recorder: StudioMediaRecorder) {
        glHandler.post {
            detachRecorderInternal()
            val surface = recorder.inputSurface ?: return@post
            val attribs = intArrayOf(EGL14.EGL_NONE)
            encoderSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, attribs, 0)
            recordStartNs = -1L
            activeRecorder = recorder
        }
    }

    fun detachRecorder(onDone: () -> Unit = {}) {
        glHandler.post {
            detachRecorderInternal()
            onDone()
        }
    }

    private fun detachRecorderInternal() {
        activeRecorder = null
        recordStartNs = -1L
        if (encoderSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglDestroySurface(eglDisplay, encoderSurface)
            encoderSurface = EGL14.EGL_NO_SURFACE
        }
    }

    fun release() {
        glHandler.post {
            detachRecorderInternal()
            if (previewSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, previewSurface)
                previewSurface = EGL14.EGL_NO_SURFACE
            }
            cameraSurfaceTexture?.release()
            cameraSurfaceTexture = null
            if (program != 0) {
                GLES20.glDeleteProgram(program)
                program = 0
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglTerminate(eglDisplay)
                eglDisplay = EGL14.EGL_NO_DISPLAY
            }
            glThread.quitSafely()
        }
    }

    private fun initEglIfNeeded() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) return
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

        val EGL_RECORDABLE_ANDROID = 0x3142
        val configAttribs = intArrayOf(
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
        EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0)
        eglConfig = configs[0]

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
    }

    private fun makeCurrent(surface: EGLSurface) {
        if (surface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(eglDisplay, surface, surface, eglContext)
        }
    }

    private fun setupGlObjects() {
        program = linkProgram(GlShaders.VERTEX_SHADER, GlShaders.FRAGMENT_SHADER)
        aPosition = GLES20.glGetAttribLocation(program, "aPosition")
        aTexCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
        uTexMatrix = GLES20.glGetUniformLocation(program, "uTexMatrix")
        sCamera = GLES20.glGetUniformLocation(program, "sCamera")
        sMask = GLES20.glGetUniformLocation(program, "sMask")
        sCaption = GLES20.glGetUniformLocation(program, "sCaption")
        uFilterId = GLES20.glGetUniformLocation(program, "uFilterId")
        uSmooth = GLES20.glGetUniformLocation(program, "uSmooth")
        uBrighten = GLES20.glGetUniformLocation(program, "uBrighten")
        uWarmth = GLES20.glGetUniformLocation(program, "uWarmth")
        uBokehStrength = GLES20.glGetUniformLocation(program, "uBokehStrength")
        uUseBokeh = GLES20.glGetUniformLocation(program, "uUseBokeh")
        uUseCaption = GLES20.glGetUniformLocation(program, "uUseCaption")
        uLetterbox = GLES20.glGetUniformLocation(program, "uLetterbox")
        uTexelSize = GLES20.glGetUniformLocation(program, "uTexelSize")

        cameraTexId = createExternalTexture()
        maskTexId = create2DTexture()
        captionTexId = create2DTexture()

        val st = SurfaceTexture(cameraTexId)
        st.setDefaultBufferSize(1080, 1920)
        st.setOnFrameAvailableListener({ onFrameAvailable() }, glHandler)
        cameraSurfaceTexture = st
        onCameraSurfaceReady(st)
    }

    private fun onFrameAvailable() {
        val st = cameraSurfaceTexture ?: return
        if (previewSurface == EGL14.EGL_NO_SURFACE) return

        makeCurrent(previewSurface)
        try {
            st.updateTexImage()
            st.getTransformMatrix(texMatrix)
        } catch (_: Exception) {
            return
        }

        val state = uiState
        uploadDynamicTextures(state)

        // 1) Render to screen preview
        drawQuad(previewWidth, previewHeight, state)
        EGL14.eglSwapBuffers(eglDisplay, previewSurface)

        // 2) Render to MP4 encoder surface when recording & not paused
        val rec = activeRecorder
        if (rec != null && rec.isRecording && !state.isPaused && encoderSurface != EGL14.EGL_NO_SURFACE) {
            makeCurrent(encoderSurface)
            drawQuad(rec.width, rec.height, state)
            val nowNs = System.nanoTime()
            if (recordStartNs < 0) recordStartNs = nowNs
            EGLExt.eglPresentationTimeANDROID(eglDisplay, encoderSurface, nowNs - recordStartNs)
            EGL14.eglSwapBuffers(eglDisplay, encoderSurface)
            rec.drainVideoEncoder(endOfStream = false)
        }
    }

    private fun uploadDynamicTextures(state: StudioUiState) {
        // Upload latest ML Kit portrait segmentation mask if changed
        val mask = segmenter?.latestMask
        if (mask != null && mask !== lastMaskRef && !mask.isRecycled) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTexId)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, mask, 0)
            lastMaskRef = mask
        }

        // Upload caption bitmap overlay if text changed
        val captionText = if (state.captionsEnabled && state.burnCaptionsInVideo) state.liveCaptionText else ""
        if (captionText != lastCaptionText) {
            lastCaptionText = captionText
            if (captionText.isNotBlank()) {
                val bmp = CaptionOverlayRenderer.render(captionText, 1080, 1920)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, captionTexId)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                bmp.recycle()
                captionUploaded = true
            } else {
                captionUploaded = false
            }
        }
    }

    private fun drawQuad(width: Int, height: Int, state: StudioUiState) {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        GLES20.glUseProgram(program)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexId)
        GLES20.glUniform1i(sCamera, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTexId)
        GLES20.glUniform1i(sMask, 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, captionTexId)
        GLES20.glUniform1i(sCaption, 2)

        GLES20.glUniformMatrix4fv(uTexMatrix, 1, false, texMatrix, 0)
        GLES20.glUniform1i(uFilterId, state.filter.id)
        GLES20.glUniform1f(uSmooth, state.beauty.smoothing)
        GLES20.glUniform1f(uBrighten, state.beauty.brighten)
        GLES20.glUniform1f(uWarmth, state.beauty.warmth)
        GLES20.glUniform1f(uBokehStrength, state.bokehStrength)
        val bokehActive = state.cameraMode.name == "PORTRAIT" && lastMaskRef != null
        GLES20.glUniform1i(uUseBokeh, if (bokehActive) 1 else 0)
        GLES20.glUniform1i(uUseCaption, if (captionUploaded) 1 else 0)
        val letterboxActive = state.letterboxEnabled || state.cameraMode.name == "CINEMA"
        GLES20.glUniform1i(uLetterbox, if (letterboxActive) 1 else 0)
        GLES20.glUniform2f(uTexelSize, 1f / width.coerceAtLeast(1), 1f / height.coerceAtLeast(1))

        quadVertices.position(0)
        GLES20.glEnableVertexAttribArray(aPosition)
        GLES20.glVertexAttribPointer(aPosition, 2, GLES20.GL_FLOAT, false, 0, quadVertices)

        quadTexCoords.position(0)
        GLES20.glEnableVertexAttribArray(aTexCoord)
        GLES20.glVertexAttribPointer(aTexCoord, 2, GLES20.GL_FLOAT, false, 0, quadTexCoords)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPosition)
        GLES20.glDisableVertexAttribArray(aTexCoord)
    }

    private fun createExternalTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, ids[0])
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun create2DTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun linkProgram(vsSource: String, fsSource: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSource)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSource)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        return shader
    }

    private fun createFloatBuffer(data: FloatArray): FloatBuffer {
        return ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }
    }
}
