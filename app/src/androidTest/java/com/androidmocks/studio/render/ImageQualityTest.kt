package com.androidmocks.studio.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.androidmocks.studio.MainActivity
import com.androidmocks.studio.R
import com.androidmocks.studio.device.DeviceLibrary
import com.androidmocks.studio.model.BackgroundPreset
import com.androidmocks.studio.model.CameraState
import com.androidmocks.studio.model.StudioSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.tan

@RunWith(AndroidJUnit4::class)
class ImageQualityTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun controlsExposeLightingPresetsFocusAndTransparency() {
        composeRule.onNodeWithText("FOCUS PLANE · 0.38 m").assertIsDisplayed()
        composeRule.onNodeWithText("Look").performClick()
        composeRule.onNodeWithText("LIGHTING").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Light intensity").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("BACKGROUND").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Soft white").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Midnight").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Aurora").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("DEPTH OF FIELD").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Focus distance").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Export").performClick()
        composeRule.onNodeWithText("Transparent PNG").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun transparentPngKeepsClearBackgroundAndOpaqueDevice() {
        val view = sceneView()
        val bitmap = render(view, 320, 568, transparentBackground = true)
        try {
            assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)))
            assertEquals(255, Color.alpha(bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)))

            val encoded = ByteArrayOutputStream()
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, encoded))
            val decoded = BitmapFactory.decodeByteArray(encoded.toByteArray(), 0, encoded.size())
                ?: error("Transparent PNG could not be decoded")
            try {
                assertEquals(0, Color.alpha(decoded.getPixel(0, 0)))
                assertEquals(255, Color.alpha(decoded.getPixel(decoded.width / 2, decoded.height / 2)))
            } finally {
                decoded.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun focusPlaneIsVisibleInTheRenderedPreview() {
        val bitmap = render(sceneView(), 320, 568, showFocusPlane = true)
        try {
            var cyanPixels = 0
            for (y in 0 until bitmap.height) {
                for (x in 0 until bitmap.width) {
                    val color = bitmap.getPixel(x, y)
                    if (abs(Color.red(color) - 38) <= 2 &&
                        abs(Color.green(color) - 209) <= 2 &&
                        abs(Color.blue(color) - 235) <= 2
                    ) {
                        cyanPixels++
                    }
                }
            }
            assertTrue("Focus plane outline was not rendered", cyanPixels > 20)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun syntheticColorChartStaysWithinThreeLevelsAcrossLightingChanges() {
        val view = sceneView()
        val chart = SyntheticColorChart.create()
        view.setCamera(CameraState.DEFAULT.withYaw(0f).withPitch(0f))
        view.setScreenshot(chart)
        view.setStudioSettings(
            StudioSettings.DEFAULT.copy(
                lightIntensity = StudioSettings.MIN_LIGHT_INTENSITY,
                focusDistanceMeters = StudioSettings.DEFAULT_FOCUS_DISTANCE_METERS,
                blurAmount = 0f,
            ),
        )
        val dim = render(view, 540, 960)
        view.setStudioSettings(
            StudioSettings.DEFAULT.copy(
                background = BackgroundPreset.SOFT_WHITE,
                lightIntensity = StudioSettings.MAX_LIGHT_INTENSITY,
                lightAzimuthDegrees = 150f,
                focusDistanceMeters = StudioSettings.DEFAULT_FOCUS_DISTANCE_METERS,
                blurAmount = 0f,
            ),
        )
        val bright = render(view, 540, 960)
        try {
            var errorSum = 0L
            for (row in 0 until SyntheticColorChart.ROWS) {
                for (column in 0 until SyntheticColorChart.COLUMNS) {
                    val expected = SyntheticColorChart.colors[row * SyntheticColorChart.COLUMNS + column]
                    val x = screenPixelX(dim.width, column)
                    val y = screenPixelY(dim.height, row)
                    listOf(dim.getPixel(x, y), bright.getPixel(x, y)).forEach { actual ->
                        errorSum += abs(Color.red(actual) - Color.red(expected))
                        errorSum += abs(Color.green(actual) - Color.green(expected))
                        errorSum += abs(Color.blue(actual) - Color.blue(expected))
                    }
                }
            }
            val meanAbsoluteError = errorSum.toDouble() / (SyntheticColorChart.colors.size * 3 * 2)
            assertTrue("Unlit screen chart mean channel error was $meanAbsoluteError", meanAbsoluteError <= 3.0)
        } finally {
            dim.recycle()
            bright.recycle()
        }
    }

    @Test
    fun switchingDeviceChangesTheRenderedSilhouette() {
        val view = sceneView()
        val initial = render(view, 180, 320, transparentBackground = true)
        val tallFrame = DeviceLibrary.find("built-in-tall-frame") ?: error("Missing tall-frame device")
        composeRule.activity.runOnUiThread { view.setDevice(tallFrame) }
        val switched = render(view, 180, 320, transparentBackground = true)
        try {
            val firstPixels = IntArray(initial.width * initial.height)
            val secondPixels = IntArray(switched.width * switched.height)
            initial.getPixels(firstPixels, 0, initial.width, 0, 0, initial.width, initial.height)
            switched.getPixels(secondPixels, 0, switched.width, 0, 0, switched.width, switched.height)
            val differingPixels = firstPixels.indices.count { firstPixels[it] != secondPixels[it] }
            assertTrue("Device switch did not change the rendered silhouette", differingPixels > 100)
        } finally {
            initial.recycle()
            switched.recycle()
        }
    }

    @Test
    fun gradientBackgroundRendersDistinctTopAndBottomAndStaysClearWhenTransparent() {
        val view = sceneView()
        view.setCamera(CameraState.DEFAULT.withYaw(0f).withPitch(0f))
        view.setStudioSettings(StudioSettings.DEFAULT.copy(background = BackgroundPreset.MIDNIGHT))
        val opaque = render(view, 72, 128)
        val clear = render(view, 72, 128, transparentBackground = true)
        try {
            val top = opaque.getPixel(0, 0)
            val bottom = opaque.getPixel(0, opaque.height - 1)
            assertEquals(255, Color.alpha(top))
            assertEquals(255, Color.alpha(bottom))
            assertTrue(
                "Gradient top should be brighter blue than gradient bottom",
                Color.blue(top) - Color.blue(bottom) > 20,
            )
            assertEquals(0, Color.alpha(clear.getPixel(0, 0)))
            assertEquals(0, Color.alpha(clear.getPixel(0, clear.height - 1)))
        } finally {
            opaque.recycle()
            clear.recycle()
        }
    }

    @Test
    fun sceneBackdropRendersABrightCenterOverDarkEdges() {
        val view = sceneView()
        view.setCamera(CameraState.DEFAULT.withYaw(0f).withPitch(0f))
        view.setStudioSettings(StudioSettings.DEFAULT.copy(background = BackgroundPreset.CYCLORAMA))
        val opaque = render(view, 180, 320)
        try {
            // Sample the backdrop clear of the device: left of the body near the vignette center,
            // and the bottom-left corner where the falloff is strongest.
            val nearCenter = opaque.getPixel(opaque.width * 25 / 100, opaque.height * 45 / 100)
            val corner = opaque.getPixel(2, opaque.height - 3)
            assertEquals(255, Color.alpha(nearCenter))
            assertEquals(255, Color.alpha(corner))
            val centerLuma = (Color.red(nearCenter) + Color.green(nearCenter) + Color.blue(nearCenter)).toFloat()
            val cornerLuma = (Color.red(corner) + Color.green(corner) + Color.blue(corner)).toFloat()
            assertTrue(
                "Scene backdrop is not brighter toward the center: center=$centerLuma corner=$cornerLuma",
                centerLuma > cornerLuma + 90f,
            )
        } finally {
            opaque.recycle()
        }
    }

    @Test
    fun movingFocusAwayFromTheDeviceSoftensTheScreenFixture() {
        val view = sceneView()
        val checkerboard = createCheckerboard()
        view.setCamera(CameraState.DEFAULT.withYaw(0f).withPitch(0f))
        view.setScreenshot(checkerboard)
        view.setStudioSettings(
            StudioSettings.DEFAULT.copy(
                focusDistanceMeters = StudioSettings.DEFAULT_FOCUS_DISTANCE_METERS,
                blurAmount = StudioSettings.MAX_BLUR_AMOUNT,
            ),
        )
        val focused = render(view, 540, 960)
        view.setStudioSettings(
            StudioSettings.DEFAULT.copy(
                focusDistanceMeters = StudioSettings.MIN_FOCUS_DISTANCE_METERS,
                blurAmount = StudioSettings.MAX_BLUR_AMOUNT,
            ),
        )
        val defocused = render(view, 540, 960)
        try {
            val focusedVariance = centerLuminanceVariance(focused)
            val defocusedVariance = centerLuminanceVariance(defocused)
            assertTrue(
                "Defocused fixture should have less contrast: focused=$focusedVariance defocused=$defocusedVariance",
                defocusedVariance < focusedVariance * 0.7,
            )
        } finally {
            focused.recycle()
            defocused.recycle()
        }
    }

    @Test
    fun exportFramesKeepTheSameFixtureComposition() {
        val view = sceneView()
        val portrait = render(view, 540, 960)
        val square = render(view, 960, 960)
        try {
            assertQuadrantOrdering(portrait, "9:16 export")
            assertQuadrantOrdering(square, "1:1 export")
        } finally {
            portrait.recycle()
            square.recycle()
        }
    }

    @Test
    fun importedTexturedDeviceRendersItsBaseColorTexture() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store = com.androidmocks.studio.data.LocalDeviceStore(java.io.File(context.filesDir, "devices"))
        val glb = com.androidmocks.studio.SyntheticDeviceAsset.texturedGlb()
        val imported = store.persist(
            com.androidmocks.studio.SyntheticDeviceAsset.manifestJson(glb),
            java.io.ByteArrayInputStream(glb),
        )
        try {
            composeRule.activityRule.scenario.recreate()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Phone").performClick()
            composeRule.onNodeWithText("Generic device").performScrollTo().performClick()
            composeRule.waitForIdle()

            val view = sceneView()
            val bitmap = render(view, 270, 480, transparentBackground = true)
            try {
                // The synthetic texture is a constant (0x33, 0x66, 0x99) and the textured body
                // bypasses lighting, so its pixels must land on that color.
                var texturedPixels = 0
                var opaquePixels = 0
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                for (pixel in pixels) {
                    if (Color.alpha(pixel) > 200) {
                        opaquePixels++
                        if (abs(Color.red(pixel) - 0x33) <= 3 &&
                            abs(Color.green(pixel) - 0x66) <= 3 &&
                            abs(Color.blue(pixel) - 0x99) <= 3
                        ) {
                            texturedPixels++
                        }
                    }
                }
                assertTrue(
                    "Textured body pixels missing: textured=$texturedPixels opaque=$opaquePixels",
                    texturedPixels > 300 && texturedPixels > opaquePixels * 0.2,
                )
            } finally {
                bitmap.recycle()
            }
            // Restore the default built-in device so later tests keep their geometry assumptions.
            composeRule.onNodeWithText("Soft corner").performScrollTo().performClick()
            composeRule.waitForIdle()
        } finally {
            store.delete(imported.id)
        }
    }

    private fun assertQuadrantOrdering(bitmap: android.graphics.Bitmap, label: String) {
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
                    abs(Color.red(pixel) - Color.red(target)) <= 18 &&
                        abs(Color.green(pixel) - Color.green(target)) <= 18 &&
                        abs(Color.blue(pixel) - Color.blue(target)) <= 18
                }
                if (color >= 0) {
                    counts[color]++
                    sumX[color] += x
                    sumY[color] += y
                }
            }
        }
        assertTrue("$label did not render the fixture colors", counts.all { it > 100 })
        assertTrue("$label is horizontally flipped", sumX[0] / counts[0] < sumX[1] / counts[1])
        assertTrue("$label is vertically flipped", sumY[0] / counts[0] < sumY[2] / counts[2])
    }

    private fun sceneView(): MockupGLSurfaceView {
        composeRule.waitUntil(10_000) {
            composeRule.activity.findViewById<MockupGLSurfaceView>(R.id.mockup_preview) != null
        }
        return composeRule.activity.findViewById(R.id.mockup_preview)
    }

    private fun render(
        view: MockupGLSurfaceView,
        width: Int,
        height: Int,
        transparentBackground: Boolean = false,
        showFocusPlane: Boolean = false,
    ): Bitmap {
        val latch = CountDownLatch(1)
        val result = AtomicReference<Result<Bitmap>?>(null)
        composeRule.activity.runOnUiThread {
            view.renderPng(width, height, transparentBackground, showFocusPlane) {
                result.set(it)
                latch.countDown()
            }
        }
        assertTrue("OpenGL image-quality render timed out", latch.await(30, TimeUnit.SECONDS))
        return result.get()?.getOrThrow() ?: error("Renderer returned no image")
    }

    private fun screenPixelX(width: Int, column: Int): Int {
        val u = (column + 0.5f) / SyntheticColorChart.COLUMNS
        val localX = (-0.335f + u * 0.67f) * 0.1f
        val depthMeters = CameraState.DEFAULT.distance * 0.1f - 0.0058f
        val focal = 1.0 / tan(Math.toRadians(35.0 / 2.0))
        val aspect = width.toDouble() / 960.0
        val ndcX = localX * focal / (aspect * depthMeters)
        return (((ndcX + 1.0) * 0.5 * width).toInt()).coerceIn(0, width - 1)
    }

    private fun screenPixelY(height: Int, row: Int): Int {
        val v = (row + 0.5f) / SyntheticColorChart.ROWS
        val localY = (0.67f - v * 1.34f) * 0.1f
        val depthMeters = CameraState.DEFAULT.distance * 0.1f - 0.0058f
        val focal = 1.0 / tan(Math.toRadians(35.0 / 2.0))
        val ndcY = localY * focal / depthMeters
        return (((1.0 - ndcY) * 0.5 * height).toInt()).coerceIn(0, height - 1)
    }

    private fun createCheckerboard(): Bitmap {
        val bitmap = Bitmap.createBitmap(512, 1024, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        val tileSize = 16
        for (y in 0 until bitmap.height step tileSize) {
            for (x in 0 until bitmap.width step tileSize) {
                paint.color = if ((x / tileSize + y / tileSize) % 2 == 0) Color.WHITE else Color.BLACK
                canvas.drawRect(x.toFloat(), y.toFloat(), (x + tileSize).toFloat(), (y + tileSize).toFloat(), paint)
            }
        }
        return bitmap
    }

    private fun centerLuminanceVariance(bitmap: Bitmap): Double {
        val halfSize = 48
        val centerX = bitmap.width / 2
        val centerY = bitmap.height / 2
        var sum = 0.0
        var sumSquared = 0.0
        var count = 0
        for (y in (centerY - halfSize) until (centerY + halfSize)) {
            for (x in (centerX - halfSize) until (centerX + halfSize)) {
                val color = bitmap.getPixel(x, y)
                val luminance = (Color.red(color) + Color.green(color) + Color.blue(color)) / 3.0
                sum += luminance
                sumSquared += luminance * luminance
                count++
            }
        }
        val mean = sum / count
        return sumSquared / count - mean * mean
    }
}

