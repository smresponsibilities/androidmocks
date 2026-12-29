package com.androidmocks.app

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import androidx.annotation.RequiresApi

/** Debug fixture only: a second visible task exercising real Android multi-resume. */
class ShareAdjacentProbeActivity : Activity() {
    internal lateinit var probe:Button
        private set
    internal var resumedForTest=false
        private set
    internal var topResumedForTest=false
        private set
    internal var probeClicks=0
        private set

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val root=FrameLayout(this)
        probe=Button(this).apply {
            text=getString(R.string.fixture_title)
            setOnClickListener { probeClicks++ }
        }
        root.addView(probe,FrameLayout.LayoutParams(168,72,Gravity.CENTER))
        setContentView(root)
    }

    override fun onResume() { super.onResume(); resumedForTest=true }
    override fun onPause() { resumedForTest=false; topResumedForTest=false; super.onPause() }
    @RequiresApi(Build.VERSION_CODES.Q)
    override fun onTopResumedActivityChanged(isTopResumedActivity:Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        topResumedForTest=isTopResumedActivity
    }
}
