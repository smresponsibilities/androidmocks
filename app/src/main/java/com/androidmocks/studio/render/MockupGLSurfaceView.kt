package com.androidmocks.studio.render

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import com.androidmocks.studio.device.DeviceDefinition
import com.androidmocks.studio.device.DeviceLibrary
import com.androidmocks.studio.model.CameraState
import com.androidmocks.studio.model.StudioSettings

/**
 * Dispatches scene mutations to the GL thread. Screenshot bitmaps are retained as immutable render
 * inputs; callers must not mutate or recycle them while this view may still render.
 */
class MockupGLSurfaceView(
    context: Context,
    initialScreenshot: Bitmap,
    initialDevice: DeviceDefinition = DeviceLibrary.defaultDevice(),
) : GLSurfaceView(context) {
    private val sceneRenderer = PhoneSceneRenderer(initialScreenshot, initialDevice)
    private var cameraGestureListener: ((Float, Float, Float) -> Unit)? = null
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                cameraGestureListener?.invoke(0f, 0f, detector.scaleFactor)
                return true
            }
        },
    )

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        preserveEGLContextOnPause = true
        setRenderer(sceneRenderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        sceneRenderer.videoFrameCallback = { requestRender() }
    }

    fun setOnCameraGestureListener(listener: (dx: Float, dy: Float, scale: Float) -> Unit) {
        cameraGestureListener = listener
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                lastTouchX = event.x
                lastTouchY = event.y
            }
            MotionEvent.ACTION_MOVE -> if (!scaleDetector.isInProgress) {
                val pointerIndex = event.findPointerIndex(activePointerId)
                if (pointerIndex >= 0) {
                    val x = event.getX(pointerIndex)
                    val y = event.getY(pointerIndex)
                    val dx = x - lastTouchX
                    val dy = y - lastTouchY
                    lastTouchX = x
                    lastTouchY = y
                    if (dx != 0f || dy != 0f) cameraGestureListener?.invoke(dx, dy, 1f)
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                if (event.getPointerId(pointerIndex) == activePointerId) {
                    val newPointerIndex = if (pointerIndex == 0) 1 else 0
                    if (newPointerIndex < event.pointerCount) {
                        activePointerId = event.getPointerId(newPointerIndex)
                        lastTouchX = event.getX(newPointerIndex)
                        lastTouchY = event.getY(newPointerIndex)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> activePointerId = MotionEvent.INVALID_POINTER_ID
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    fun setCamera(state: CameraState) {
        queueEvent {
            sceneRenderer.setCamera(state)
            requestRender()
        }
    }

    fun setScreenshot(bitmap: Bitmap) {
        queueEvent {
            sceneRenderer.setScreenshot(bitmap)
            requestRender()
        }
    }

    fun setStudioSettings(settings: StudioSettings) {
        queueEvent {
            sceneRenderer.setStudioSettings(settings)
            requestRender()
        }
    }

    fun setDevice(device: DeviceDefinition) {
        queueEvent {
            sceneRenderer.setDevice(device)
            requestRender()
        }
    }

    /**
     * Starts video preview on the device screen. The callback delivers a Surface on the main
     * thread; the caller owns the player and must stop it via [stopVideo].
     */
    fun startVideo(onSurfaceReady: (Surface) -> Unit) {
        queueEvent { sceneRenderer.startVideoInternal(onSurfaceReady) }
    }

    fun stopVideo() {
        queueEvent { sceneRenderer.stopVideoInternal() }
    }

    fun setOnVideoDetached(listener: (() -> Unit)?) {
        sceneRenderer.onVideoDetached = listener
    }

    fun renderPng(
        width: Int,
        height: Int,
        transparentBackground: Boolean = false,
        showFocusPlane: Boolean = false,
        callback: (Result<Bitmap>) -> Unit,
    ) {
        queueEvent {
            sceneRenderer.renderPng(width, height, transparentBackground, showFocusPlane, callback)
        }
    }
}