private object SyntheticColorChart {
    const val COLUMNS = 6
    const val ROWS = 4
    private const val PATCH_WIDTH = 100
    private const val PATCH_HEIGHT = 100

    val colors = intArrayOf(
        0xFF202020.toInt(), 0xFF404040.toInt(), 0xFF606060.toInt(), 0xFF808080.toInt(), 0xFFB0B0B0.toInt(), 0xFFE0E0E0.toInt(),
        0xFF7B2D26.toInt(), 0xFFD94A3A.toInt(), 0xFFF08A24.toInt(), 0xFFE7D34B.toInt(), 0xFF5E8C31.toInt(), 0xFF1D6C58.toInt(),
        0xFF197F91.toInt(), 0xFF315BC4.toInt(), 0xFF6D3DAD.toInt(), 0xFFB33B88.toInt(), 0xFFC0829A.toInt(), 0xFF7E6957.toInt(),
        0xFF25B5A4.toInt(), 0xFF69C7D8.toInt(), 0xFF9B9BDB.toInt(), 0xFFD7A8E5.toInt(), 0xFFB6C3A4.toInt(), 0xFFEEE1C7.toInt(),
    )

    fun create(): Bitmap {
        val bitmap = Bitmap.createBitmap(COLUMNS * PATCH_WIDTH, ROWS * PATCH_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        colors.forEachIndexed { index, color ->
            val left = (index % COLUMNS) * PATCH_WIDTH
            val top = (index / COLUMNS) * PATCH_HEIGHT
            paint.color = color
            canvas.drawRect(
                left.toFloat(),
                top.toFloat(),
                (left + PATCH_WIDTH).toFloat(),
                (top + PATCH_HEIGHT).toFloat(),
                paint,
            )
        }
        return bitmap
    }
}
