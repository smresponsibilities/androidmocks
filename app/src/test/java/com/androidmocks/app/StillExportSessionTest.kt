package com.androidmocks.app
import org.junit.Assert.*
import org.junit.Test
class StillExportSessionTest {
    private val source=ProjectDocument.empty("original-project")

    @Test fun configurationChangeCancelsOnlyNativeCapture() {
        val state=StillExportSession()
        val old=state.begin("old.png",source=source)
        assertTrue(state.cancelCapture()); assertFalse(state.captured(old))
        val token=state.begin("new.png",source=source)
        assertTrue(state.captured(token)); assertFalse(state.cancelCapture())
        assertTrue(state.ready(token,byteArrayOf(1,2,3))); assertFalse(state.cancelCapture())
        val request=checkNotNull(state.launchPicker(source,false))
        assertNull(state.launchPicker(source,false)); assertFalse(state.cancelCapture())
        assertArrayEquals(byteArrayOf(1,2,3),state.documentBytes(request,source,false))
        assertNull(state.documentBytes(request,source,false))
        assertNull(state.filesRequest)
        assertFalse(state.finish(old)); assertTrue(state.finish(token)); assertEquals(StillExportSession.Stage.IDLE,state.stage)
    }
    @Test fun jpegIdentitySurvivesRetainedPickerAndRejectsWrongFormat() {
        val state=StillExportSession()
        assertThrows(IllegalArgumentException::class.java) { state.begin("wrong.png",StillFormat.JPEG,source=source) }
        assertEquals(StillExportSession.Stage.IDLE,state.stage)
        val token=state.begin("image.jpg",StillFormat.JPEG,source=source)
        assertEquals(StillFormat.JPEG,state.format)
        assertTrue(state.captured(token))
        assertTrue(state.ready(token,byteArrayOf(4,5,6)))
        val request=checkNotNull(state.launchPicker(source,false))
        assertEquals(StillFormat.JPEG,request.format)
        assertEquals("image.jpg",request.name)
        assertNull(state.documentBytes(StillFilesRequest(token,StillFormat.PNG,"wrong.png"),source,false))
        assertEquals(StillExportSession.Stage.PICKER,state.stage)
        assertSame(request,state.filesRequest)
        assertArrayEquals(byteArrayOf(4,5,6),state.documentBytes(request,source,false))
        assertTrue(state.finish(token))
        assertEquals(StillFormat.PNG,state.format)
    }
    @Test fun oldFilesResultCannotConsumeANewSameFormatPayload() {
        fun picker(b: Byte): Pair<StillExportSession,StillFilesRequest> {
            val s=StillExportSession()
            val token=s.begin("mockup.png",source=source)
            assertTrue(s.captured(token))
            assertTrue(s.ready(token,byteArrayOf(b)))
            return s to checkNotNull(s.launchPicker(source,false))
        }
        val (retired,olderRequest)=picker(1)
        val (current,newRequest)=picker(2)
        assertEquals(retired.generation,current.generation)
        assertEquals(olderRequest.format,newRequest.format)
        assertNotEquals(olderRequest.key,newRequest.key)
        assertNull("Format and generation do not authorize another request",current.documentBytes(olderRequest,source,false))
        assertEquals(StillExportSession.Stage.PICKER,current.stage)
        assertArrayEquals(byteArrayOf(2),current.documentBytes(newRequest,source,false))
        assertNull(current.documentBytes(newRequest,source,false))
    }

    @Test fun onlyConfigurationRetentionKeepsTheTicketAndSavedKeysContainNoPayloadOrUri() {
        val retained=StillExportSession()
        val output=retained.begin("mock.png",source=source)
        assertTrue(retained.captured(output))
        assertTrue(retained.ready(output,byteArrayOf(71,82)))
        val ticket=checkNotNull(retained.launchPicker(source,false))
        assertSame(ticket,retained.filesRequest)
        val forged=StillFilesRequest(ticket.generation,ticket.format,ticket.name)
        assertFalse(retained.ownsDocument(forged))
        val older=List(12) { StillFilesRequest(output,StillFormat.PNG,"older.png").key }
        val keys=StillFilesRequest.restorableKeys(listOf(ticket.key,"content://fixture/untrusted")+older,ticket.key)
        assertEquals(8,keys.size)
        assertEquals(ticket.key,keys.last())
        assertTrue(keys.none { it.contains("content:") || it.contains("mock.png") })
        val afterProcessDeath=StillExportSession()
        assertNull(afterProcessDeath.filesRequest)
        assertNull(afterProcessDeath.documentBytes(ticket,source,false))
        assertSame(ticket,retained.filesRequest)
        assertArrayEquals(byteArrayOf(71,82),retained.documentBytes(ticket,source,false))
        assertNull(retained.filesRequest)
    }

