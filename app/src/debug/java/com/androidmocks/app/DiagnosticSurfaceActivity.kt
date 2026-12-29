package com.androidmocks.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Debug-only matched window and SurfaceView control. No Filament calls. */
class DiagnosticSurfaceActivity : Activity() {
    internal lateinit var diagnosticSurface: SurfaceView
        private set
    internal var framePosted = false
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
        }
        column.addView(TextView(this).apply { setText(R.string.fixture_title) })
        column.addView(TextView(this).apply { setText(R.string.fixture_ready) })
        column.addView(TextView(this).apply { setText(R.string.fixture_help) })
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (label in listOf(R.string.fixture_zoom_in, R.string.fixture_zoom_out, R.string.fixture_reset)) {
            controls.addView(Button(this).apply { setText(label) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        column.addView(controls)
        diagnosticSurface = SurfaceView(this).apply {
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) { framePosted = false }
                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                    // Stage probe owns the buffer producer; never connect Canvas in that mode.
                    if (intent.getBooleanExtra("native-stage-no-canvas", false)) return
                    val canvas = holder.lockCanvas() ?: return
                    try {
                        canvas.drawColor(Color.rgb(26, 31, 41))
                    } finally {
                        holder.unlockCanvasAndPost(canvas)
                    }
                    framePosted = true
                }
                override fun surfaceDestroyed(holder: SurfaceHolder) { framePosted = false }
            })
        }
        column.addView(diagnosticSurface, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(column)
    }
}
