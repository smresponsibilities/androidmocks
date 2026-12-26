package com.androidmocks.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.CanvasSize
import com.androidmocks.model.StillAspect
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real Android JSON, bitmap decode, digest, file replacement and photo pin transfer. */
@RunWith(AndroidJUnit4::class)
class OriginalMediaRecoveryTest {
    @Test fun repairTheSameSourceWithoutWritingProjectRevisions() = verifyRecovery(editBeforeRestore=false)

    @Test fun keepEditedSceneAndOutputAfterMissingImageAndExactRelink() = verifyRecovery(editBeforeRestore=true)

    @Test fun cancelledBlockedRelinkCannotClaimTheNextExactImage() =
        verifyRecovery(editBeforeRestore=true,cancelBeforeRetry=true)

    private fun verifyRecovery(editBeforeRestore:Boolean,cancelBeforeRetry:Boolean=false) {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(context.cacheDir,"restore-original-"+UUID.randomUUID())
        val io=ScheduledThreadPoolExecutor(1)
        val files=ProjectStorage(root,ProjectJson)
        val store=ProjectStore({files},{error("Test opens only in-memory fixtures")},io,root)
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
            val primary=File(root,"projects/original/project.json")
            val backup=File(root,"projects/original/project.json.bak")
            val blob=requireNotNull(files.resolve(expected.sha256)).apply { writeText("corrupt") }
            assertNull(files.resolve(expected.sha256))
            val lastSaved = if (editBeforeRestore) {
                val reopened = store.open(ProjectOpenRequest.Existing(document.projectId)).get(10,TimeUnit.SECONDS)
                assertTrue(reopened.missingMedia)
                val edited = reopened.document.edit(scene=document.scene.copy(canvas=CanvasSize(648,720)),
                    screenFit="CONTAIN",stillExport=StillExportRecipe(StillAspect.SQUARE,1080))
                store.enqueueSave(reopened.editorSession,edited)
                store.flush(edited.projectId).get(10,TimeUnit.SECONDS).getOrThrow()
                assertEquals(edited,store.open(ProjectOpenRequest.Existing(edited.projectId)).get(10,TimeUnit.SECONDS).document)
                edited
            } else document
            val before=primary.readBytes()
            val oldBackup=backup.takeIf(File::exists)?.readBytes()
            assertTrue(runCatching { store.restoreOriginalPhotoStream(request) { ByteArray(4).inputStream() }.get(10,TimeUnit.SECONDS) }.isFailure)
            assertEquals("corrupt",blob.readText())
            fun retryExactImage() = store.restoreOriginalPhotoStream(request) { bytes.inputStream() }.get(10,TimeUnit.SECONDS).use { restored ->
                assertEquals(expected,restored.media)
                val preview=restored.takeBitmap()
                try { assertEquals(Color.GREEN,preview.getPixel(8,16)) }
                finally { preview.recycle() }
            }
            if (cancelBeforeRetry) {
                val entered=CountDownLatch(1)
                val unblock=CountDownLatch(1)
                val closed=CountDownLatch(1)
                val cancelled=store.restoreOriginalPhotoStream(request) {
                    object:InputStream() {
                        private val fixture=bytes.inputStream()
                        override fun read():Int {
                            entered.countDown()
                            check(unblock.await(10,TimeUnit.SECONDS))
                            return fixture.read()
                        }
                        override fun close() { fixture.close(); closed.countDown() }
                    }
                }
                try {
                    assertTrue(entered.await(5,TimeUnit.SECONDS))
                    assertTrue(cancelled.cancel(false))
                    assertThrows(CancellationException::class.java) { cancelled.get(1,TimeUnit.SECONDS) }
                    assertEquals("corrupt",blob.readText())
                    retryExactImage() // A new verified image is usable despite the still blocked old read.
                    assertEquals(1L,closed.count)
                } finally {
                    unblock.countDown()
                    assertTrue(closed.await(5,TimeUnit.SECONDS))
                }
            } else retryExactImage()
            assertArrayEquals(bytes,requireNotNull(files.resolve(expected.sha256)).readBytes())
            assertArrayEquals(before,primary.readBytes())
            if (oldBackup==null) assertFalse(backup.exists()) else assertArrayEquals(oldBackup,backup.readBytes())
            assertEquals(lastSaved,(files.load("original") as ProjectStorage.Loaded.Found).value)
            val final=store.open(ProjectOpenRequest.Existing(document.projectId)).get(10,TimeUnit.SECONDS)
            try { assertFalse(final.missingMedia); assertEquals(lastSaved,final.document) }
            finally { final.bitmap?.recycle() }
        } finally { io.shutdownNow(); io.awaitTermination(10,TimeUnit.SECONDS); root.deleteRecursively() }
    }
}