    @Test fun jpegCannotRequestTransparentCapture() {
        assertFalse(StillFormat.JPEG.allowsTransparency(true))
        assertFalse(StillFormat.JPEG.allowsTransparency(false))
        assertTrue(StillFormat.PNG.allowsTransparency(true))
        assertFalse(StillFormat.PNG.allowsTransparency(false))
    }
    @Test fun readyShareCanOnlyBeConsumedOnceAndNeverOpensADocumentPicker() {
        val state=StillExportSession()
        val token=state.begin("image.jpg",StillFormat.JPEG,StillDestination.SHARE,source=source)
        assertTrue(state.captured(token))
        assertFalse(state.ready(token,byteArrayOf(2)))
        var discarded=0
        val file=java.io.File("fixture.jpg")
        val prepared=PreparedStillShare(file,StillFormat.JPEG,1_000) { discarded++ }
        assertFalse(state.readyShare(token-1,prepared))
        assertTrue(state.readyShare(token,prepared))
        assertFalse(state.cancelCapture()) // retained on recreation
        assertNull(state.launchPicker(source,false))
        assertNull(state.documentBytes(StillFilesRequest(token,StillFormat.JPEG,"not-a-doc.jpg"),source,false))
        assertSame(prepared,state.takeShare(source,false,true))
        assertNull(state.takeShare(source,false,true))
        assertTrue(state.finish(token))
        assertEquals(0,discarded) // Published ticket belongs to the receiving application.
        assertEquals(StillDestination.DOCUMENT,state.destination)
    }

    @Test fun abandoningReadyShareDiscardsItAndGalleryCannotTakeIt() {
        val state=StillExportSession()
        val token=state.begin("image.png",StillFormat.PNG,StillDestination.SHARE,source=source)
        assertTrue(state.captured(token))
        val wrong=PreparedStillShare(java.io.File("wrong.jpg"),StillFormat.JPEG,1_000) {}
        assertFalse(state.readyShare(token,wrong))
        var discarded=0
        val ticket=PreparedStillShare(java.io.File("fixture.png"),StillFormat.PNG,1_000) { discarded++ }
        assertTrue(ticket.availableAt(1_000))
        assertFalse(ticket.availableAt(999))
        assertFalse(ticket.availableAt(1_000+StillShareCache.TTL_MS))
        assertTrue(state.readyShare(token,ticket))
        assertFalse(state.finish(token-1))
        assertTrue(state.finish(token))
        assertFalse(state.finish(token))
        assertEquals(1,discarded)
        val gallery=state.begin("next.png",StillFormat.PNG,StillDestination.GALLERY,source)
        assertTrue(state.captured(gallery))
        assertFalse(state.readyShare(gallery,ticket))
        assertNull(state.launchPicker(source,false))
        assertNull(state.takeShare(source,false,true))
        assertEquals(1,discarded)
    }
    @Test fun preparationCancellationDrainsOldCaptureBeforeAnotherExportCanBegin() {
        for (target in StillDestination.entries) {
            val state = StillExportSession()
            val old = state.begin("old.png",output=target,source=source)
            assertTrue(state.canCancelPreparation)
            assertEquals(StillExportSession.Cancel.DRAINING,state.cancelPreparation())
            assertTrue(state.cancellationPending)
            assertFalse(state.canCancelPreparation)
            assertEquals(StillExportSession.Cancel.REFUSED,state.cancelPreparation())
            assertFalse(state.captured(old))
            assertThrows(IllegalStateException::class.java) { state.begin("next.png",source=source) }
            assertTrue(state.finish(old))
            assertFalse(state.cancellationPending)
            val next = state.begin("next.png",source=source)
            assertFalse(state.captured(old))
            assertFalse(state.finish(old))
            assertTrue(state.captured(next))
        }
    }

