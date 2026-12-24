package com.androidmocks.studio

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.androidmocks.studio.media.SharedImageIntent
import com.androidmocks.studio.render.MockupGLSurfaceView
import com.androidmocks.studio.ui.MockupStudioScreen

class MainActivity : ComponentActivity() {
    private var sceneView: MockupGLSurfaceView? = null
    private var sharedImageUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sharedImageUri = SharedImageIntent.extract(intent, contentResolver)
        setContent {
            AndroidMocksTheme {
                MockupStudioScreen(
                    onSurfaceReady = { sceneView = it },
                    sharedImageUri = sharedImageUri,
                    onSharedImageHandled = { sharedImageUri = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        sharedImageUri = SharedImageIntent.extract(intent, contentResolver)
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
