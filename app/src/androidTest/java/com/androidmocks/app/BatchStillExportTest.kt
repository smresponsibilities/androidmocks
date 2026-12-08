package com.androidmocks.app

import android.content.ContentUris
import android.content.ContentResolver
import android.os.Build
import android.os.Bundle
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.StillAspect
import com.androidmocks.model.StillSize
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion=29)
class BatchStillExportTest {
    @Test fun tenImagesPublishSequentiallyWithoutChangingProject() = verifyBatch(10)

    @Test fun cancellationAfterFourthPublicationLeavesExactlyFourImages() = verifyBatch(4)

    @Test fun recreationAfterFourthPublicationRetainsExactBatch() = verifyBatch(10, rotate=true)

    private fun verifyBatch(expected: Int, rotate: Boolean=false) {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val resolver=context.contentResolver
        val collection=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val pending=MediaStore.MediaColumns.IS_PENDING
        val id=MediaStore.MediaColumns._ID
        val name=MediaStore.MediaColumns.DISPLAY_NAME
        val created=mutableListOf<Uri>()
        var stem:String?=null
        @Suppress("DEPRECATION") // API29 compatibility only.
        fun outputs():Map<Uri,Int> {
            val prefix=stem ?: return emptyMap()
            val owner=MediaStore.MediaColumns.OWNER_PACKAGE_NAME
            val path=MediaStore.MediaColumns.RELATIVE_PATH
            val cols=arrayOf(id,pending,name,owner,path)
            val selection="$name LIKE ? AND $path = ?"
            val args=arrayOf("$prefix-%","Pictures/AndroidMocks/")
            val cursor=if(Build.VERSION.SDK_INT>=30) resolver.query(collection,cols,Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING,MediaStore.MATCH_INCLUDE)
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION,selection)
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,args)
            },null) else resolver.query(MediaStore.setIncludePending(collection),cols,selection,args,null)
            val result=mutableMapOf<Uri,Int>()
            requireNotNull(cursor).use {
                while(it.moveToNext()) {
                    // Provider filters are not the ownership proof: independently
                    // check exact operation prefix, path and app ownership.
                    if(it.getString(2)?.startsWith("$prefix-")!=true ||
                        it.getString(3)!=context.packageName || it.getString(4)!="Pictures/AndroidMocks/") continue
                    result[ContentUris.withAppendedId(collection,it.getLong(0))]=it.getInt(1)
                }
            }
            return result
        }
        fun input(color:Int):Uri {
            val uri=requireNotNull(resolver.insert(collection,ContentValues().apply {
                put(name,"AndroidMocks-batch-input-${UUID.randomUUID()}.png")
                put(MediaStore.MediaColumns.MIME_TYPE,"image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH,"Pictures/AndroidMocks")
                put(pending,1)
            }))
            created.add(uri)
            val bitmap=createBitmap(128,256)
            try {
                bitmap.eraseColor(color)
                requireNotNull(resolver.openOutputStream(uri,"w")).use {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
                }
            } finally {bitmap.recycle()}
            assertEquals(1,resolver.update(uri,ContentValues().apply {put(pending,0)},null,null))
            return uri
        }
        var primary:Throwable?=null
        try {
            val red=input(Color.RED);val green=input(Color.GREEN)
            val intent=android.content.Intent(context,MainActivity::class.java)
                .putExtra("studio_test_project","test-"+UUID.randomUUID())
            ActivityScenario.launch<MainActivity>(intent).use {scenario ->
                val deadline=SystemClock.elapsedRealtime()+20_000L
                var ready=false
                while(!ready && SystemClock.elapsedRealtime()<deadline) {
                    scenario.onActivity { activity ->
                        val view=activity.studioViewport
                        ready=activity.activeDocument!=null && view!=null && view.submittedFrameCount>0 &&
                            !view.screenPreparationPending && !view.screenPreparationFailed
                    }
                    if(!ready)SystemClock.sleep(100)
                }
                assertTrue("Consumer preview unavailable",ready)
                val checkpoint=java.util.concurrent.CountDownLatch(1)
                val resume=java.util.concurrent.CountDownLatch(1)
                var original:ProjectDocument?=null
                var originalActivity:MainActivity?=null
                var outputSize=StillSize(640,640)
                val aspect=if(rotate) StillAspect.MATCH else StillAspect.SQUARE
                scenario.onActivity {
                    original=it.activeDocument
                    originalActivity=it
                    if(rotate) {
                        val spec=requireNotNull(it.studioViewport?.batchCaptureSpec(null,640))
                        outputSize=StillSize.fromViewport(spec.crop.previewWidth,spec.crop.previewHeight,640)
                        assertEquals(outputSize,spec.crop.output)
                    }
                    assertThrows(IllegalArgumentException::class.java) {
                        it.startBatch(List(11){red},MainActivity.BatchOptions(false,StillAspect.SQUARE,640,StillFormat.PNG,null))
                    }
                    assertFalse(it.batchRunning)
                    it.startBatch(List(10) { index -> if (index % 2 == 0) red else green },
                        MainActivity.BatchOptions(false,aspect,640,StillFormat.PNG,null)) { count,gate ->
                        // Worker checkpoint after confirmed publication, before the next
                        // admission. No captured Activity or polling race.
                        if(expected < 10 && count == expected) check(gate.cancel())
                        if(rotate && count==4) {
                            checkpoint.countDown()
                            check(resume.await(30,java.util.concurrent.TimeUnit.SECONDS))
                        }
                    }
                    assertTrue(it.batchRunning)
                    stem=requireNotNull(it.batchExportStem)
                }
                if(rotate) {
                    try {
                        assertTrue("Fourth publication not reached",checkpoint.await(60,java.util.concurrent.TimeUnit.SECONDS))
                        scenario.onActivity {
                            assertEquals(4 to 10,it.batchProgress)
                            assertTrue(it.batchRunning)
                        }
                        assertEquals(4,outputs().size)
                        assertTrue(outputs().values.all {it==0})
                        scenario.recreate()
                        scenario.onActivity {
                            assertNotSame(originalActivity,it)
                            assertEquals(stem,it.batchExportStem)
                            assertEquals(4 to 10,it.batchProgress)
                            assertTrue(it.batchRunning)
                        }
                    } finally { resume.countDown() }
                }
                var running=true
                val end=SystemClock.elapsedRealtime()+150_000L
                while(running && SystemClock.elapsedRealtime()<end) {
                    SystemClock.sleep(100)
                    scenario.onActivity {running=it.batchRunning}
                }
                assertFalse("Batch did not retire",running)
                if(rotate) {
                    val restoredDeadline=SystemClock.elapsedRealtime()+20_000L
                    var restored=false
                    while(!restored && SystemClock.elapsedRealtime()<restoredDeadline) {
                        scenario.onActivity { activity ->
                            val view=activity.studioViewport
                            restored=activity.activeDocument!=null && view!=null && view.submittedFrameCount>0 &&
                                !view.screenPreparationPending && !view.screenPreparationFailed
                        }
                        if(!restored) SystemClock.sleep(100)
                    }
                    assertTrue("Recreated editor unavailable",restored)
                }
                scenario.onActivity {
                    assertEquals(expected to 10,it.batchProgress)
                    assertEquals(original,it.activeDocument)
                    assertEquals(1,it.studioViewport?.engineOpenCount)
                }
                val added=outputs()
                assertEquals(expected,added.size)
                assertTrue(added.values.all {it==0})
                // Allow delayed callbacks to run: a cancelled batch may not publish a late fifth row.
                SystemClock.sleep(1_000)
                assertEquals(added,outputs())
                scenario.onActivity { assertFalse(it.batchRunning) }
                val identities=added.keys.map { uri ->
                    val bitmap=requireNotNull(resolver.openInputStream(uri)).use { requireNotNull(BitmapFactory.decodeStream(it)) }
                    try {
                        assertEquals(outputSize.width,bitmap.width);assertEquals(outputSize.height,bitmap.height)
                        val pixels=IntArray(bitmap.width*bitmap.height)
                        bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
                        val redCount=pixels.count {Color.red(it)>Color.green(it)+60 && Color.red(it)>Color.blue(it)+60}
                        val greenCount=pixels.count {Color.green(it)>Color.red(it)+60 && Color.green(it)>Color.blue(it)+60}
                        assertTrue(maxOf(redCount,greenCount)>100)
                        if(redCount>greenCount)"red" else "green"
                    } finally {bitmap.recycle()}
                }
                assertEquals(expected / 2,identities.count { it == "red" })
                assertEquals(expected / 2,identities.count { it == "green" })
            }
        } catch(failure:Throwable) {
            primary=failure
            throw failure
        } finally {
            // Only exact input insertion URIs and independently verified rows
            // from this operation. Preserve the primary test failure.
            val cleanupFailures=mutableListOf<Throwable>()
            val published=try {outputs().keys.toList()} catch(failure:Throwable) {
                cleanupFailures.add(failure);emptyList()
            }
            for(uri in (created+published).distinct()) {
                try {
                    if(PendingGalleryRows.pendingState(resolver,uri)!=null)
                        assertEquals("Cleanup of test-owned row $uri",1,resolver.delete(uri,null,null))
                } catch(failure:Throwable) {cleanupFailures.add(failure)}
            }
            if(cleanupFailures.isNotEmpty()) {
                val original=primary ?: cleanupFailures.removeAt(0)
                cleanupFailures.filter {it!==original}.forEach(original::addSuppressed)
                if(primary==null) throw original
            }
        }
    }
}
