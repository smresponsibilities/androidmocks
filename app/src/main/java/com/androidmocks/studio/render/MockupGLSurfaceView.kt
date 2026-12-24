package com.androidmocks.studio.render

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLSurfaceView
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

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        preserveEGLContextOnPause = true
        setRenderer(sceneRenderer)
        renderMode = RENDERMODE_WHEN_DIRTY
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
