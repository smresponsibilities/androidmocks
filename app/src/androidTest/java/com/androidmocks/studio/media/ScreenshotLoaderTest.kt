package com.androidmocks.studio.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class ScreenshotLoaderTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun importsPngAndHonorsExifRotationsWithoutChangingSource() {
        val pngFile = File.createTempFile("mockup-source", ".png", context.cacheDir)
        try {
            writeQuadrantImage(pngFile, Bitmap.CompressFormat.PNG)
            assertLoadedCorners(pngFile, listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW), rotated = false)

            val rotations = listOf(
                ExifInterface.ORIENTATION_ROTATE_90 to listOf(Color.BLUE, Color.RED, Color.YELLOW, Color.GREEN),
                ExifInterface.ORIENTATION_ROTATE_180 to listOf(Color.YELLOW, Color.BLUE, Color.GREEN, Color.RED),
                ExifInterface.ORIENTATION_ROTATE_270 to listOf(Color.GREEN, Color.YELLOW, Color.RED, Color.BLUE),
            )
            rotations.forEach { (orientation, expectedCorners) ->
                val jpegFile = File.createTempFile("mockup-source", ".jpg", context.cacheDir)
                try {
                    writeQuadrantImage(jpegFile, Bitmap.CompressFormat.JPEG)
                    ExifInterface(jpegFile.absolutePath).apply {
                        setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                        saveAttributes()
                    }
                    assertLoadedCorners(jpegFile, expectedCorners, rotated = orientation != ExifInterface.ORIENTATION_ROTATE_180)
                } finally {
                    jpegFile.delete()
                }
            }
        } finally {
            pngFile.delete()
        }
    }

    @Test
    fun rejectsUnreadableImageWithActionableError() {
        val source = File.createTempFile("mockup-invalid", ".bin", context.cacheDir)
        try {
            source.writeBytes("not an image".toByteArray())
            val failure = runCatching {
                ScreenshotLoader.load(context.contentResolver, Uri.fromFile(source))
            }.exceptionOrNull()

            assertTrue(failure is IllegalArgumentException)
            assertTrue(failure?.message?.contains("supported image") == true)
        } finally {
            source.delete()
        }
    }

    private fun assertLoadedCorners(source: File, expected: List<Int>, rotated: Boolean) {
        val sourceBeforeLoad = source.readBytes()
        val loaded = ScreenshotLoader.load(context.contentResolver, Uri.fromFile(source))
        try {
            assertEquals(UvFixture.WIDTH, loaded.width)
            assertEquals(UvFixture.HEIGHT, loaded.height)
            val upperY = if (rotated) 448 else 256
            val lowerY = if (rotated) 576 else 768
            assertColorClose(loaded.getPixel(128, upperY), expected[0])
            assertColorClose(loaded.getPixel(384, upperY), expected[1])
            assertColorClose(loaded.getPixel(128, lowerY), expected[2])
            assertColorClose(loaded.getPixel(384, lowerY), expected[3])
            if (rotated) assertEquals(Color.BLACK, loaded.getPixel(256, 100))
            assertArrayEquals("The source image must remain unchanged", sourceBeforeLoad, source.readBytes())
        } finally {
            loaded.recycle()
        }
    }

    private fun writeQuadrantImage(file: File, format: Bitmap.CompressFormat) {
        val bitmap = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint()
            val halfWidth = bitmap.width / 2f
            val halfHeight = bitmap.height / 2f
            listOf(
                RectF(0f, 0f, halfWidth, halfHeight) to Color.RED,
                RectF(halfWidth, 0f, bitmap.width.toFloat(), halfHeight) to Color.GREEN,
                RectF(0f, halfHeight, halfWidth, bitmap.height.toFloat()) to Color.BLUE,
                RectF(halfWidth, halfHeight, bitmap.width.toFloat(), bitmap.height.toFloat()) to Color.YELLOW,
            ).forEach { (bounds, color) ->
                paint.color = color
                canvas.drawRect(bounds, paint)
            }
            FileOutputStream(file).use { stream ->
                assertTrue(bitmap.compress(format, 100, stream))
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun assertColorClose(actual: Int, expected: Int) {
        assertTrue(
            "Expected color $expected but got $actual",
            abs(Color.red(actual) - Color.red(expected)) <= 40 &&
                abs(Color.green(actual) - Color.green(expected)) <= 40 &&
                abs(Color.blue(actual) - Color.blue(expected)) <= 40,
        )
    }
}
