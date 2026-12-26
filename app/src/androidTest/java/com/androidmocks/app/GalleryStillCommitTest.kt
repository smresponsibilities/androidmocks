package com.androidmocks.app

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID

/** One disposable app-owned MediaStore row; no reads of the owner's photo library. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion=29)
class GalleryStillCommitTest {
    @Test fun freshCheckpointRechecksTheExactVisibleRowAfterALostResult() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val resolver=context.contentResolver
        val bytes=png(0xff589c67.toInt())
        val name="AndroidMocks-${UUID.randomUUID()}.png"
        val item=insertPending(name)
        val folder=java.nio.file.Files.createTempDirectory(context.noBackupFilesDir.toPath(),"gallery-checkpoint-").toFile()
        val identity=GalleryStillIdentity(item,name,StillFormat.PNG,PublishedStillBytes(bytes))
        val entry=GalleryStillCheckpoint.Entry("GalleryRecoveryFixture",item.toString(),name,StillFormat.PNG,identity.proof)
        var writes=0
        try {
            val result=StillPublication.saveGallery(bytes,StillOutputTarget(
                write={resolver.openOutputStream(item,"wt")},read={resolver.openInputStream(item)},
                publish={
                    writes++
                    makeVisible(item)
                    throw IOException("Lost reply after visibility changed")
                },
                discard={error("Never discard a possibly visible image")},
                beforeVisibility={
                    assertFalse(StillPng.canConfirmGalleryVisibility(resolver,item))
                    GalleryStillCheckpoint(folder).remember(entry)
                },
            )) { false } // The initial attempt has no acknowledged visible readback.
            assertEquals(StillPublication.Result.GALLERY_PUBLISH_UNCONFIRMED,result)
            val fresh=GalleryStillCheckpoint(folder)
            assertNull(fresh.forProject("DifferentProject"))
            val checked=checkNotNull(fresh.forProject(entry.projectId))
            assertEquals(item,checked.uri.toUri())
            val still=GalleryStillIdentity(checked.uri.toUri(),checked.name,checked.format,checked.proof)
            assertArrayEquals(bytes,StillPng.readPublishedGallery(resolver,still))
            assertEquals(1,writes)
            val changed=png(0xff6c3f92.toInt())
            checkNotNull(resolver.openOutputStream(item,"wt")).use { it.write(changed) }
            assertNull(StillPng.readPublishedGallery(resolver,still))
            assertArrayEquals(changed,checkNotNull(resolver.openInputStream(item)).use { it.readBytes() })
            assertEquals(1,writes)
        } finally {
            folder.deleteRecursively()
            assertEquals(1,resolver.delete(item,null,null))
        }
    }

    @Test fun recoversAConfirmedVisibleImageWhenTheVisibilityReplyIsLost() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val resolver=context.contentResolver
        val bytes=png(0xffc44952.toInt())
        val item=insertPending()
        try {
            assertFalse(StillPng.canConfirmGalleryVisibility(resolver,item))
            val receipt=StillPublication.saveGallery(bytes,StillOutputTarget(
                write={resolver.openOutputStream(item,"wt")},
                read={resolver.openInputStream(item)},
                publish={
                    assertEquals(1,resolver.update(item,ContentValues().apply {
                        put(MediaStore.Images.Media.IS_PENDING,0)
                    },null,null))
                    throw IOException("Injected failure after real MediaStore update")
                },
                discard={error("Must not delete the potentially visible item")},
            )) { StillPng.canConfirmGalleryVisibility(resolver,item) }
            assertEquals(StillPublication.Result.VERIFIED,receipt)
            assertTrue(StillPng.canConfirmGalleryVisibility(resolver,item))
            assertArrayEquals(bytes,checkNotNull(resolver.openInputStream(item)).use { it.readBytes() })
        } finally { resolver.delete(item,null,null) }
    }

    @Test fun productionGalleryWriterConfirmsItsExactVisibleImage() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val resolver=context.contentResolver
        val collection=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val filename="androidmocks-gallery-proof-"+UUID.randomUUID()+".png"
        val bytes=png(0xff589c39.toInt())
        fun exactItem():Uri? {
            val id=MediaStore.Images.Media._ID
            val name=MediaStore.Images.Media.DISPLAY_NAME
            val path=MediaStore.Images.Media.RELATIVE_PATH
            return checkNotNull(resolver.query(collection,arrayOf(id),"$name=? AND $path=?",
                arrayOf(filename,"Pictures/AndroidMocks/"),null)).use { rows ->
                if(!rows.moveToFirst()) null else {
                    val item=ContentUris.withAppendedId(collection,rows.getLong(0))
                    assertFalse("Synthetic output name must identify one item",rows.moveToNext())
                    item
                }
            }
        }
        assertNull(exactItem())
        try {
            val written=StillPng.writeGallery(context,filename,bytes)
            assertEquals(StillPublication.Result.VERIFIED,written.result)
            val item=checkNotNull(exactItem())
            val receipt=checkNotNull(written.image)
            assertEquals(ContentUris.parseId(item),ContentUris.parseId(receipt.uri))
            assertEquals(filename,receipt.name)
            assertTrue(StillPng.canConfirmGalleryVisibility(resolver,item))
            assertArrayEquals(bytes,checkNotNull(resolver.openInputStream(item)).use { it.readBytes() })
            val preview=checkNotNull(StillPng.previewPublishedGallery(resolver,receipt))
            try {
                assertEquals(2,preview.size.width)
                assertEquals(2,preview.size.height)
                assertEquals(0xff589c39.toInt(),preview.bitmap.getPixel(1,1))
            } finally { preview.bitmap.recycle() }

            // An external edit of that exact item is not an identical proof;
            // review must refuse it rather than read a sibling, write or delete.
            val modified=png(0xff9234a1.toInt())
            checkNotNull(resolver.openOutputStream(item,"wt")).use { it.write(modified) }
            assertNull(StillPng.previewPublishedGallery(resolver,receipt))
            assertArrayEquals(modified,checkNotNull(resolver.openInputStream(item)).use { it.readBytes() })
        } finally { exactItem()?.let { assertEquals(1,resolver.delete(it,null,null)) } }
    }

    @Test fun acknowledgedVisibleRowWithChangedBytesIsNotReportedSavedOrDeleted() {
        val resolver=InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val intended=png(0xffc44952.toInt())
        val changed=png(0xff307084.toInt())
        assertFalse(intended.contentEquals(changed))
        val item=insertPending()
        var publicationRequests=0
        var rollbackRequests=0
        try {
            val result=StillPublication.saveGallery(intended,StillOutputTarget(
                write={resolver.openOutputStream(item,"wt")},
                read={resolver.openInputStream(item)},
                publish={
                    publicationRequests++
                    makeVisible(item)
                    // Simulate an acknowledged provider changing the bytes at
                    // the visibility boundary, using this real disposable row.
                    checkNotNull(resolver.openOutputStream(item,"wt")).use { it.write(changed) }
                    true
                },
                discard={rollbackRequests++; StillPng.removePendingGalleryRow(resolver,item)},
            )) { StillPng.canConfirmGalleryVisibility(resolver,item) }
            assertEquals(StillPublication.Result.GALLERY_PUBLISH_UNCONFIRMED,result)
            assertEquals(1,publicationRequests)
            assertEquals(0,rollbackRequests)
            assertTrue(StillPng.canConfirmGalleryVisibility(resolver,item))
            assertArrayEquals(changed,checkNotNull(resolver.openInputStream(item)).use { it.readBytes() })
        } finally { assertEquals(1,resolver.delete(item,null,null)) }
    }

    @Test fun pendingGalleryCancellationRollsBackItsRowAndAFreshRetryCommitsExactBytes() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val resolver=context.contentResolver
        val sibling=insertPending()
        val pending=insertPending()
        val bytes=png(0xff589c39.toInt())
        val siblingBytes=png(0xff307084.toInt())
        var retry:Uri?=null
        try {
            checkNotNull(resolver.openOutputStream(sibling,"wt")).use { it.write(siblingBytes) }
            makeVisible(sibling)
            assertTrue(hasImageIncludingPending(resolver,pending))
            assertFalse(StillPng.canConfirmGalleryVisibility(resolver,pending))
            val attempt=PendingGalleryWrite()
            var updates=0
            val cancelled=StillPublication.saveGallery(bytes,StillOutputTarget(
                write={resolver.openOutputStream(pending,"wt")},
                read={object:java.io.FilterInputStream(checkNotNull(resolver.openInputStream(pending))) {
                    override fun close() {
                        super.close()
                        assertTrue(attempt.cancel())
                    }
                }},
                publish={updates++; false},
                discard={StillPng.removePendingGalleryRow(resolver,pending)},
            ),attempt) { error("No visible verification before a publication claim") }
            assertEquals(StillPublication.Result.CANCELLED,cancelled)
            assertEquals(0,updates)
            assertFalse(hasImageIncludingPending(resolver,pending))
            assertTrue(StillPng.canConfirmGalleryVisibility(resolver,sibling))
            assertArrayEquals(siblingBytes,checkNotNull(resolver.openInputStream(sibling)).use { it.readBytes() })

            val fresh=StillPng.writeGallery(context,"androidmocks-retry-${UUID.randomUUID()}.png",bytes)
            assertEquals(StillPublication.Result.VERIFIED,fresh.result)
            val receipt=checkNotNull(fresh.image)
            retry=receipt.uri
            assertNotEquals(ContentUris.parseId(sibling),ContentUris.parseId(receipt.uri))
            assertTrue(StillPng.canConfirmGalleryVisibility(resolver,receipt.uri))
            assertArrayEquals(bytes,checkNotNull(resolver.openInputStream(receipt.uri)).use { it.readBytes() })
        } finally {
            try { StillPng.removePendingGalleryRow(resolver,pending) }
            finally {
                retry?.let { assertEquals(1,resolver.delete(it,null,null)) }
                assertEquals(1,resolver.delete(sibling,null,null))
            }
        }
    }

    @Test fun uncertainGallerySaveRechecksOnlyItsExactVisibleImageWithoutWritingAgain() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val resolver=instrumentation.targetContext.contentResolver
        val bytes=png(0xff589c39.toInt())
        val changed=png(0xff307084.toInt())
        val created=insertPending()
        val sibling=insertPending()
        val project="exact-project"
        lateinit var holder:StillExportRetainer
        instrumentation.runOnMainSync { holder=StillExportRetainer() }
        var publications=0
        var rollbacks=0
        fun replace(uri:Uri,value:ByteArray) {
            checkNotNull(resolver.openOutputStream(uri,"wt")).use { it.write(value) }
        }
        fun waitForReview():GalleryStillReview.State {
            val deadline=SystemClock.elapsedRealtime()+8_000
            do {
                var state:GalleryStillReview.State?=null
                instrumentation.runOnMainSync { state=holder.galleryReview.state }
                if(state is GalleryStillReview.State.Ready || state===GalleryStillReview.State.Unavailable)
                    return checkNotNull(state)
                SystemClock.sleep(20)
            } while(SystemClock.elapsedRealtime()<deadline)
            error("Exact Gallery review did not finish")
        }
        try {
            replace(sibling,bytes)
            makeVisible(sibling)
            val identity=GalleryStillIdentity(created,"original.png",StillFormat.PNG,PublishedStillBytes(bytes))
            val attempt=PendingGalleryWrite()
            val receipt=GalleryStillWrite.exactRow(identity,bytes,StillOutputTarget(
                write={resolver.openOutputStream(created,"wt")},
                read={resolver.openInputStream(created)},
                publish={
                    publications++
                    makeVisible(created)
                    throw IOException("Injected lost visibility reply")
                },
                discard={rollbacks++; StillPng.removePendingGalleryRow(resolver,created)},
            ),attempt) { throw IOException("Injected temporary exact-row query failure") }
            assertEquals(StillPublication.Result.GALLERY_PUBLISH_UNCONFIRMED,receipt.result)
            assertNull(receipt.image)
            assertSame(identity,receipt.identity)
            assertTrue(StillPng.canConfirmGalleryVisibility(resolver,created))
            instrumentation.runOnMainSync {
                val token=holder.session.begin(identity.name,identity.format,StillDestination.GALLERY)
                assertTrue(holder.session.captured(token))
                assertTrue(holder.session.ready(token,bytes))
                assertSame(bytes,holder.session.galleryBytes())
                holder.markGalleryProject(project)
                holder.stageGallery(token,attempt)
                holder.finishGallery(token,receipt,R.string.still_gallery_publish_unconfirmed)
                assertNull(holder.galleryCheckFor("other-project"))
                holder.checkGallery(resolver,"other-project")
                assertNull(holder.galleryReview.state)
            }

            // A matching sibling must not hide overwritten bytes on the owned URI.
            replace(created,changed)
            instrumentation.runOnMainSync { holder.checkGallery(resolver,project) }
            assertSame(GalleryStillReview.State.Unavailable,waitForReview())
            instrumentation.runOnMainSync {
                assertEquals(R.string.still_gallery_publish_unconfirmed,holder.message)
                holder.galleryReview.dismiss()
            }
            assertArrayEquals(changed,checkNotNull(resolver.openInputStream(created)).use { it.readBytes() })
            assertArrayEquals(bytes,checkNotNull(resolver.openInputStream(sibling)).use { it.readBytes() })

            // Once the exact original bytes are readable again, the same action
            // recovers the verified result and a preview, without another save.
            replace(created,bytes)
            instrumentation.runOnMainSync { holder.checkGallery(resolver,project) }
            val ready=waitForReview() as GalleryStillReview.State.Ready
            try {
                assertEquals("original.png",ready.name)
                assertEquals(2,ready.preview.size.width)
                assertEquals(0xff589c39.toInt(),ready.preview.bitmap.getPixel(1,1))
                instrumentation.runOnMainSync {
                    assertEquals(R.string.still_saved,holder.message)
                    assertSame(identity,holder.galleryCheckFor(project))
                    holder.keepGalleryFor("other-project")
                    assertNull(holder.galleryCheckFor(project))
                    assertNull(holder.galleryReview.state)
                }
            } finally { ready.preview.bitmap.recycle() }
            assertEquals(1,publications)
            assertEquals(0,rollbacks)
            assertArrayEquals(bytes,checkNotNull(resolver.openInputStream(created)).use { it.readBytes() })
            assertArrayEquals(bytes,checkNotNull(resolver.openInputStream(sibling)).use { it.readBytes() })
        } finally {
            instrumentation.runOnMainSync { holder.dispose() }
            if(hasImageIncludingPending(resolver,created)) assertEquals(1,resolver.delete(created,null,null))
            if(hasImageIncludingPending(resolver,sibling)) assertEquals(1,resolver.delete(sibling,null,null))
        }
    }

    @Test fun reviewedGalleryImageCannotShareAfterPauseOrIfItsBytesChange() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val resolver=context.contentResolver
        val bytes=png(0xff589c39.toInt())
        val changed=png(0xff307084.toInt())
        val published=checkNotNull(StillPng.writeGallery(context,
            "androidmocks-share-proof-"+UUID.randomUUID()+".png",bytes).image)
        val installed=Any()
        val laterActivity=Any()
        val shares=(context.applicationContext as StudioApplication).stillShares
        lateinit var review:GalleryStillReview
        instrumentation.runOnMainSync { review=GalleryStillReview() }
        fun await(expected:()->Boolean) {
            val deadline=SystemClock.elapsedRealtime()+8_000
            do {
                var matched=false
                instrumentation.runOnMainSync { matched=expected() }
                if(matched) return
                SystemClock.sleep(20)
            } while(SystemClock.elapsedRealtime()<deadline)
            error("Gallery share did not reach its exact expected state")
        }
        try {
            instrumentation.runOnMainSync { review.open(resolver,published) {} }
            await { review.canShare }
            instrumentation.runOnMainSync {
                review.requestShare(resolver,shares,installed,published)
                assertTrue(review.state is GalleryStillReview.State.PreparingShare)
                review.revokeShare(installed)
                assertFalse("A revoked in-flight read can't be replaced until it drains",review.canShare)
                assertNull(review.takeShare(laterActivity,published))
            }
            await { review.canShare }
            instrumentation.runOnMainSync {
                assertNull(review.takeShare(installed,published))
                assertNull(review.takeShare(laterActivity,published))
            }
            checkNotNull(resolver.openOutputStream(published.uri,"wt")).use { it.write(changed) }
            instrumentation.runOnMainSync { review.requestShare(resolver,shares,laterActivity,published) }
            await { review.state===GalleryStillReview.State.Unavailable }
            instrumentation.runOnMainSync {
                assertNull(review.takeShare(laterActivity,published))
                assertFalse(review.canShare)
            }
            assertTrue(StillPng.canConfirmGalleryVisibility(resolver,published.uri))
            assertArrayEquals(changed,checkNotNull(resolver.openInputStream(published.uri)).use { it.readBytes() })
        } finally {
            instrumentation.runOnMainSync { review.dispose() }
            assertEquals(1,resolver.delete(published.uri,null,null))
        }
    }

    @Test fun rollbackRemovesOnlyItsStillPendingRow() {
        val resolver=InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val pending=insertPending()
        val visible=insertPending()
        val bytes=png(0xff3264a9.toInt())
        try {
            checkNotNull(resolver.openOutputStream(visible,"wt")).use { it.write(bytes) }
            makeVisible(visible)
            assertFalse(StillPng.removePendingGalleryRow(resolver,visible))
            assertTrue(StillPng.canConfirmGalleryVisibility(resolver,visible))
            assertArrayEquals(bytes,checkNotNull(resolver.openInputStream(visible)).use { it.readBytes() })
            assertTrue("Pending control must be included before rollback",hasImageIncludingPending(resolver,pending))
            assertTrue(StillPng.removePendingGalleryRow(resolver,pending))
            assertFalse("The exact pending row must no longer exist",hasImageIncludingPending(resolver,pending))
            assertTrue(StillPng.removePendingGalleryRow(resolver,pending))
        } finally {
            // Android denies a second delete after a scoped item disappears.
            // Do not issue a fresh raw delete to prove or clean an absent row.
            try { StillPng.removePendingGalleryRow(resolver,pending) }
            finally { assertEquals(1,resolver.delete(visible,null,null)) }
        }
    }

    @Suppress("DEPRECATION") // Android 10's supported include-pending query transport.
    private fun hasImageIncludingPending(resolver:ContentResolver,item:Uri):Boolean {
        val collection=MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val id=MediaStore.Images.Media._ID
        val selection="$id=?"
        val args=arrayOf(ContentUris.parseId(item).toString())
        val rows=if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.R) {
            resolver.query(collection,arrayOf(id),Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION,selection)
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,args)
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING,MediaStore.MATCH_INCLUDE)
            },null)
        } else resolver.query(MediaStore.setIncludePending(collection),arrayOf(id),selection,args,null)
        return checkNotNull(rows).use { it.moveToFirst() }
    }

    private fun makeVisible(item:Uri) {
        val resolver=InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        assertEquals(1,resolver.update(item,ContentValues().apply {
            put(MediaStore.Images.Media.IS_PENDING,0)
        },null,null))
    }

    private fun insertPending(name:String="androidmocks-commit-test-${UUID.randomUUID()}.png"):Uri {
        val resolver=InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        return checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME,name)
            put(MediaStore.Images.Media.MIME_TYPE,"image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/AndroidMocks")
            put(MediaStore.Images.Media.IS_PENDING,1)
        }))
    }

    private fun png(color:Int):ByteArray=ByteArrayOutputStream().use { out ->
        val bitmap=Bitmap.createBitmap(2,2,Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,out))
            out.toByteArray()
        } finally { bitmap.recycle() }
    }
}