    @Test fun cancellingEncodingNeverPreparesGalleryFilesOrShareDestination() {
        for (target in StillDestination.entries) {
            val state=StillExportSession()
            val token=state.begin("image.png",output=target,source=source)
            assertTrue(state.captured(token))
            assertEquals(StillExportSession.Cancel.DRAINING,state.cancelPreparation())
            assertFalse(state.ready(token,byteArrayOf(1,2,3)))
            val prepared=PreparedStillShare(java.io.File("prepared.png"),StillFormat.PNG,1000) {}
            assertFalse(state.readyShare(token,prepared))
            assertSame(StillExportSession.GalleryHandoff.NotReady,state.takeGallery(source,false))
            assertNull(state.takeShare(source,false,true))
            assertNull(state.launchPicker(source,false))
            assertTrue(state.finish(token))
        }
    }

    @Test fun galleryRequiresOwnerHandoffAndPreparationCanBeDiscardedBeforeIt() {
        val state=StillExportSession()
        val abandoned=state.begin("cancelled.png",output=StillDestination.GALLERY,source=source)
        assertTrue(state.captured(abandoned))
        assertSame(StillExportSession.GalleryHandoff.NotReady,state.takeGallery(source,false))
        val bytes=byteArrayOf(7,8,9)
        assertTrue(state.ready(abandoned,bytes))
        assertNull(state.launchPicker(source,false))
        assertNull(state.takeShare(source,false,true))
        assertSame(StillExportSession.GalleryHandoff.WaitingForProject,state.takeGallery(null,true))
        assertEquals(StillExportSession.Cancel.DISCARDED,state.cancelPreparation())
        assertSame(StillExportSession.GalleryHandoff.NotReady,state.takeGallery(source,false))
        assertEquals(StillExportSession.Stage.IDLE,state.stage)
        val publish=state.begin("publish.png",output=StillDestination.GALLERY,source=source)
        assertTrue(state.captured(publish))
        assertTrue(state.ready(publish,bytes))
        val owned=state.takeGallery(source,false) as StillExportSession.GalleryHandoff.Publish
        assertSame(bytes,owned.bytes)
        assertEquals(source.projectId,owned.projectId)
        assertEquals(StillExportSession.Stage.PUBLISHING,state.stage)
        assertEquals(StillExportSession.Cancel.REFUSED,state.cancelPreparation())
        assertSame(StillExportSession.GalleryHandoff.NotReady,state.takeGallery(source,false))
        assertFalse(state.finish(abandoned))
        assertTrue(state.finish(publish))
    }

    @Test fun encodedStillWaitsForTheSameProjectAcrossActivityRestoration() {
        val state=StillExportSession()
        val bytes=byteArrayOf(2,7,1,8)
        val token=state.begin("paused-pose.jpg",StillFormat.JPEG,StillDestination.GALLERY,source)
        assertTrue(state.captured(token))
        assertTrue(state.ready(token,bytes))
        for(loadingId in listOf(null,source,ProjectDocument.empty("other-project"),null)) {
            assertSame(StillExportSession.GalleryHandoff.WaitingForProject,state.takeGallery(loadingId,true))
            assertEquals(StillExportSession.Stage.READY,state.stage)
            assertTrue(state.canCancelPreparation)
        }
        val publish=state.takeGallery(source,false) as StillExportSession.GalleryHandoff.Publish
        assertEquals(source.projectId,publish.projectId)
        assertEquals(token,publish.generation)
        assertEquals("paused-pose.jpg",publish.name)
        assertEquals(StillFormat.JPEG,publish.format)
        assertSame(bytes,publish.bytes)
        assertSame(StillExportSession.GalleryHandoff.NotReady,state.takeGallery(source,false))
        assertTrue(state.finish(token))
    }

