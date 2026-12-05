package com.androidmocks.app

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.androidmocks.model.StudioDevice
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class StudioIntegrationTest {
    private fun frame(scenario: ActivityScenario<MainActivity>, after: Long): Long {
        val end = SystemClock.elapsedRealtime() + 15000
        while (SystemClock.elapsedRealtime() < end) {
            val latch = CountDownLatch(1)
            val valid = AtomicBoolean(false)
            var count = 0L
            scenario.onActivity { activity ->
                val view = activity.studioViewport
                if (view == null || !view.holder.surface.isValid || view.submittedFrameCount <= after) {
                    latch.countDown()
                } else {
                    count = view.submittedFrameCount
                    val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
                    PixelCopy.request(view, bitmap, { code ->
                        try {
                            if (code == PixelCopy.SUCCESS) {
                                val groups = IntArray(4)
                                val pixels = IntArray(256*256)
                                bitmap.getPixels(pixels,0,256,0,0,256,256)
                                for (p in pixels) {
                                    val r=Color.red(p); val g=Color.green(p); val b=Color.blue(p)
                                    when {
                                        r>60 && 100*r>135*g && 100*r>135*b -> groups[0]++
                                        g>60 && 100*g>135*r && 100*g>135*b -> groups[1]++
                                        b>60 && 100*b>135*r && 100*b>135*g -> groups[2]++
                                        minOf(r,g)>80 && 100*minOf(r,g)>145*b && 100*maxOf(r,g)<145*minOf(r,g) -> groups[3]++
                                    }
                                }
                                valid.set(groups.all { it > 30 })
                            }
                        } finally { bitmap.recycle(); latch.countDown() }
                    }, Handler(Looper.getMainLooper()))
                }
            }
            assertTrue(latch.await(3, TimeUnit.SECONDS))
            if (valid.get()) return count
            SystemClock.sleep(100)
        }
        throw AssertionError("Studio device did not render")
    }

    @Test fun launchSwitchZoomUndoWithoutRecreatingEngine() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var count = frame(scenario,0)
            lateinit var viewport: FixtureViewport
            scenario.onActivity { viewport = requireNotNull(it.studioViewport) }
            for (device in listOf(StudioDevice.TABLET, StudioDevice.SLAB, StudioDevice.PHONE)) {
                scenario.onActivity { it.selectDevice(device) }
                count = frame(scenario,count)
                scenario.onActivity {
                    assertSame(viewport,it.studioViewport)
                    assertEquals(1,viewport.engineOpenCount)
                }
            }
            scenario.onActivity { it.zoom(0.85) }
            count = frame(scenario,count)
            scenario.onActivity { it.undo() }
            count = frame(scenario,count)
            scenario.onActivity { it.redo() }
            frame(scenario,count)
            scenario.onActivity { assertEquals(1,viewport.engineOpenCount) }
        }
    }
}
