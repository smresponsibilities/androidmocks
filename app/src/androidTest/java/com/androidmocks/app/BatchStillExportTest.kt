package com.androidmocks.app

import android.content.ContentUris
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
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion=29)
class BatchStillExportTest {
    @Test fun twoImagesPublishSequentiallyWithoutChangingProject() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val resolver=context.contentResolver
        val collection=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val pending=MediaStore.MediaColumns.IS_PENDING
        val id=MediaStore.MediaColumns._ID
        val name=MediaStore.MediaColumns.DISPLAY_NAME
        val created=mutableListOf<Uri>()
        fun outputs():Map<Uri,Int> {
            @Suppress("DEPRECATION")
            val includingPending=MediaStore.setIncludePending(collection)
            val result=mutableMapOf<Uri,Int>()
            resolver.query(includingPending,arrayOf(id,pending),"$name LIKE ?",arrayOf("AndroidMocks-Batch-%"),null).use { cursor ->
                requireNotNull(cursor)
                while(cursor.moveToNext())result[ContentUris.withAppendedId(collection,cursor.getLong(0))]=cursor.getInt(1)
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
        val before=outputs()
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
                var original:ProjectDocument?=null
                scenario.onActivity {
                    original=it.activeDocument
                    assertThrows(IllegalArgumentException::class.java) {
                        it.startBatch(List(11){red},MainActivity.BatchOptions(false,StillAspect.SQUARE,640,StillFormat.PNG,null))
                    }
                    assertFalse(it.batchRunning)
                    it.startBatch(listOf(red,green),MainActivity.BatchOptions(false,StillAspect.SQUARE,640,StillFormat.PNG,null))
                    assertTrue(it.batchRunning)
                }
                var running=true
                val end=SystemClock.elapsedRealtime()+90_000L
                while(running && SystemClock.elapsedRealtime()<end) {
                    SystemClock.sleep(100)
                    scenario.onActivity {running=it.batchRunning}
                }
                assertFalse("Batch did not retire",running)
                scenario.onActivity {
                    assertEquals(2 to 2,it.batchProgress)
                    assertEquals(original,it.activeDocument)
                    assertEquals(1,it.studioViewport?.engineOpenCount)
                }
                val added=outputs().filterKeys {it !in before}
                assertEquals(2,added.size)
                assertTrue(added.values.all {it==0})
                val identities=added.keys.map { uri ->
                    val bitmap=requireNotNull(resolver.openInputStream(uri)).use { requireNotNull(BitmapFactory.decodeStream(it)) }
                    try {
                        assertEquals(640,bitmap.width);assertEquals(640,bitmap.height)
                        val pixels=IntArray(bitmap.width*bitmap.height)
                        bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
                        val redCount=pixels.count {Color.red(it)>Color.green(it)+60 && Color.red(it)>Color.blue(it)+60}
                        val greenCount=pixels.count {Color.green(it)>Color.red(it)+60 && Color.green(it)>Color.blue(it)+60}
                        assertTrue(maxOf(redCount,greenCount)>100)
                        if(redCount>greenCount)"red" else "green"
                    } finally {bitmap.recycle()}
                }
                assertEquals(setOf("red","green"),identities.toSet())
            }
        } finally {
            (created+outputs().keys.filter {it !in before}).forEach {resolver.delete(it,null,null)}
        }
    }
}
