package com.androidmocks.app

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion=29)
class GalleryPublicationJournalTest {
    @android.annotation.SuppressLint("UseKtx") // Test cleanup must check synchronous commit.
    @Test fun recoveryAcrossInsertAndCommitBoundaries() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val resolver=context.contentResolver
        val namespace="test-pending-${UUID.randomUUID()}"
        val prefs=context.getSharedPreferences(namespace,android.content.Context.MODE_PRIVATE)
        val created=mutableListOf<Uri>()
        fun create(remember:Boolean):Uri {
            val entry=GalleryPublicationJournal.prepare(context,"AndroidMocks-test.png","image/png",namespace)
            val uri=GalleryPublicationJournal.insert(context,entry)
            created.add(uri)
            if(remember) GalleryPublicationJournal.remember(context,entry,uri,namespace)
            val bitmap=Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.GREEN)
                requireNotNull(resolver.openOutputStream(uri,"w")).use {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
                }
            } finally { bitmap.recycle() }
            return uri
        }
        try {
            // Simulated process-death checkpoints: durable preinsert record,
            // insertion without URI persistence, pending with URI, committed
            // before journal clear. No process-kill claim for this test.
            GalleryPublicationJournal.prepare(context,"AndroidMocks-test.png","image/png",namespace)
            val gap=create(false)
            val pending=create(true)
            val published=create(true)
            assertEquals(1,resolver.update(published,ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING,0)
            },null,null))
            val before=requireNotNull(resolver.openInputStream(published)).use { it.readBytes() }
            assertEquals(4,prefs.all.size)
            GalleryPublicationJournal.recover(context,namespace)
            assertNull(PendingGalleryRows.pendingState(resolver,gap))
            assertNull(PendingGalleryRows.pendingState(resolver,pending))
            assertEquals(0,PendingGalleryRows.pendingState(resolver,published))
            assertArrayEquals(before,requireNotNull(resolver.openInputStream(published)).use { it.readBytes() })
            assertTrue(prefs.all.isEmpty())
            GalleryPublicationJournal.recover(context,namespace)
            assertEquals(0,PendingGalleryRows.pendingState(resolver,published))
        } finally {
            for(uri in created) {
                if(PendingGalleryRows.pendingState(resolver,uri)!=null) resolver.delete(uri,null,null)
            }
            assertTrue(prefs.edit().clear().commit())
        }
    }
}
