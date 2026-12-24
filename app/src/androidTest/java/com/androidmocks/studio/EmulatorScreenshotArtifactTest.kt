package com.androidmocks.studio

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.studio.render.MockupGLSurfaceView
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class EmulatorScreenshotArtifactTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun capturesSyntheticFixtureScreenForCiArtifact() {
        composeRule.onNodeWithText("AndroidMocks").assertIsDisplayed()
        composeRule.onNodeWithText("SYNTHETIC UV FIXTURE · A / B / C / D").assertIsDisplayed()
        composeRule.waitForIdle()
        saveEmulatorScreenshotForCi()
    }

    private fun saveEmulatorScreenshotForCi() {
        composeRule.waitUntil(10_000) {
            val view = composeRule.activity.findViewById<MockupGLSurfaceView>(R.id.mockup_preview)
            view != null && view.isShown && view.width > 0 && view.height > 0
        }
        val view = composeRule.activity.findViewById<MockupGLSurfaceView>(R.id.mockup_preview)
            ?: error("Mockup preview was unavailable for the CI screenshot")
        val renderLatch = CountDownLatch(1)
        val renderFailure = AtomicReference<Throwable?>(null)
        composeRule.activity.runOnUiThread {
            view.renderPng(64, 64) { result ->
                result.fold(
                    onSuccess = { it.recycle() },
                    onFailure = { renderFailure.set(it) },
                )
                renderLatch.countDown()
            }
        }
        assertTrue("Preview did not render before CI screenshot capture", renderLatch.await(30, TimeUnit.SECONDS))
        renderFailure.get()?.let { throw AssertionError("Preview render failed before CI screenshot: ${it.message}") }

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val screenshot = instrumentation.uiAutomation.takeScreenshot()
            ?: error("Emulator screenshot capture returned no bitmap")
        val artifact = File(instrumentation.targetContext.filesDir, "ci-artifacts/androidmocks-emulator.png")
        try {
            assertTrue("Captured emulator screenshot width is too small", screenshot.width >= 320)
            assertTrue("Captured emulator screenshot height is too small", screenshot.height >= 480)
            val directory = artifact.parentFile ?: error("CI screenshot artifact directory is unavailable")
            check(directory.mkdirs() || directory.isDirectory) { "Could not create CI screenshot artifact directory" }
            artifact.outputStream().use { output ->
                check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    "Emulator screenshot PNG encoding failed"
                }
            }
            check(artifact.length() > 0) { "Emulator screenshot artifact is empty" }
        } finally {
            screenshot.recycle()
        }
    }
}