    @Test fun differentOrMissingRestoredProjectPermanentlyRetiresTheOldGalleryPayload() {
        for(resolved in listOf(null,ProjectDocument.empty("other-project"))) {
            val state=StillExportSession()
            val old=state.begin("old.png",output=StillDestination.GALLERY,source=source)
            assertTrue(state.captured(old))
            assertTrue(state.ready(old,byteArrayOf(1)))
            assertSame(StillExportSession.GalleryHandoff.DifferentSource,state.takeGallery(resolved,false))
            assertEquals(StillExportSession.Stage.IDLE,state.stage)
            assertFalse(state.ready(old,byteArrayOf(1)))
            assertSame(StillExportSession.GalleryHandoff.NotReady,state.takeGallery(source,false))
            val fresh=state.begin("fresh.png",output=StillDestination.GALLERY,source=source)
            assertTrue(state.captured(fresh))
            assertTrue(state.ready(fresh,byteArrayOf(2)))
            val publish=state.takeGallery(source,false) as StillExportSession.GalleryHandoff.Publish
            assertEquals(fresh,publish.generation)
            assertArrayEquals(byteArrayOf(2),publish.bytes)
        }
    }

    @Test fun everyDestinationRefusesEncodingFromAnotherSceneWithTheSameName() {
        val original=source.copy(screenMedia=ProjectMedia("a".repeat(64),"image/png",8,8,72))
        val sameName=listOf(
            original.edit(scene=original.scene.copy(lighting=com.androidmocks.model.StudioLighting.WARM)),
            original.copy(scene=original.scene.copy(background=com.androidmocks.model.StudioBackground.IVORY)),
            original.copy(screenMedia=ProjectMedia("b".repeat(64),"image/png",8,8,72)),
        )
        for(other in sameName) for(destination in StillDestination.entries) {
            assertEquals(original.projectId,other.projectId)
            val session=StillExportSession()
            val token=session.begin("private.png",output=destination,source=original)
            assertTrue(session.captured(token))
            val payload=byteArrayOf(61,82)
            var discarded=0
            if(destination==StillDestination.SHARE) {
                assertTrue(session.readyShare(token,PreparedStillShare(
                    java.io.File("private.png"),StillFormat.PNG,1_000) { discarded++ }))
            } else assertTrue(session.ready(token,payload))
            val reopened=original.copy(scene=original.scene.copy())
            assertNotSame(original,reopened)
            assertEquals(StillExportSession.SourceAccess.MATCHED,session.sourceAccess(reopened,false))
            assertEquals(StillExportSession.SourceAccess.WAITING,session.sourceAccess(other,true))
            assertEquals(StillExportSession.SourceAccess.RETIRED,session.sourceAccess(other,false))
            when(destination) {
                StillDestination.DOCUMENT -> {
                    val grant=checkNotNull(session.launchPicker(reopened,false))
                    assertNull(session.documentBytes(grant,other,false))
                    assertTrue(session.ownsDocument(grant))
                    assertTrue(session.finish(token))
                    assertTrue(!session.ownsDocument(grant))
                    assertNull(session.documentBytes(grant,reopened,false))
                }
                StillDestination.SHARE -> {
                    assertNull(session.takeShare(other,false,true))
                    assertTrue(session.finish(token))
                    assertEquals(1,discarded)
                    assertNull(session.takeShare(reopened,false,true))
                }
                StillDestination.GALLERY -> {
                    assertSame(StillExportSession.GalleryHandoff.DifferentSource,session.takeGallery(other,false))
                    assertEquals(StillExportSession.Stage.IDLE,session.stage)
                    assertSame(StillExportSession.GalleryHandoff.NotReady,session.takeGallery(reopened,false))
                }
            }
        }
    }

    @Test fun everyDestinationRequiresAnOriginatingProject() {
        for(target in StillDestination.entries) {
            val state=StillExportSession()
            for(id in listOf(""," ")) {
                assertThrows(IllegalArgumentException::class.java) {
                    state.begin("image.png",output=target,source=ProjectDocument.empty(id))
                }
                assertEquals(StillExportSession.Stage.IDLE,state.stage)
            }
        }
    }

