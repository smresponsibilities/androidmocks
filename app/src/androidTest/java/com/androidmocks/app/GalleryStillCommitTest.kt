package com.androidmocks.app

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** One disposable app-owned MediaStore row; no reads of the owner's photo library. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion=29)
class GalleryStillCommitTest {
    @Test fun recreatedStudioWaitsForOriginalProjectBeforePublishingItsEncodedStill() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val store=ProjectStore.get(context)
        val resolver=context.contentResolver
        val projectId="test-gallery-rotate-"+UUID.randomUUID()
        val blockerId="test-gallery-block-"+UUID.randomUUID()
        val name="AndroidMocks-rotate-"+UUID.randomUUID()+".png"
        val bytes=png(0xff59398e.toInt())
        val collection=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val field=MainActivity::class.java.getDeclaredField("exportHolder").apply { isAccessible=true }
        fun holder(activity:MainActivity)=field.get(activity) as StillExportRetainer
        fun exactRows():List<Uri> {
            val id=MediaStore.Images.Media._ID
            val title=MediaStore.Images.Media.DISPLAY_NAME
            val path=MediaStore.Images.Media.RELATIVE_PATH
            return checkNotNull(resolver.query(collection,arrayOf(id),"$title=? AND $path=?",
                arrayOf(name,"Pictures/AndroidMocks/"),null)).use { rows ->
                buildList { while(rows.moveToNext()) add(ContentUris.withAppendedId(collection,rows.getLong(0))) }
            }
        }

