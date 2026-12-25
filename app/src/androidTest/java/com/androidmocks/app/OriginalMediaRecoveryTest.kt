package com.androidmocks.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real Android JSON, bitmap decode, digest, file replacement and photo pin transfer. */
@RunWith(AndroidJUnit4::class)
class OriginalMediaRecoveryTest {
    @Test fun repairTheSameSourceWithoutWritingProjectRevisions() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(context.cacheDir,"restore-original-"+UUID.randomUUID())
        val io=ScheduledThreadPoolExecutor(1)
        val files=ProjectStorage(root,ProjectJson)
        val store=ProjectStore({files},{error("Test opens only in-memory fixtures")},io)
        val image=Bitmap.createBitmap(16,32,Bitmap.Config.ARGB_8888)
        val bytes=ByteArrayOutputStream().use { out ->
            try { image.eraseColor(Color.GREEN); assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,out)); out.toByteArray() }
            finally { image.recycle() }
        }
        try {
            val document=store.importPhotoStream { bytes.inputStream() }.get(10,TimeUnit.SECONDS).use { photo ->
                ProjectDocument.empty("original").edit(screenMedia=photo.media,screenFit="COVER").also(files::createNew)
            }
            val expected=checkNotNull(document.screenMedia)
            val request=OriginalPhotoRequest(document.projectId,expected)
            val before=File(root,"projects/original/project.json").readBytes()
            val blob=requireNotNull(files.resolve(expected.sha256)).apply { writeText("corrupt") }
            assertNull(files.resolve(expected.sha256))
            assertTrue(runCatching { store.restoreOriginalPhotoStream(request) { ByteArray(4).inputStream() }.get(10,TimeUnit.SECONDS) }.isFailure)
            assertEquals("corrupt",blob.readText())
            store.restoreOriginalPhotoStream(request) { bytes.inputStream() }.get(10,TimeUnit.SECONDS).use { restored ->
                assertEquals(expected,restored.media)
                val preview=restored.takeBitmap()
                try { assertEquals(Color.GREEN,preview.getPixel(8,16)) }
                finally { preview.recycle() }
            }
            assertArrayEquals(bytes,requireNotNull(files.resolve(expected.sha256)).readBytes())
            assertArrayEquals(before,File(root,"projects/original/project.json").readBytes())
            assertEquals(document,(files.load("original") as ProjectStorage.Loaded.Found).value)
        } finally { io.shutdownNow(); io.awaitTermination(10,TimeUnit.SECONDS); root.deleteRecursively() }
    }
}
