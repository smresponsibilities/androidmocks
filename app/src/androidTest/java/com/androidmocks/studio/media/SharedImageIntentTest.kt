package com.androidmocks.studio.media

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedImageIntentTest {
    private val imageUri = Uri.parse("content://example.provider/screenshots/1")
    private val contentResolver get() = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver

    @Test
    fun acceptsImageSendAndViewIntents() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, imageUri)
        }
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(imageUri, "image/jpeg")
        }

        assertEquals(imageUri, SharedImageIntent.extract(send, contentResolver))
        assertEquals(imageUri, SharedImageIntent.extract(view, contentResolver))
    }

    @Test
    fun acceptsClipDataWhenSendExtraIsMissing() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            clipData = ClipData.newRawUri("shared screenshot", imageUri)
        }

        assertEquals(imageUri, SharedImageIntent.extract(send, contentResolver))
    }

    @Test
    fun rejectsUnsupportedActionsTypesAndUriSchemes() {
        assertNull(SharedImageIntent.extract(null, contentResolver))
        assertNull(SharedImageIntent.extract(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, imageUri)
        }, contentResolver))
        assertNull(SharedImageIntent.extract(Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, imageUri)
        }, contentResolver))
        assertNull(SharedImageIntent.extract(Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///tmp/screenshot.png"))
        }, contentResolver))
    }
}