    @Test fun retainedShareCannotOpenAChooserWhileLoadingOrForAnotherProject() {
        val state=StillExportSession()
        val share=state.begin("share.png",output=StillDestination.SHARE,source=source)
        assertTrue(state.captured(share))
        var discarded=0
        val prepared=PreparedStillShare(java.io.File("prepared.png"),StillFormat.PNG,1000) { discarded++ }
        assertTrue(state.readyShare(share,prepared))
        assertNull(state.takeShare(source,true,true))
        assertNull(state.takeShare(null,false,true))
        assertNull(state.takeShare(ProjectDocument.empty("different-project"),false,true))
        assertEquals(StillExportSession.SourceAccess.RETIRED,state.sourceAccess(ProjectDocument.empty("different-project"),false))
        assertEquals(StillExportSession.Stage.READY,state.stage)
        assertTrue(state.finish(share))
        assertEquals(1,discarded)
        assertNull(state.takeShare(source,false,true))
    }

    @Test fun directShareCannotHandOffWithoutCurrentActivityAuthority() {
        val state=StillExportSession()
        val token=state.begin("share.png",output=StillDestination.SHARE,source=source)
        assertTrue(state.captured(token))
        val prepared=PreparedStillShare(java.io.File("prepared.png"),StillFormat.PNG,1000) {}
        assertTrue(state.readyShare(token,prepared))
        assertNull(state.takeShare(source,false,false))
        assertEquals(StillExportSession.Stage.READY,state.stage)
        assertNull(state.takeShare(ProjectDocument.empty("other-project"),false,true))
        assertSame(prepared,state.takeShare(source,false,true))
        assertEquals(StillExportSession.Cancel.REFUSED,state.revokeDirectShare())
        assertNull(state.takeShare(source,false,true))
    }

    @Test fun revokedPaneCannotRepairAnOldShareAfterFocusReturns() {
        for(stage in listOf(StillExportSession.Stage.CAPTURING,StillExportSession.Stage.ENCODING,StillExportSession.Stage.READY)) {
            val state=StillExportSession()
            val token=state.begin("old.png",output=StillDestination.SHARE,source=source)
            var discarded=0
            val old=PreparedStillShare(java.io.File("old.png"),StillFormat.PNG,1000) { discarded++ }
            if(stage!=StillExportSession.Stage.CAPTURING) assertTrue(state.captured(token))
            if(stage==StillExportSession.Stage.READY) assertTrue(state.readyShare(token,old))
            assertEquals(stage,state.stage)
            if(stage==StillExportSession.Stage.READY) {
                assertEquals(StillExportSession.Cancel.DISCARDED,state.revokeDirectShare())
                assertEquals(1,discarded)
                assertEquals(StillExportSession.Stage.IDLE,state.stage)
            } else {
                assertEquals(StillExportSession.Cancel.DRAINING,state.revokeDirectShare())
                assertTrue(state.cancellationPending)
                assertFalse(state.captured(token))
                assertFalse(state.readyShare(token,old))
                assertThrows(IllegalStateException::class.java) { state.begin("fresh.png",source=source) }
                assertTrue(state.finish(token))
            }
            assertEquals(StillExportSession.Cancel.REFUSED,state.revokeDirectShare())
            assertNull(state.takeShare(source,false,true))
            val fresh=state.begin("fresh.png",output=StillDestination.SHARE,source=source)
            assertTrue(state.captured(fresh))
            assertFalse(state.readyShare(token,old))
            val freshFile=PreparedStillShare(java.io.File("fresh.png"),StillFormat.PNG,1000) {}
            assertTrue(state.readyShare(fresh,freshFile))
            assertSame(freshFile,state.takeShare(source,false,true))
            assertEquals(if(stage==StillExportSession.Stage.READY) 1 else 0,discarded)
        }
    }

    @Test fun shareFocusRevocationDoesNotTouchFilesOrGallery() {
        for(destination in listOf(StillDestination.DOCUMENT,StillDestination.GALLERY)) {
            val state=StillExportSession()
            val token=state.begin("ready.png",output=destination,source=source)
            val payload=byteArrayOf(2,7,1)
            assertTrue(state.captured(token))
            assertTrue(state.ready(token,payload))
            assertEquals(StillExportSession.Cancel.REFUSED,state.revokeDirectShare())
            if(destination==StillDestination.DOCUMENT) {
                val request=checkNotNull(state.launchPicker(source,false))
                assertEquals(StillExportSession.Cancel.REFUSED,state.revokeDirectShare())
                assertSame(payload,state.documentBytes(request,source,false))
            } else {
                val publication=state.takeGallery(source,false) as StillExportSession.GalleryHandoff.Publish
                assertSame(payload,publication.bytes)
            }
        }
    }

