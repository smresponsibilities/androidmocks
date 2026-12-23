package com.androidmocks.studio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.androidmocks.studio.render.MockupGLSurfaceView
import com.androidmocks.studio.ui.MockupStudioScreen

class MainActivity : ComponentActivity() {
    private var sceneView: MockupGLSurfaceView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AndroidMocksTheme {
                MockupStudioScreen(onSurfaceReady = { sceneView = it })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        sceneView?.onResume()
    }

    override fun onPause() {
        sceneView?.onPause()
        super.onPause()
    }
}