        val blocker=store.open(ProjectOpenRequest.DebugFixture(blockerId)).get(15,TimeUnit.SECONDS)
        val changed=checkNotNull(blocker.editorSession.edit(blocker.document) { it.edit(screenFit=ScreenFit.COVER.name) })
        val entered=CountDownLatch(1)
        val release=CountDownLatch(1)
        val saved=AtomicBoolean(false)
        try {
            ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java)
                .putExtra("studio_test_project",projectId)).use { scenario ->
                var opened=false
                val openDeadline=SystemClock.elapsedRealtime()+15_000
                do {
                    scenario.onActivity { opened=it.activeDocument?.projectId==projectId }
                    if(!opened) SystemClock.sleep(20)
                } while(!opened && SystemClock.elapsedRealtime()<openDeadline)
                assertTrue("Initial Studio project must open",opened)

                // ActivityScenario.recreate() resumes the old Activity first.
                // Have the encoder finish at the old Activity's actual pause
                // instead of letting that synthetic resume publish test bytes.
                val staged=AtomicBoolean(false)
                lateinit var retained:StillExportRetainer
                scenario.onActivity { original ->
                    retained=holder(original)
                    original.lifecycle.addObserver(LifecycleEventObserver { _,event ->
                        if(event==Lifecycle.Event.ON_PAUSE && !staged.get()) {
                            val token=retained.beginGallery(checkNotNull(original.activeDocument),name,StillFormat.PNG)
                            assertTrue(retained.session.captured(token))
                            assertTrue(retained.session.ready(token,bytes))
                            staged.set(true)
                        }
                    })
                }
                store.enqueueSave(blocker.editorSession,changed) { result ->
                    saved.set(result.isSuccess)
                    entered.countDown()
                    release.await(30,TimeUnit.SECONDS)
                }
                val flushed=store.flush(blockerId)
                try {
                    assertTrue("The real project-open lane must be held",entered.await(10,TimeUnit.SECONDS))
                    assertTrue(saved.get())
                    assertEquals(Lifecycle.State.RESUMED,scenario.state)
                    scenario.recreate()
                    scenario.onActivity {
                        assertTrue("The fixture must finish encoding during the original Activity's pause",staged.get())
                        assertNull(it.activeDocument)
                        assertSame(retained,holder(it))
                        assertEquals(StillExportSession.Stage.READY,retained.session.stage)
                        assertNull(retained.galleryCheckFor(projectId))
                    }
                    assertTrue("No Gallery row before restoring the exact project",exactRows().isEmpty())
                } finally { release.countDown() }
                flushed.get(15,TimeUnit.SECONDS).getOrThrow()

                var published:GalleryStillIdentity?=null
                val limit=SystemClock.elapsedRealtime()+20_000
                do {
                    scenario.onActivity {
                        if(it.activeDocument?.projectId==projectId) published=retained.galleryCheckFor(projectId)
                    }
                    if(published==null) SystemClock.sleep(25)
                } while(published==null && SystemClock.elapsedRealtime()<limit)
                val image=checkNotNull(published) { "The original project must release the retained exact still" }
                assertEquals(listOf(ContentUris.parseId(image.uri)),exactRows().map(ContentUris::parseId))
                assertArrayEquals(bytes,StillPng.readPublishedGallery(resolver,image))
                scenario.onActivity {
                    assertEquals(R.string.still_saved,retained.message)
                    assertEquals(StillExportSession.Stage.IDLE,retained.session.stage)
                    assertNull(retained.galleryCheckFor(blockerId))
                }
            }
        } finally {
            release.countDown()
            for(item in exactRows()) resolver.delete(item,null,null)
            val checkpoint=(context.applicationContext as StudioApplication).galleryStillCheckpoint
            checkpoint.forProject(projectId)?.let(checkpoint::forgetIfCurrent)
            store.delete(projectId).get(15,TimeUnit.SECONDS)
            store.delete(blockerId).get(15,TimeUnit.SECONDS)
        }
    }

    @Test fun cancelledStudioFilesAttemptKeepsGalleryReviewWithoutRegrantingShare() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val resolver=context.contentResolver
        val store=ProjectStore.get(context)
        val id="test-alternate-"+UUID.randomUUID()
        val name="AndroidMocks-alternate-"+UUID.randomUUID()+".png"
        val folder=kotlin.io.path.createTempDirectory(context.cacheDir.toPath(),"alternate-still").toFile()
        val expected=png(0xff203a60.toInt())
        var cleanupRow:Uri?=null
        var failure:Throwable?=null
        try {
            val written=StillPng.writeGallery(context,name,expected)
            cleanupRow=written.identity?.uri
            val saved=checkNotNull(written.image)
            val field=MainActivity::class.java.getDeclaredField("exportHolder").apply { isAccessible=true }
            fun holder(activity:MainActivity)=field.get(activity) as StillExportRetainer
            val launch=Intent(context,MainActivity::class.java).putExtra("studio_test_project",id)
            ActivityScenario.launch<MainActivity>(launch).use { scenario ->
                val touch=VerifiedStudioTouch(instrumentation.uiAutomation,context)
                touch.tap(R.string.studio_export,StudioActionId.EXPORT)
                scenario.onActivity {
                    assertEquals(id,it.activeDocument?.projectId)
                    holder(it).restoreGalleryCheck(id,saved)
                }
                val check=touch.tapInWindow(R.string.still_gallery_check,StudioActionId.REVIEW_GALLERY)
                touch.awaitVisibleLabel(StudioActionId.REVIEW_IMAGE,context.getString(R.string.still_gallery_review_preview),check.windowId)
                touch.assertActionable(R.string.still_gallery_share,StudioActionId.SHARE_REVIEW)
                touch.tapInWindow(R.string.still_gallery_review_close,StudioActionId.CLOSE_REVIEW,check.windowId)

                val androidRequest=AtomicReference<Intent>()
                val requestArrived=CountDownLatch(1)
                val unexpectedChooser=AtomicBoolean(false)
                // The user's actual Studio control launches Android's CreateDocument
                // contract. Inject the cancelled OS result; don't grant any URI,
                // write any document, choose a recipient or touch their files.
                val monitor=object:Instrumentation.ActivityMonitor() {
                    override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                        if(intent.action==Intent.ACTION_CHOOSER) {
                            unexpectedChooser.set(true)
                            return Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null)
                        }
                        if(intent.action!=Intent.ACTION_CREATE_DOCUMENT) return null
                        androidRequest.set(Intent(intent))
                        requestArrived.countDown()
                        return Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null)
                    }
                }
                instrumentation.addMonitor(monitor)
                try {
                    touch.tap(R.string.studio_export,StudioActionId.EXPORT)
                    val files=touch.tapInWindow(R.string.still_save_to_files,StudioActionId.SAVE_FILES)
                    assertTrue("Studio must launch the real CreateDocument contract",requestArrived.await(15,TimeUnit.SECONDS))
                    // Android increments ActivityMonitor.hits only after
                    // onStartActivity returns, after its latch was signalled.
                    instrumentation.waitForIdleSync()
                    val request=checkNotNull(androidRequest.get())
                    assertEquals("image/png",request.type)
                    assertTrue(checkNotNull(request.getStringExtra(Intent.EXTRA_TITLE)).endsWith(".png"))
                    assertNull(request.data)
                    assertEquals(1,monitor.hits)
                    touch.awaitVisibleLabel(StudioActionId.EXPORT_STATUS,context.getString(R.string.still_files_cancelled),files.windowId)
                    scenario.onActivity {
                        assertSame(saved,holder(it).galleryCheckFor(id))
                        assertNull("The earlier chooser authority is not reusable",holder(it).galleryShareFor(id))
                        assertNull("No Gallery read until explicit review",holder(it).galleryReview.state)
                    }
                    val recheck=touch.tapInWindow(R.string.still_gallery_check_previous,StudioActionId.REVIEW_GALLERY,files.windowId)
                    touch.awaitVisibleLabel(StudioActionId.REVIEW_DIMENSIONS,context.getString(R.string.still_gallery_review_size,2,2),recheck.windowId)
                    touch.assertActionable(R.string.still_gallery_share,StudioActionId.SHARE_REVIEW)
                    scenario.onActivity {
                        assertSame(saved,holder(it).galleryShareFor(id))
                        assertEquals(id,it.activeDocument?.projectId)
                    }
                    assertFalse("Checking the exact prior image does not start sharing",unexpectedChooser.get())
                    assertArrayEquals(expected,StillPng.readPublishedGallery(resolver,saved))
                } finally { instrumentation.removeMonitor(monitor) }
            }
        } catch(error:Throwable) {
            failure=error
            throw error
        } finally {
            try { store.delete(id).get(15,TimeUnit.SECONDS) }
            catch(cleanup:Throwable) {
                if(failure==null) {
                    failure=cleanup
                    throw cleanup
                }
                failure.addSuppressed(cleanup)
            } finally { cleanupGalleryFixture(resolver,listOfNotNull(cleanupRow),folder,failure) }
        }
    }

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
        var assertionFailure:Throwable?=null
        try {
            val result=StillPublication.saveGallery(bytes,StillOutputTarget(
                write={resolver.openOutputStream(item,"wt")},read={resolver.openInputStream(item)},
                publish={
                    writes++
                    makeVisible(item)
                    throw IOException("Lost reply after visibility changed")
                },
                discard={error("Never discard a possibly visible image")},
                prepareCheckpoint={
                    assertFalse(StillPng.canConfirmGalleryVisibility(resolver,item))
                    GalleryStillCheckpoint(folder).stage(entry)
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
        } catch (failure:Throwable) {
            assertionFailure=failure
            throw failure
        } finally {
            cleanupGalleryFixture(resolver,listOf(item),folder,assertionFailure)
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

    @Test fun cancellingAfterGalleryRecoveryDraftKeepsEarlierStillAndRetryVerifiable() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val resolver=context.contentResolver
        val folder=java.nio.file.Files.createTempDirectory(context.noBackupFilesDir.toPath(),"gallery-cancel-draft-").toFile()
        val checkpoint=GalleryStillCheckpoint(folder)
        val project="GalleryCancelDraftFixture"
        val original=png(0xff307084.toInt())
        val next=png(0xff589c39.toInt())
        val syntheticRows=linkedSetOf<Uri>()
        var assertionFailure:Throwable?=null
        lateinit var firstAfterCancel:ByteArray
        lateinit var firstAfterRetry:ByteArray
        lateinit var retryVisible:ByteArray
        fun stage(row:GalleryStillIdentity):GalleryStillCheckpoint.Prepared {
            syntheticRows.add(row.uri)
            return checkpoint.stage(GalleryStillCheckpoint.Entry(project,row.uri.toString(),row.name,row.format,row.proof))
        }
        fun recovered():GalleryStillIdentity {
            val saved=checkNotNull(GalleryStillCheckpoint(folder).forProject(project))
            return GalleryStillIdentity(saved.uri.toUri(),saved.name,saved.format,saved.proof)
        }
        fun name()="AndroidMocks-${UUID.randomUUID()}.png"
        try {
            val first=checkNotNull(StillPng.writeGallery(context,name(),original,prepareCheckpoint=::stage).image)
            assertEquals(first.uri,recovered().uri)
            val cancelled=PendingGalleryWrite()
            var retired:Uri?=null
            val result=StillPng.writeGallery(context,name(),next,attempt=cancelled,prepareCheckpoint={ row ->
                retired=row.uri
                val draft=stage(row)
                assertFalse(StillPng.canConfirmGalleryVisibility(resolver,row.uri))
                assertEquals(first.uri,recovered().uri)
                assertTrue(cancelled.cancel())
                draft
            })
            assertEquals(StillPublication.Result.CANCELLED,result.result)
            assertNull(result.identity)
            val removed=checkNotNull(retired)
            assertFalse(hasImageIncludingPending(resolver,removed))
            // A rolled-back row no longer carries an item grant. Do not
            // issue a second delete against a URI just proved absent.
            assertTrue(syntheticRows.remove(removed))
            val previous=recovered()
            assertEquals(first.uri,previous.uri)
            assertNull(GalleryStillCheckpoint(folder).forProject("UnrelatedFixture"))
            firstAfterCancel=checkNotNull(StillPng.readPublishedGallery(resolver,previous))
            assertArrayEquals(original,firstAfterCancel)

            val retry=checkNotNull(StillPng.writeGallery(context,name(),next,prepareCheckpoint=::stage).image)
            assertNotEquals(first.uri,retry.uri)
            assertEquals(retry.uri,recovered().uri)
            retryVisible=checkNotNull(StillPng.readPublishedGallery(resolver,recovered()))
            firstAfterRetry=checkNotNull(StillPng.readPublishedGallery(resolver,first))
            assertArrayEquals(next,retryVisible)
            assertArrayEquals(original,firstAfterRetry)
        } catch (failure:Throwable) {
            assertionFailure=failure
            throw failure
        } finally {
            cleanupGalleryFixture(resolver,syntheticRows,folder,assertionFailure)
        }
        // Only this test's 2×2 synthetic PNGs, written after native read-back
        // assertions and all exact-row cleanup. No URI, image from the user or
        // project metadata is exported. The host computes independent digests.
        val evidence=java.io.File(context.cacheDir,"gallery-retry-proof")
        check(evidence.mkdir() || evidence.isDirectory)
        for((name,bytes) in mapOf(
            "first-expected.png" to original,
            "first-after-cancel.png" to firstAfterCancel,
            "first-after-retry.png" to firstAfterRetry,
            "retry-expected.png" to next,
            "retry-visible.png" to retryVisible,
        )) {
            check(bytes.size in 45..4096)
            java.io.File(evidence,name).writeBytes(bytes)
        }
        java.io.File(evidence,"completed.txt").writeText(
            "cancelledRowAbsent=true\npreviousOnlyForOriginalProject=true\nfixtureRowsCleaned=true\n")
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
                val token=holder.beginGallery(ProjectDocument.empty(project),identity.name,identity.format)
                assertTrue(holder.session.captured(token))
                assertTrue(holder.session.ready(token,bytes))
                assertSame(bytes,checkNotNull(holder.takeGallery(ProjectDocument.empty(project),false)).bytes)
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
    /** Only row URIs created by this synthetic fixture are eligible here.
     * The system scanner can finish row removal while the provider handles
     * delete, leaving its count at zero. Prove exact absence independently. */
    private fun cleanupGalleryFixture(resolver:ContentResolver,rows:Iterable<Uri>,folder:java.io.File,
        assertionFailure:Throwable?) {
        var cleanupFailure:Throwable?=null
        fun clean(action:()->Unit) {
            runCatching(action).exceptionOrNull()?.let { failure ->
                cleanupFailure?.addSuppressed(failure) ?: run { cleanupFailure=failure }
            }
        }
        for(row in rows) clean {
            if(hasImageIncludingPending(resolver,row)) {
                assertTrue("Cleanup may affect at most this exact synthetic item",resolver.delete(row,null,null) in 0..1)
                assertFalse("Synthetic image still exists, including pending rows",hasImageIncludingPending(resolver,row))
            }
        }
        clean { assertTrue("Private Gallery fixture must be deleted",folder.deleteRecursively()) }
        cleanupFailure?.let { failure ->
            assertionFailure?.addSuppressed(failure) ?: throw failure
        }
    }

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
