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

    @android.annotation.SuppressLint("UseKtx") // Check synchronous cleanup commit.
    @Test fun storageWriteFailuresPreservePublicationBoundary() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val resolver=context.contentResolver
        val namespace="test-fault-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(namespace,android.content.Context.MODE_PRIVATE)
        val created=mutableSetOf<Uri>()
        val name="AndroidMocks-fault-"+UUID.randomUUID()+".png"
        val png=java.io.ByteArrayOutputStream().use { stream ->
            val bitmap=androidx.core.graphics.createBitmap(16,16,Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.GREEN)
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,stream))
                stream.toByteArray()
            } finally { bitmap.recycle() }
        }
        fun noSpace()=java.io.IOException("Injected write failure",
            android.system.ErrnoException("write",android.system.OsConstants.ENOSPC))
        fun expectFailure(expected:java.io.IOException,action:()->Unit) {
            try {
                action()
                throw AssertionError("Expected storage write failure")
            } catch(actual:java.io.IOException) { assertSame(expected,actual) }
        }
        fun publish(failAt:GalleryPublicationJournal.WriteBoundary?=null,
            error:java.io.IOException=noSpace(),action:(Uri)->Uri):Uri =
            GalleryPublicationJournal.publishWithJournal(context,name,"image/png",namespace,{ boundary,uri ->
                if(uri!=null) created.add(uri)
                if(boundary==failAt) throw error
            },action)
        fun assertNoPendingOrPublished() {
            assertTrue("Journal must be empty",prefs.all.isEmpty())
            for(uri in created) assertNull("Unexpected surviving test row",PendingGalleryRows.pendingState(resolver,uri))
        }
        var primary:Throwable?=null
        try {
            val prepareFailure=noSpace()
            expectFailure(prepareFailure) {
                publish(GalleryPublicationJournal.WriteBoundary.PREPARE,prepareFailure) {
                    throw AssertionError("Provider action reached before durable prepare")
                }
            }
            assertTrue(created.isEmpty())
            assertNoPendingOrPublished()

            // Actual insert, then failed URI journal update.
            val rememberFailure=noSpace()
            expectFailure(rememberFailure) {
                publish(GalleryPublicationJournal.WriteBoundary.REMEMBER,rememberFailure) {
                    throw AssertionError("Payload action reached without durable URI")
                }
            }
            assertEquals(1,created.size)
            assertNoPendingOrPublished()

            // Write and close a real partial payload before injecting ENOSPC.
            val payloadFailure=noSpace()
            expectFailure(payloadFailure) {
                publish { uri ->
                    requireNotNull(resolver.openOutputStream(uri,"w")).use { stream ->
                        stream.write(png,0,png.size/2)
                        stream.flush()
                    }
                    throw payloadFailure
                }
            }
            assertEquals(2,created.size)
            assertNoPendingOrPublished()

            // A failed clear after confirmed commit must preserve success and bytes.
            val committed=publish(GalleryPublicationJournal.WriteBoundary.FORGET) { uri ->
                requireNotNull(resolver.openOutputStream(uri,"w")).use { it.write(png) }
                assertEquals(1,resolver.update(uri,ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING,0)
                },null,null))
                uri
            }
            assertEquals(3,created.size)
            assertEquals(1,prefs.all.size)
            assertEquals(0,PendingGalleryRows.pendingState(resolver,committed))
            assertArrayEquals(png,requireNotNull(resolver.openInputStream(committed)).use { it.readBytes() })
            repeat(2) { GalleryPublicationJournal.recover(context,namespace) }
            assertTrue(prefs.all.isEmpty())
            assertEquals(0,PendingGalleryRows.pendingState(resolver,committed))
            assertArrayEquals(png,requireNotNull(resolver.openInputStream(committed)).use { it.readBytes() })
            for(uri in created.filter { it!=committed }) assertNull(PendingGalleryRows.pendingState(resolver,uri))
        } catch(failure:Throwable) {
            primary=failure
            throw failure
        } finally {
            for(uri in created) {
                try {
                    if(PendingGalleryRows.pendingState(resolver,uri)!=null)
                        assertEquals(1,resolver.delete(uri,null,null))
                } catch(cleanup:Throwable) {
                    val original=primary
                    if(original==null) throw cleanup
                    if(original!==cleanup) original.addSuppressed(cleanup)
                }
            }
            try { assertTrue(prefs.edit().clear().commit()) }
            catch(cleanup:Throwable) {
                val original=primary
                if(original==null) throw cleanup
                if(original!==cleanup) original.addSuppressed(cleanup)
            }
        }
    }
}
