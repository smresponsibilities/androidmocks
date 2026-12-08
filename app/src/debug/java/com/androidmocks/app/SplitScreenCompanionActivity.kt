package com.androidmocks.app

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

/** Debug-only second task for exercising the platform's actual split-screen lifecycle. */
class SplitScreenCompanionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { setText(R.string.split_screen_test_companion) })
    }
}