    @Test fun pendingShareCannotCrossWindowModeInEitherDirection() {
        for(fromSplit in listOf(false,true)) {
            val state=StillExportSession()
            val token=state.begin("old.png",output=StillDestination.SHARE,source=source,
                directShareMultiWindow=fromSplit)
            assertEquals(StillExportSession.Cancel.REFUSED,state.revokeDirectShareIfWindowModeChanged(fromSplit))
            assertTrue(state.captured(token))
            assertEquals(StillExportSession.Cancel.DRAINING,state.revokeDirectShareIfWindowModeChanged(!fromSplit))
            assertEquals(StillExportSession.Cancel.REFUSED,state.revokeDirectShareIfWindowModeChanged(fromSplit))
            val old=PreparedStillShare(java.io.File("old.png"),StillFormat.PNG,1000) {}
            assertFalse(state.readyShare(token,old))
            assertTrue(state.finish(token))
            assertNull(state.takeShare(source,false,true))
            val fresh=state.begin("fresh.png",output=StillDestination.SHARE,source=source,
                directShareMultiWindow=!fromSplit)
            assertTrue(state.captured(fresh))
            var discarded=0
            val copy=PreparedStillShare(java.io.File("fresh.png"),StillFormat.PNG,1000) { discarded++ }
            assertTrue(state.readyShare(fresh,copy))
            assertNull(state.takeShare(source,false,true,inMultiWindow=fromSplit))
            assertEquals(StillExportSession.Stage.READY,state.stage)
            assertEquals(StillExportSession.Cancel.REFUSED,state.revokeDirectShareIfWindowModeChanged(!fromSplit))
            assertEquals(StillExportSession.Cancel.DISCARDED,state.revokeDirectShareIfWindowModeChanged(fromSplit))
            assertEquals(1,discarded)
            assertNull(state.takeShare(source,false,true))
        }
    }

    @Test fun filesPickerAndReturnedBytesBothRequireTheOriginalLoadedProject() {
        val state=StillExportSession()
        val token=state.begin("files.png",source=source)
        assertTrue(state.captured(token))
        val bytes=byteArrayOf(4,8,15)
        assertTrue(state.ready(token,bytes))
        assertNull(state.launchPicker(source,true))
        assertNull(state.launchPicker(null,false))
        assertNull(state.launchPicker(ProjectDocument.empty("different-project"),false))
        val request=checkNotNull(state.launchPicker(source,false))
        assertNull(state.documentBytes(request,source,true))
        assertNull(state.documentBytes(request,ProjectDocument.empty("different-project"),false))
        assertSame(bytes,state.documentBytes(request,source,false))
        assertNull(state.documentBytes(request,source,false))
    }

    @Test fun readyShareIsRemovedOnceButCancellationDoesNotRecallAnExternalHandoff() {
        val state=StillExportSession()
        val share=state.begin("share.png",output=StillDestination.SHARE,source=source)
        assertTrue(state.captured(share))
        var discarded=0
        assertTrue(state.readyShare(share,PreparedStillShare(java.io.File("prepared.png"),StillFormat.PNG,1000) { discarded++ }))
        assertEquals(StillExportSession.Cancel.DISCARDED,state.cancelPreparation())
        assertNull(state.takeShare(source,false,true))
        assertFalse(state.finish(share))
        assertEquals(1,discarded)
        val document=state.begin("document.png",source=source)
        assertTrue(state.captured(document))
        assertTrue(state.ready(document,byteArrayOf(1)))
        val files=checkNotNull(state.launchPicker(source,false))
        assertEquals(StillExportSession.Cancel.REFUSED,state.cancelPreparation())
        assertNotNull(state.documentBytes(files,source,false))
        assertEquals(StillExportSession.Cancel.REFUSED,state.cancelPreparation())
        assertTrue(state.finish(document))
    }

}
