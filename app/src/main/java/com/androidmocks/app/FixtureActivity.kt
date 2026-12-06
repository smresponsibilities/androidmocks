package com.androidmocks.app

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Isolated experimental viewport; not exported or required for startup. */
class FixtureActivity : Activity() {
    private lateinit var viewport: FixtureViewport

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
        }
        val title = TextView(this).apply { setText(R.string.fixture_title) }
        val status = TextView(this).apply {
            setText(R.string.fixture_waiting)
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val help = TextView(this).apply { setText(R.string.fixture_help) }
        viewport = FixtureViewport(this).apply {
            statusListener = { status.setText(it) }
            restorePose(savedInstanceState?.getDoubleArray(POSE_KEY))
        }
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun control(label: Int, action: () -> Unit) {
            controls.addView(Button(this).apply {
                setText(label)
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        control(R.string.fixture_zoom_in) { viewport.zoom(0.85) }
        control(R.string.fixture_zoom_out) { viewport.zoom(1.18) }
        control(R.string.fixture_reset) { viewport.reset() }
        column.addView(title)
        column.addView(status)
        column.addView(help)
        column.addView(controls)
        column.addView(viewport, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(column)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putDoubleArray(POSE_KEY, viewport.pose.savedValues())
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        viewport.setActive(true)
    }

    override fun onStop() {
        viewport.setActive(false)
        super.onStop()
    }

    override fun onDestroy() {
        viewport.dispose()
        super.onDestroy()
    }

    private companion object { const val POSE_KEY = "fixture.camera.pose.v1" }
}
