package com.androidmocks.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.view.MotionEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.androidmocks.studio.render.MockupGLSurfaceView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class MockupStudioSmokeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun appLaunchesWithImportExportAndUvFixture() {
        composeRule.onNodeWithText("AndroidMocks").assertIsDisplayed()
        composeRule.onNodeWithText("Import screenshot").assertIsDisplayed()
        composeRule.onNodeWithText("Export 1080p PNG").assertIsDisplayed()
        composeRule.onNodeWithText("SYNTHETIC UV FIXTURE · A / B / C / D").assertIsDisplayed()
    }

    @Test
    fun deviceLibraryAndAnglePresetsAreAvailable() {
        composeRule.onNodeWithText("Phone").performClick()
        composeRule.onNodeWithText("DEVICE").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Compact slab").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Soft corner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Tall frame").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Import device (GLB + manifest)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Pose").performClick()
        composeRule.onNodeWithText("Hero").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Tabletop").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun projectSelectionSurvivesActivityRecreation() {
        composeRule.onNodeWithText("Phone").performClick()
        composeRule.onNodeWithText("Tall frame").performScrollTo().performClick()
        composeRule.onNodeWithText("75 × 174 × 9 mm").performScrollTo().assertIsDisplayed()

        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Phone").performClick()
        composeRule.onNodeWithText("75 × 174 × 9 mm").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun importedDeviceSurvivesRecreationWithValidationAndRemoval() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store = com.androidmocks.studio.data.LocalDeviceStore(
            java.io.File(context.filesDir, "devices"),
        )
        val glb = syntheticDeviceGlb()
        val imported = store.persist(syntheticManifestJson(glb), java.io.ByteArrayInputStream(glb))
        try {
            composeRule.activityRule.scenario.recreate()
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Phone").performClick()
            composeRule.onNodeWithText("Generic device").performScrollTo().performClick()
            composeRule.onNodeWithText("Imported device · 80 × 160 × 10 mm")
                .performScrollTo()
                .assertIsDisplayed()
            composeRule.onNodeWithText("Remove imported device").performScrollTo().assertIsDisplayed()
        } finally {
            store.delete(imported.id)
        }
    }

    @Test
    fun exportFramesAreAvailableForSocialOutput() {
        composeRule.onNodeWithText("Export").performClick()
        composeRule.onNodeWithText("EXPORT FRAME").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1:1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("16:9").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("9:16").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Export project").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Import project").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Import recording").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun motionAndTimelineControlsAreAvailableWithManualFallback() {
        composeRule.onNodeWithText("Motion").performClick()
        composeRule.onNodeWithText("Motion posing").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Recenter motion").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("CAMERA TIMELINE").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Set keyframe").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Record motion").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun draggingOnPreviewOrbitsTheCamera() {
        composeRule.waitUntil(10_000) {
            composeRule.activity.findViewById<MockupGLSurfaceView>(R.id.mockup_preview) != null
        }
        composeRule.waitForIdle()
        val view = composeRule.activity.findViewById<MockupGLSurfaceView>(R.id.mockup_preview)
        composeRule.activity.runOnUiThread {
            val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 100f, 100f, 0)
            val move = MotionEvent.obtain(0L, 16L, MotionEvent.ACTION_MOVE, 200f, 100f, 0)
            val up = MotionEvent.obtain(0L, 32L, MotionEvent.ACTION_UP, 200f, 100f, 0)
            try {
                view.dispatchTouchEvent(down)
                view.dispatchTouchEvent(move)
                view.dispatchTouchEvent(up)
            } finally {
                down.recycle()
                move.recycle()
                up.recycle()
            }
        }

        composeRule.onNodeWithText("Pose").performClick()
        composeRule.onNodeWithText("57°").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Reset view").performClick()
        composeRule.onNodeWithText("22°").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun liveRendererReadsBack1080pBitmap() {
        composeRule.waitUntil(10_000) {
            composeRule.activity.findViewById<MockupGLSurfaceView>(R.id.mockup_preview) != null
        }
        val view = composeRule.activity.findViewById<MockupGLSurfaceView>(R.id.mockup_preview)
        val latch = CountDownLatch(1)
        val rendered = AtomicReference<Bitmap?>(null)
        val failure = AtomicReference<Throwable?>(null)
        composeRule.activity.runOnUiThread {
            view.renderPng(1080, 1920) { result ->
                result.fold(
                    onSuccess = { rendered.set(it) },
                    onFailure = { failure.set(it) },
                )
                latch.countDown()
            }
        }

        assertTrue("OpenGL readback did not finish within 30 seconds", latch.await(30, TimeUnit.SECONDS))
        failure.get()?.let { throw AssertionError("OpenGL export failed: ${it.message}") }
        val bitmap = rendered.get() ?: error("Renderer returned no PNG bitmap")
        try {
            assertEquals(1080, bitmap.width)
            assertEquals(1920, bitmap.height)
            assertFixtureColorsKeepTheirScreenOrientation(bitmap)
            val encoded = ByteArrayOutputStream()
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, encoded))
            val decoded = BitmapFactory.decodeByteArray(encoded.toByteArray(), 0, encoded.size())
                ?: error("PNG readback could not be decoded")
            try {
                assertEquals(1080, decoded.width)
                assertEquals(1920, decoded.height)
            } finally {
                decoded.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun rendererResumesAfterActivityPause() {
        composeRule.waitUntil(10_000) {
            composeRule.activity.findViewById<MockupGLSurfaceView>(R.id.mockup_preview) != null
        }
        val view = composeRule.activity.findViewById<MockupGLSurfaceView>(R.id.mockup_preview)

        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

        val latch = CountDownLatch(1)
        val rendered = AtomicReference<Bitmap?>(null)
        val failure = AtomicReference<Throwable?>(null)
        composeRule.activity.runOnUiThread {
            view.renderPng(64, 64) { result ->
                result.fold(
                    onSuccess = { rendered.set(it) },
                    onFailure = { failure.set(it) },
                )
                latch.countDown()
            }
        }

        assertTrue("Renderer did not recover after lifecycle resume", latch.await(30, TimeUnit.SECONDS))
        failure.get()?.let { throw AssertionError("Post-resume render failed: ${it.message}") }
        rendered.get()?.recycle() ?: error("Renderer returned no bitmap after lifecycle resume")
    }

    /** Minimal valid GLB with body/screen nodes matching the manifest dimensions in meters. */
    private fun syntheticDeviceGlb(): ByteArray {
        val json = """
            {"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0,1]}],
             "nodes":[{"name":"body","mesh":0},{"name":"screen","mesh":1}],
             "meshes":[
               {"primitives":[{"attributes":{"POSITION":0},"indices":1}]},
               {"primitives":[{"attributes":{"POSITION":2,"TEXCOORD_0":3},"indices":4}]}
             ],
             "buffers":[{"byteLength":260}],
             "bufferViews":[
               {"buffer":0,"byteOffset":0,"byteLength":96},
               {"buffer":0,"byteOffset":96,"byteLength":72},
               {"buffer":0,"byteOffset":168,"byteLength":48},
               {"buffer":0,"byteOffset":216,"byteLength":32},
               {"buffer":0,"byteOffset":248,"byteLength":12}
             ],
             "accessors":[
               {"bufferView":0,"componentType":5126,"count":8,"type":"VEC3"},
               {"bufferView":1,"componentType":5123,"count":36,"type":"SCALAR"},
               {"bufferView":2,"componentType":5126,"count":4,"type":"VEC3"},
               {"bufferView":3,"componentType":5126,"count":4,"type":"VEC2"},
               {"bufferView":4,"componentType":5123,"count":6,"type":"SCALAR"}
             ]}
        """
        val payload = java.nio.ByteBuffer.allocate(260).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        floatArrayOf(
            -0.04f, -0.08f, -0.005f,
            0.04f, -0.08f, -0.005f,
            0.04f, 0.08f, -0.005f,
            -0.04f, 0.08f, -0.005f,
            -0.04f, -0.08f, 0.005f,
            0.04f, -0.08f, 0.005f,
            0.04f, 0.08f, 0.005f,
            -0.04f, 0.08f, 0.005f,
        ).forEach { payload.putFloat(it) }
        intArrayOf(
            0, 1, 2, 0, 2, 3, 4, 6, 5, 4, 7, 6,
            0, 4, 5, 0, 5, 1, 1, 5, 6, 1, 6, 2,
            2, 6, 7, 2, 7, 3, 3, 7, 4, 3, 4, 0,
        ).forEach { payload.putShort(it.toShort()) }
        floatArrayOf(
            -0.03f, -0.07f, 0.005f,
            0.03f, -0.07f, 0.005f,
            0.03f, 0.07f, 0.005f,
            -0.03f, 0.07f, 0.005f,
        ).forEach { payload.putFloat(it) }
        floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f).forEach { payload.putFloat(it) }
        intArrayOf(0, 1, 2, 0, 2, 3).forEach { payload.putShort(it.toShort()) }
        val binary = payload.array()
        val jsonBytes = json.toByteArray()
        val jsonLength = (jsonBytes.size + 3) and 3.inv()
        val binaryLength = (binary.size + 3) and 3.inv()
        val totalLength = 12 + 8 + jsonLength + 8 + binaryLength
        return java.nio.ByteBuffer.allocate(totalLength).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0x46546C67)
            putInt(2)
            putInt(totalLength)
            putInt(jsonLength)
            putInt(0x4E4F534A)
            put(jsonBytes)
            repeat(jsonLength - jsonBytes.size) { put(0x20.toByte()) }
            putInt(binaryLength)
            putInt(0x004E4942)
            put(binary)
            repeat(binaryLength - binary.size) { put(0.toByte()) }
        }.array()
    }

    private fun syntheticManifestJson(bytes: ByteArray): String {
        val sha256 = java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
        return """
            {"schemaVersion":1,"id":"user-generic-device","displayName":"Generic device",
             "sha256":"$sha256","dimensionsMeters":{"width":0.08,"height":0.16,"depth":0.01},
             "screenAspect":${0.06f / 0.14f}}
        """
    }

    private fun assertFixtureColorsKeepTheirScreenOrientation(bitmap: Bitmap) {
        val expected = intArrayOf(0xFFDB6A52.toInt(), 0xFF326D9A.toInt(), 0xFF347A68.toInt(), 0xFF7352A0.toInt())
        val counts = LongArray(expected.size)
        val sumX = LongArray(expected.size)
        val sumY = LongArray(expected.size)
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                val pixel = pixels[y * bitmap.width + x]
                val color = expected.indexOfFirst { target ->
                    kotlin.math.abs(Color.red(pixel) - Color.red(target)) <= 18 &&
                        kotlin.math.abs(Color.green(pixel) - Color.green(target)) <= 18 &&
                        kotlin.math.abs(Color.blue(pixel) - Color.blue(target)) <= 18
                }
                if (color >= 0) {
                    counts[color]++
                    sumX[color] += x
                    sumY[color] += y
                }
            }
        }
        assertTrue("UV fixture colors were not rendered", counts.all { it > 100 })
        assertTrue("UV fixture is horizontally flipped", sumX[0] / counts[0] < sumX[1] / counts[1])
        assertTrue("UV fixture is horizontally flipped", sumX[2] / counts[2] < sumX[3] / counts[3])
        assertTrue("UV fixture is vertically flipped", sumY[0] / counts[0] < sumY[2] / counts[2])
        assertTrue("UV fixture is vertically flipped", sumY[1] / counts[1] < sumY[3] / counts[3])
    }
}
