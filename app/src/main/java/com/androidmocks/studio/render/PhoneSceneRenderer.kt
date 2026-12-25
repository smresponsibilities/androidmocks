package com.androidmocks.studio.render

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.view.Surface
import com.androidmocks.studio.device.DeviceDefinition
import com.androidmocks.studio.device.DeviceLibrary
import com.androidmocks.studio.model.BackgroundPreset
import com.androidmocks.studio.model.CameraState
import com.androidmocks.studio.model.StudioSettings
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin

/**
 * Owns GL objects and mutations exclusively on the GLSurfaceView renderer thread. The screenshot
 * bitmap is retained for texture uploads after surface recreation and must remain immutable.
 */
class PhoneSceneRenderer(
    initialScreenshot: Bitmap,
    initialDevice: DeviceDefinition = DeviceLibrary.defaultDevice(),
) : GLSurfaceView.Renderer {
    private var screenshot = initialScreenshot
    private var device = initialDevice
    private var camera = CameraState.DEFAULT
    private var studioSettings = StudioSettings.DEFAULT
    private var program = 0
    private var backgroundProgram = 0
    private var screenshotTexture = 0
    private var surfaceWidth = 1
    private var surfaceHeight = 1
    private val mainHandler = Handler(Looper.getMainLooper())
    private var bodyBuffers = List(initialDevice.bodyMeshes.size) { floatBuffer(initialDevice.bodyMeshes[it]) }
    private var bodyVertexCounts = initialDevice.bodyMeshes.map { it.size / FLOATS_PER_VERTEX }
    private var bodyMeshHasUvs = initialDevice.bodyMeshHasUvs
    private var bodyTextureBytes = initialDevice.bodyTexture
    private var bodyTextureBitmap: Bitmap? = null
    private var bodyTexture = 0
    private var bodyTextureStale = bodyTextureBytes != null
    private var screenData = initialDevice.screenMesh

    // Video preview: an external OES texture fed by SurfaceTexture. Created, updated and destroyed
    // only on the GL renderer thread; the player owning the Surface lives in the UI layer and is
    // notified through onVideoDetached when the GL surface takes the resources away.
    @Volatile
    private var videoActive = false
    private var videoTexture = 0
    private var videoSurfaceTexture: SurfaceTexture? = null
    @Volatile
    private var videoFrameReady = false
    private var videoHasFrame = false
    private val videoTransform = FloatArray(16)
    private var videoProgram = 0
    var videoFrameCallback: (() -> Unit)? = null
    var onVideoDetached: (() -> Unit)? = null
    private val focusPlaneData = buildFocusPlaneMesh()
    private val backgroundData = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private var screenBuffer = floatBuffer(screenData)
    private val focusPlaneBuffer = floatBuffer(focusPlaneData)
    private val backgroundBuffer = floatBuffer(backgroundData)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        videoProgram = createProgram(VERTEX_SHADER, VIDEO_FRAGMENT_SHADER)
        backgroundProgram = createProgram(BACKGROUND_VERTEX_SHADER, BACKGROUND_FRAGMENT_SHADER)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glClearColor(0.035f, 0.045f, 0.065f, 1f)
        createScreenshotTexture()
        bodyTexture = 0
        if (bodyTextureBitmap != null || bodyTextureStale) uploadBodyTexture()
        releaseVideoResources(notifyUi = true)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = width.coerceAtLeast(1)
        surfaceHeight = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        drawScene(surfaceWidth, surfaceHeight, transparentBackground = false, showFocusPlane = true, allowVideoFrame = true)
    }

    fun setCamera(value: CameraState) {
        camera = value
    }

    fun setStudioSettings(value: StudioSettings) {
        studioSettings = value
    }

    /** Called from the Compose main thread; only plain state changes here, GL work stays on the renderer thread. */
    fun setDevice(value: DeviceDefinition) {
        if (device.id == value.id) return
        device = value
        bodyBuffers = value.bodyMeshes.map { floatBuffer(it) }
        bodyVertexCounts = value.bodyMeshes.map { it.size / FLOATS_PER_VERTEX }
        bodyMeshHasUvs = value.bodyMeshHasUvs
        if (!value.bodyTexture.contentEquals(bodyTextureBytes)) {
            bodyTextureBytes = value.bodyTexture
            bodyTextureStale = true
        }
        screenData = value.screenMesh
        screenBuffer = floatBuffer(screenData)
    }

    fun setScreenshot(bitmap: Bitmap) {
        screenshot = bitmap
        if (screenshotTexture != 0) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, screenshotTexture)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, screenshot, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
    }

    fun renderPng(
        width: Int,
        height: Int,
        transparentBackground: Boolean,
        showFocusPlane: Boolean,
        callback: (Result<Bitmap>) -> Unit,
    ) {
        var framebuffer = 0
        var colorTexture = 0
        var depthBuffer = 0
        try {
            val maxTextureSize = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTextureSize, 0)
            require(width <= maxTextureSize[0] && height <= maxTextureSize[0]) {
                "This device cannot render a ${width}x$height image."
            }

            val ids = IntArray(1)
            GLES20.glGenFramebuffers(1, ids, 0)
            framebuffer = ids[0]
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer)

            GLES20.glGenTextures(1, ids, 0)
            colorTexture = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, colorTexture)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_RGBA,
                width,
                height,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                null,
            )
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                colorTexture,
                0,
            )

            GLES20.glGenRenderbuffers(1, ids, 0)
            depthBuffer = ids[0]
            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, depthBuffer)
            GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, width, height)
            GLES20.glFramebufferRenderbuffer(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_DEPTH_ATTACHMENT,
                GLES20.GL_RENDERBUFFER,
                depthBuffer,
            )
            check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                "The device could not create an export render target."
            }

            drawScene(width, height, transparentBackground, showFocusPlane, allowVideoFrame = false)
            val rgba = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, rgba)
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                val sourceRow = (height - 1 - y) * width * 4
                val destinationRow = y * width
                for (x in 0 until width) {
                    val offset = sourceRow + x * 4
                    val red = rgba.get(offset).toInt() and 0xFF
                    val green = rgba.get(offset + 1).toInt() and 0xFF
                    val blue = rgba.get(offset + 2).toInt() and 0xFF
                    val alpha = rgba.get(offset + 3).toInt() and 0xFF
                    pixels[destinationRow + x] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
                }
            }
            val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
            mainHandler.post { callback(Result.success(bitmap)) }
        } catch (error: OutOfMemoryError) {
            mainHandler.post { callback(Result.failure(IllegalStateException("Not enough memory for PNG export.", error))) }
        } catch (error: Exception) {
            mainHandler.post { callback(Result.failure(error)) }
        } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            if (depthBuffer != 0) GLES20.glDeleteRenderbuffers(1, intArrayOf(depthBuffer), 0)
            if (colorTexture != 0) GLES20.glDeleteTextures(1, intArrayOf(colorTexture), 0)
            if (framebuffer != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        }
    }

    /**
     * Uploads or refreshes the imported body texture on the GL renderer thread. Decoding happens
     * here too: the bytes were size- and dimension-bounded by the GLB preflight, so the one-time
     * decode stays bounded. Returns whether a texture is bound.
     */
    private fun uploadBodyTexture(): Boolean {
        if (bodyTextureStale) {
            if (bodyTexture != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(bodyTexture), 0)
                bodyTexture = 0
            }
            bodyTextureBitmap?.recycle()
            bodyTextureBitmap = bodyTextureBytes?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
            bodyTextureStale = false
        }
        if (bodyTextureBitmap == null) return false
        if (bodyTexture == 0) {
            val texture = IntArray(1)
            GLES20.glGenTextures(1, texture, 0)
            bodyTexture = texture[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bodyTexture)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bodyTextureBitmap, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
        return true
    }

    /**
     * Creates the external OES video texture and its SurfaceTexture on the GL renderer thread and
     * hands the caller a Surface for the player through the main thread. Call via
     * [MockupGLSurfaceView.startVideo], which queues this onto the GL thread.
     */
    fun startVideoInternal(onSurfaceReady: (Surface) -> Unit) {
        if (videoSurfaceTexture == null) {
            val texture = IntArray(1)
            GLES20.glGenTextures(1, texture, 0)
            videoTexture = texture[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexture)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
            val surfaceTexture = SurfaceTexture(videoTexture)
            surfaceTexture.setOnFrameAvailableListener(
                {
                    videoFrameReady = true
                    videoFrameCallback?.invoke()
                },
                mainHandler,
            )
            videoSurfaceTexture = surfaceTexture
        }
        videoActive = true
        videoHasFrame = false
        val surfaceTexture = videoSurfaceTexture ?: return
        mainHandler.post { onSurfaceReady(Surface(surfaceTexture)) }
    }

    /** Stops video preview and frees the GL-side resources; call via [MockupGLSurfaceView.stopVideo]. */
    fun stopVideoInternal() {
        releaseVideoResources(notifyUi = false)
    }

    private fun releaseVideoResources(notifyUi: Boolean) {
        val wasActive = videoActive
        videoActive = false
        videoFrameReady = false
        videoHasFrame = false
        videoSurfaceTexture?.release()
        videoSurfaceTexture = null
        if (videoTexture != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(videoTexture), 0)
            videoTexture = 0
        }
        if (notifyUi && wasActive) {
            mainHandler.post { onVideoDetached?.invoke() }
        }
    }

    private fun createScreenshotTexture() {
        val texture = IntArray(1)
        GLES20.glGenTextures(1, texture, 0)
        screenshotTexture = texture[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, screenshotTexture)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, screenshot, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    private fun drawScene(
        width: Int,
        height: Int,
        transparentBackground: Boolean,
        showFocusPlane: Boolean,
        allowVideoFrame: Boolean,
    ) {
        GLES20.glViewport(0, 0, width, height)
        val background = studioSettings.background
        GLES20.glClearColor(
            background.red,
            background.green,
            background.blue,
            if (transparentBackground) 0f else 1f,
        )
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        if (!transparentBackground && (background.isGradient || background.isScene)) {
            drawBackgroundGradient(background)
        }
        GLES20.glUseProgram(program)

        val model = FloatArray(16)
        val view = FloatArray(16)
        val projection = FloatArray(16)
        val viewModel = FloatArray(16)
        val mvp = FloatArray(16)
        Matrix.setIdentityM(model, 0)
        Matrix.rotateM(model, 0, camera.pitchDegrees, 1f, 0f, 0f)
        Matrix.rotateM(model, 0, camera.yawDegrees, 0f, 1f, 0f)
        Matrix.scaleM(model, 0, METERS_PER_WORLD_UNIT, METERS_PER_WORLD_UNIT, METERS_PER_WORLD_UNIT)
        val cameraDistanceMeters = camera.distance * METERS_PER_WORLD_UNIT
        Matrix.setLookAtM(
            view,
            0,
            0f,
            0f,
            cameraDistanceMeters,
            0f,
            0f,
            0f,
            0f,
            1f,
            0f,
        )
        Matrix.perspectiveM(projection, 0, 35f, width.toFloat() / height.coerceAtLeast(1), 0.01f, 10f)
        Matrix.multiplyMM(viewModel, 0, view, 0, model, 0)
        Matrix.multiplyMM(mvp, 0, projection, 0, viewModel, 0)

        val mvpLocation = GLES20.glGetUniformLocation(program, "uMvp")
        val modelLocation = GLES20.glGetUniformLocation(program, "uModel")
        val viewModelLocation = GLES20.glGetUniformLocation(program, "uViewModel")
        val colorLocation = GLES20.glGetUniformLocation(program, "uColor")
        val useTextureLocation = GLES20.glGetUniformLocation(program, "uUseTexture")
        val screenLocation = GLES20.glGetUniformLocation(program, "uScreen")
        val focusPlaneLocation = GLES20.glGetUniformLocation(program, "uFocusPlane")
        GLES20.glUniformMatrix4fv(mvpLocation, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(modelLocation, 1, false, model, 0)
        GLES20.glUniformMatrix4fv(viewModelLocation, 1, false, viewModel, 0)
        GLES20.glUniform3f(
            GLES20.glGetUniformLocation(program, "uLightDirection"),
            lightDirectionX(),
            lightDirectionY(),
            lightDirectionZ(),
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uLightIntensity"),
            studioSettings.lightIntensity,
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uFocusDistance"),
            studioSettings.focusDistanceMeters,
        )
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uBlurAmount"), studioSettings.blurAmount)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uBlurRange"), studioSettings.blurRange)
        GLES20.glUniform1f(focusPlaneLocation, 0f)
        GLES20.glUniform1f(screenLocation, 0f)
        bodyBuffers.forEachIndexed { index, buffer ->
            val textured = index < bodyMeshHasUvs.size && bodyMeshHasUvs[index] && uploadBodyTexture()
            if (textured) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bodyTexture)
                GLES20.glUniform1f(useTextureLocation, 1f)
                GLES20.glUniform4f(colorLocation, 1f, 1f, 1f, 1f)
            } else {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
                GLES20.glUniform1f(useTextureLocation, 0f)
                GLES20.glUniform4f(colorLocation, 0.10f, 0.15f, 0.22f, 1f)
            }
            drawMesh(buffer, bodyVertexCounts[index])
        }

        val videoDrawable = allowVideoFrame && videoActive && videoSurfaceTexture != null
        if (videoDrawable) {
            drawScreenWithVideoFrame(mvp, viewModel, model)
        } else {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, screenshotTexture)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)
            GLES20.glUniform1f(useTextureLocation, 1f)
            GLES20.glUniform1f(screenLocation, 1f)
            GLES20.glUniform4f(colorLocation, 1f, 1f, 1f, 1f)
            drawMesh(screenBuffer, screenData.size / FLOATS_PER_VERTEX)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }

        if (showFocusPlane) {
            drawFocusPlane(
                projection,
                mvpLocation,
                modelLocation,
                viewModelLocation,
                colorLocation,
                useTextureLocation,
                screenLocation,
                focusPlaneLocation,
            )
        }
    }

    /**
     * Draws the screen with the latest decoded video frame on the GL renderer thread. Consumes at
     * most one pending frame per draw; repeated draws keep showing the last frame.
     */
    private fun drawScreenWithVideoFrame(mvp: FloatArray, viewModel: FloatArray, model: FloatArray) {
        val surfaceTexture = videoSurfaceTexture ?: return
        if (videoFrameReady) {
            surfaceTexture.updateTexImage()
            surfaceTexture.getTransformMatrix(videoTransform)
            videoFrameReady = false
            videoHasFrame = true
        }
        if (!videoHasFrame) {
            // No frame decoded yet; keep the screenshot visible instead of a black screen.
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, screenshotTexture)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)
            GLES20.glUniform1f(
                GLES20.glGetUniformLocation(program, "uUseTexture"),
                1f,
            )
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uScreen"), 1f)
            GLES20.glUniform4f(GLES20.glGetUniformLocation(program, "uColor"), 1f, 1f, 1f, 1f)
            drawMesh(screenBuffer, screenData.size / FLOATS_PER_VERTEX)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            return
        }

        GLES20.glUseProgram(videoProgram)
        val mvpLocation = GLES20.glGetUniformLocation(videoProgram, "uMvp")
        val modelLocation = GLES20.glGetUniformLocation(videoProgram, "uModel")
        val viewModelLocation = GLES20.glGetUniformLocation(videoProgram, "uViewModel")
        val transformLocation = GLES20.glGetUniformLocation(videoProgram, "uVideoTransform")
        val focusDistanceLocation = GLES20.glGetUniformLocation(videoProgram, "uFocusDistance")
        val blurAmountLocation = GLES20.glGetUniformLocation(videoProgram, "uBlurAmount")
        val colorLocation = GLES20.glGetUniformLocation(videoProgram, "uColor")
        GLES20.glUniformMatrix4fv(mvpLocation, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(modelLocation, 1, false, model, 0)
        GLES20.glUniformMatrix4fv(viewModelLocation, 1, false, viewModel, 0)
        GLES20.glUniformMatrix4fv(transformLocation, 1, false, videoTransform, 0)
        GLES20.glUniform1f(focusDistanceLocation, studioSettings.focusDistanceMeters)
        GLES20.glUniform1f(blurAmountLocation, studioSettings.blurAmount)
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(videoProgram, "uBlurRange"),
            studioSettings.blurRange,
        )
        GLES20.glUniform4f(colorLocation, 1f, 1f, 1f, 1f)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(videoProgram, "uVideo"), 0)
        drawMesh(screenBuffer, screenData.size / FLOATS_PER_VERTEX)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        GLES20.glUseProgram(program)
    }

    private fun drawBackgroundGradient(background: BackgroundPreset) {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(backgroundProgram)
        val positionLocation = GLES20.glGetAttribLocation(backgroundProgram, "aPosition")
        backgroundBuffer.position(0)
        GLES20.glEnableVertexAttribArray(positionLocation)
        GLES20.glVertexAttribPointer(positionLocation, 2, GLES20.GL_FLOAT, false, 0, backgroundBuffer)
        GLES20.glUniform3f(
            GLES20.glGetUniformLocation(backgroundProgram, "uTopColor"),
            background.red,
            background.green,
            background.blue,
        )
        GLES20.glUniform3f(
            GLES20.glGetUniformLocation(backgroundProgram, "uBottomColor"),
            background.bottomRed,
            background.bottomGreen,
            background.bottomBlue,
        )
        GLES20.glUniform1i(
            GLES20.glGetUniformLocation(backgroundProgram, "uStyle"),
            if (background.isScene) 1 else 0,
        )
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(positionLocation)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun lightDirectionX(): Float {
        val azimuth = Math.toRadians(studioSettings.lightAzimuthDegrees.toDouble())
        val elevation = Math.toRadians(studioSettings.lightElevationDegrees.toDouble())
        return (sin(azimuth) * cos(elevation)).toFloat()
    }

    private fun lightDirectionY(): Float =
        sin(Math.toRadians(studioSettings.lightElevationDegrees.toDouble())).toFloat()

    private fun lightDirectionZ(): Float {
        val azimuth = Math.toRadians(studioSettings.lightAzimuthDegrees.toDouble())
        val elevation = Math.toRadians(studioSettings.lightElevationDegrees.toDouble())
        return (cos(azimuth) * cos(elevation)).toFloat()
    }

    private fun drawFocusPlane(
        projection: FloatArray,
        mvpLocation: Int,
        modelLocation: Int,
        viewModelLocation: Int,
        colorLocation: Int,
        useTextureLocation: Int,
        screenLocation: Int,
        focusPlaneLocation: Int,
    ) {
        val planeModel = FloatArray(16)
        val identity = FloatArray(16)
        val planeMvp = FloatArray(16)
        Matrix.setIdentityM(planeModel, 0)
        Matrix.translateM(planeModel, 0, 0f, 0f, -studioSettings.focusDistanceMeters)
        Matrix.setIdentityM(identity, 0)
        Matrix.multiplyMM(planeMvp, 0, projection, 0, planeModel, 0)
        GLES20.glUniformMatrix4fv(mvpLocation, 1, false, planeMvp, 0)
        GLES20.glUniformMatrix4fv(modelLocation, 1, false, identity, 0)
        GLES20.glUniformMatrix4fv(viewModelLocation, 1, false, identity, 0)
        GLES20.glUniform4f(colorLocation, 0.15f, 0.82f, 0.92f, 1f)
        GLES20.glUniform1f(useTextureLocation, 0f)
        GLES20.glUniform1f(screenLocation, 0f)
        GLES20.glUniform1f(focusPlaneLocation, 1f)
        drawMesh(focusPlaneBuffer, focusPlaneData.size / FLOATS_PER_VERTEX, GLES20.GL_LINES)
    }

    private fun drawMesh(buffer: FloatBuffer, vertexCount: Int, primitive: Int = GLES20.GL_TRIANGLES) {
        val positionLocation = GLES20.glGetAttribLocation(program, "aPosition")
        val normalLocation = GLES20.glGetAttribLocation(program, "aNormal")
        val uvLocation = GLES20.glGetAttribLocation(program, "aUv")
        buffer.position(0)
        GLES20.glEnableVertexAttribArray(positionLocation)
        GLES20.glVertexAttribPointer(positionLocation, 3, GLES20.GL_FLOAT, false, STRIDE_BYTES, buffer)
        buffer.position(3)
        GLES20.glEnableVertexAttribArray(normalLocation)
        GLES20.glVertexAttribPointer(normalLocation, 3, GLES20.GL_FLOAT, false, STRIDE_BYTES, buffer)
        buffer.position(6)
        GLES20.glEnableVertexAttribArray(uvLocation)
        GLES20.glVertexAttribPointer(uvLocation, 2, GLES20.GL_FLOAT, false, STRIDE_BYTES, buffer)
        buffer.position(0)
        GLES20.glDrawArrays(primitive, 0, vertexCount)
        GLES20.glDisableVertexAttribArray(positionLocation)
        GLES20.glDisableVertexAttribArray(normalLocation)
        GLES20.glDisableVertexAttribArray(uvLocation)
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vertex = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragment = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val handle = GLES20.glCreateProgram()
        GLES20.glAttachShader(handle, vertex)
        GLES20.glAttachShader(handle, fragment)
        GLES20.glLinkProgram(handle)
        val status = IntArray(1)
        GLES20.glGetProgramiv(handle, GLES20.GL_LINK_STATUS, status, 0)
        val log = GLES20.glGetProgramInfoLog(handle)
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        check(status[0] == GLES20.GL_TRUE) { "Could not link the preview renderer: $log" }
        return handle
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        val log = GLES20.glGetShaderInfoLog(shader)
        check(status[0] == GLES20.GL_TRUE) { "Could not compile the preview renderer: $log" }
        return shader
    }

    private fun floatBuffer(values: FloatArray): FloatBuffer = ByteBuffer
        .allocateDirect(values.size * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply { put(values); position(0) }

    private fun buildFocusPlaneMesh(): FloatArray {
        val halfWidth = 0.05f
        val halfHeight = 0.09f
        val points = listOf(
            -halfWidth to -halfHeight, halfWidth to -halfHeight,
            halfWidth to -halfHeight, halfWidth to halfHeight,
            halfWidth to halfHeight, -halfWidth to halfHeight,
            -halfWidth to halfHeight, -halfWidth to -halfHeight,
            -halfWidth to 0f, halfWidth to 0f,
            0f to -halfHeight, 0f to halfHeight,
        )
        val vertices = ArrayList<Float>(points.size * FLOATS_PER_VERTEX)
        points.forEach { (x, y) ->
            vertices += x
            vertices += y
            vertices += 0f
            vertices += 0f
            vertices += 0f
            vertices += 1f
            vertices += 0f
            vertices += 0f
        }
        return vertices.toFloatArray()
    }

    private companion object {
        const val FLOATS_PER_VERTEX = 8
        const val STRIDE_BYTES = FLOATS_PER_VERTEX * Float.SIZE_BYTES
        const val METERS_PER_WORLD_UNIT = 0.1f

        const val BACKGROUND_VERTEX_SHADER = """
            attribute vec2 aPosition;
            varying float vFactor;
            varying vec2 vUv;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vFactor = aPosition.y * 0.5 + 0.5;
                vUv = aPosition * 0.5 + 0.5;
            }
        """

        const val BACKGROUND_FRAGMENT_SHADER = """
            precision mediump float;
            uniform vec3 uTopColor;
            uniform vec3 uBottomColor;
            uniform int uStyle;
            varying float vFactor;
            varying vec2 vUv;
            void main() {
                vec3 vertical = mix(uBottomColor, uTopColor, vFactor);
                vec2 offset = (vUv - vec2(0.5, 0.55)) * vec2(1.0, 0.78);
                float radius = clamp(length(offset) * 2.1, 0.0, 1.0);
                vec3 scene = mix(uTopColor, uBottomColor, radius);
                gl_FragColor = vec4(mix(vertical, scene, float(uStyle)), 1.0);
            }
        """

        const val VERTEX_SHADER = """
            uniform mat4 uMvp;
            uniform mat4 uModel;
            uniform mat4 uViewModel;
            attribute vec3 aPosition;
            attribute vec3 aNormal;
            attribute vec2 aUv;
            varying vec3 vNormal;
            varying vec2 vUv;
            varying float vViewDepth;
            void main() {
                vec4 position = vec4(aPosition, 1.0);
                gl_Position = uMvp * position;
                vNormal = mat3(uModel) * aNormal;
                vUv = aUv;
                vViewDepth = -(uViewModel * position).z;
            }
        """

        const val VIDEO_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES uVideo;
            uniform mat4 uVideoTransform;
            uniform vec4 uColor;
            uniform float uFocusDistance;
            uniform float uBlurAmount;
            uniform float uBlurRange;
            varying vec3 vNormal;
            varying vec2 vUv;
            varying float vViewDepth;
            void main() {
                vec2 p = abs(vUv * 2.0 - 1.0);
                float cornerRadius = 0.12;
                vec2 q = p - vec2(1.0 - cornerRadius);
                float outside = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - cornerRadius;
                if (outside > 0.0) discard;
                vec2 uv = (uVideoTransform * vec4(vUv, 0.0, 1.0)).xy;
                vec3 baseColor = texture2D(uVideo, uv).rgb;
                float blurRadius = clamp(abs(vViewDepth - uFocusDistance) / max(uBlurRange, 0.001) * uBlurAmount, 0.0, 0.045);
                if (blurRadius > 0.0005) {
                    vec2 dx = vec2(blurRadius, 0.0);
                    vec2 dy = vec2(0.0, blurRadius);
                    baseColor = (baseColor * 4.0
                        + texture2D(uVideo, uv + dx).rgb
                        + texture2D(uVideo, uv - dx).rgb
                        + texture2D(uVideo, uv + dy).rgb
                        + texture2D(uVideo, uv - dy).rgb
                        + texture2D(uVideo, uv + dx + dy).rgb
                        + texture2D(uVideo, uv + dx - dy).rgb
                        + texture2D(uVideo, uv - dx + dy).rgb
                        + texture2D(uVideo, uv - dx - dy).rgb) / 12.0;
                }
                gl_FragColor = vec4(baseColor, uColor.a);
            }
        """

        const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform vec4 uColor;
            uniform sampler2D uTexture;
            uniform vec3 uLightDirection;
            uniform float uLightIntensity;
            uniform float uUseTexture;
            uniform float uScreen;
            uniform float uFocusDistance;
            uniform float uBlurAmount;
            uniform float uBlurRange;
            uniform float uFocusPlane;
            varying vec3 vNormal;
            varying vec2 vUv;
            varying float vViewDepth;
            void main() {
                if (uFocusPlane > 0.5) {
                    gl_FragColor = uColor;
                } else {
                    if (uScreen > 0.5) {
                        vec2 p = abs(vUv * 2.0 - 1.0);
                        float cornerRadius = 0.12;
                        vec2 q = p - vec2(1.0 - cornerRadius);
                        float outside = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - cornerRadius;
                        if (outside > 0.0) discard;
                    }
                    vec3 baseColor = uColor.rgb;
                    if (uUseTexture > 0.5) {
                        float blurRadius = clamp(abs(vViewDepth - uFocusDistance) / max(uBlurRange, 0.001) * uBlurAmount, 0.0, 0.045);
                        baseColor = texture2D(uTexture, vUv).rgb;
                        if (blurRadius > 0.0005) {
                            vec2 dx = vec2(blurRadius, 0.0);
                            vec2 dy = vec2(0.0, blurRadius);
                            baseColor = (baseColor * 4.0
                                + texture2D(uTexture, vUv + dx).rgb
                                + texture2D(uTexture, vUv - dx).rgb
                                + texture2D(uTexture, vUv + dy).rgb
                                + texture2D(uTexture, vUv - dy).rgb
                                + texture2D(uTexture, vUv + dx + dy).rgb
                                + texture2D(uTexture, vUv + dx - dy).rgb
                                + texture2D(uTexture, vUv - dx + dy).rgb
                                + texture2D(uTexture, vUv - dx - dy).rgb) / 12.0;
                        }
                    }
                    float surfaceLight = clamp(
                        0.28 + uLightIntensity * max(dot(normalize(vNormal), normalize(uLightDirection)), 0.0),
                        0.08,
                        1.5
                    );
                    float light = mix(surfaceLight, 1.0, uUseTexture);
                    gl_FragColor = vec4(baseColor * light, uColor.a);
                }
            }
        """
    }
}
