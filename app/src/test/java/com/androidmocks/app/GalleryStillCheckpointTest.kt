package com.androidmocks.app

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class GalleryStillCheckpointTest {
    private val bytes="not-stored-image-payload-of-a-synthetic-export".toByteArray()
    private val timestamp=40_000_000_000L
    private val original=GalleryStillCheckpoint.Entry(
        "Project_1","content://media/external_primary/images/media/27","AndroidMocks-123.png",
        StillFormat.PNG,PublishedStillBytes(bytes))

    @Test fun freshInstanceOffersOnlyTheSameProjectAndExactBytes() = inFolder { directory ->
        GalleryStillCheckpoint(directory){timestamp}.remember(original)
        val raw=File(directory,"last-gallery-still-v1").readText()
        assertFalse(raw.contains(String(bytes)))
        assertTrue(raw.length<512)
        val fresh=GalleryStillCheckpoint(directory){timestamp+30_000}
        assertNull(fresh.forProject("Unrelated"))
        val recovered=checkNotNull(fresh.forProject("Project_1"))
        assertEquals(original.uri,recovered.uri)
        assertEquals(original.name,recovered.name)
        assertEquals(original.format,recovered.format)
        assertArrayEquals(bytes,recovered.proof.readExact { ByteArrayInputStream(bytes) })
        val changed=bytes.copyOf().apply { set(2,0) }
        assertNull(recovered.proof.readExact { ByteArrayInputStream(changed) })
        assertNull(recovered.proof.readExact { ByteArrayInputStream(bytes+1.toByte()) })
    }

    @Test fun clockRollbackExpiryTamperingAndCollectionUrisNeverRecover() = inFolder { directory ->
        val checkpoint=GalleryStillCheckpoint(directory){timestamp}
        checkpoint.remember(original)
        val file=File(directory,"last-gallery-still-v1")
        val raw=file.readText()
        assertNull(GalleryStillCheckpoint(directory){timestamp-1}.forProject(original.projectId))
        assertNull(GalleryStillCheckpoint(directory){timestamp+86_400_001}.forProject(original.projectId))
        for (invalid in listOf(raw.replace(original.uri,"content://media/external/images/media"),
            raw.replace(original.uri,"content://other.external/images/media/27"),
            raw.replace("AndroidMocks-123.png","AndroidMocks-123.jpg"),
            raw.replace(original.proof.checkpointDigest(),"g".repeat(64)),
            raw+"\n","z".repeat(513))) {
            file.writeText(invalid)
            assertNull(checkpoint.forProject(original.projectId))
        }
    }

    @Test fun aDeclinedAttemptCannotEraseANewerCheckpoint() = inFolder { directory ->
        val checkpoint=GalleryStillCheckpoint(directory){timestamp}
        val newer=original.copy(uri="content://media/external/images/media/29",name="AndroidMocks-125.png")
        checkpoint.remember(original)
        checkpoint.remember(newer)
        checkpoint.forgetIfCurrent(original)
        assertEquals(newer.uri,checkpoint.forProject(newer.projectId)?.uri)
        checkpoint.forgetIfCurrent(newer)
        assertNull(checkpoint.forProject(newer.projectId))
    }

    @Test fun failedOrCancelledCheckpointNeverRequestsVisibility() = inFolder { directory ->
        for(cancel in listOf(false,true)) {
            val payload=File(directory,"fake-pending")
            val attempt=PendingGalleryWrite()
            var requests=0
            var rolls=0
            val result=StillPublication.saveGallery(bytes,StillOutputTarget(
                write={payload.outputStream()},read={payload.inputStream()},
                publish={requests++; true},discard={rolls++; payload.delete()},
                beforeVisibility={
                    assertArrayEquals(bytes,payload.readBytes())
                    if(cancel) assertTrue(attempt.cancel()) else throw IOException("Checkpoint is unavailable")
                },
            ),attempt) { error("No visibility check before a publication claim") }
            assertEquals(if(cancel) StillPublication.Result.CANCELLED else StillPublication.Result.FAILED,result)
            assertEquals(0,requests)
            assertEquals(1,rolls)
            assertFalse(payload.exists())
        }
    }

    @Test fun cancellationAtCheckpointMustNotEraseThePreviouslyRecoverableStill() = inFolder { directory ->
        val checkpoint=GalleryStillCheckpoint(directory){timestamp}
        checkpoint.remember(original)
        val second=original.copy(uri="content://media/external_primary/images/media/29",name="AndroidMocks-125.png")
        val payload=File(directory,"second-pending")
        val attempt=PendingGalleryWrite()
        var requests=0
        val result=StillPublication.saveGallery(bytes,StillOutputTarget(
            write={payload.outputStream()},read={payload.inputStream()},
            publish={requests++; true},discard={payload.delete()},
            prepareCheckpoint={
                checkpoint.stage(second).also {
                    assertEquals(original.uri,GalleryStillCheckpoint(directory){timestamp+1}.forProject(original.projectId)?.uri)
                    assertTrue(attempt.cancel())
                }
            },
        ),attempt) { error("A cancelled export must not query visibility") }
        assertEquals(StillPublication.Result.CANCELLED,result)
        assertEquals(0,requests)
        assertFalse(payload.exists())
        assertFalse(File(directory,"last-gallery-still-v1-staging").exists())
        val fresh=GalleryStillCheckpoint(directory){timestamp+1}
        assertEquals("Cancelling a second still lost recovery for the first one",original.uri,
            fresh.forProject(original.projectId)?.uri)
    }

    @Test fun checkpointInstallFailureRollsBackOnlyStillPendingBytesAndKeepsPreviousProof() = inFolder { directory ->
        val checkpoint=GalleryStillCheckpoint(directory){timestamp}
        checkpoint.remember(original)
        val second=original.copy(uri="content://media/external_primary/images/media/30",name="AndroidMocks-126.png")
        val payload=File(directory,"second-pending")
        var rollbacks=0
        val result=StillPublication.saveGallery(bytes,StillOutputTarget(
            write={payload.outputStream()},read={payload.inputStream()},
            publish={error("An unavailable recovery draft may not publish")},
            discard={rollbacks++; payload.delete()},
            prepareCheckpoint={ checkpoint.stage(second).also {
                assertTrue(File(directory,"last-gallery-still-v1-staging").delete())
            } },
        )) { error("No visibility verification before a provider call") }
        assertEquals(StillPublication.Result.FAILED,result)
        assertEquals(1,rollbacks)
        assertFalse(payload.exists())
        assertEquals(original.uri,checkpoint.forProject(original.projectId)?.uri)
    }

    @Test fun supersededDraftCannotInstallOrDeleteTheNewerDraft() = inFolder { directory ->
        val checkpoint=GalleryStillCheckpoint(directory){timestamp}
        checkpoint.remember(original)
        val older=original.copy(uri="content://media/external_primary/images/media/29",name="AndroidMocks-125.png")
        val newest=original.copy(uri="content://media/external_primary/images/media/30",name="AndroidMocks-126.png")
        checkpoint.stage(older).use { stale ->
            checkpoint.stage(newest).use { current ->
                assertThrows(IOException::class.java) { stale.install() }
                stale.close()
                assertEquals(original.uri,checkpoint.forProject(original.projectId)?.uri)
                current.install()
            }
        }
        assertEquals(newest.uri,checkpoint.forProject(original.projectId)?.uri)
        assertFalse(File(directory,"last-gallery-still-v1-staging").exists())
    }

    @Test fun aNewGallerySaveOnlyReplacesItsOwnProjectAcrossRelaunch() = inFolder { directory ->
        val checkpoint=GalleryStillCheckpoint(directory){timestamp}
        val other=forProject("Other_project",41)
        val newer=forProject(original.projectId,52)
        checkpoint.remember(original)
        checkpoint.remember(other)
        val fresh=GalleryStillCheckpoint(directory){timestamp+1}
        assertEquals("Saving another project must not erase the first",original.uri,fresh.forProject(original.projectId)?.uri)
        assertEquals(other.uri,fresh.forProject(other.projectId)?.uri)
        fresh.remember(newer)
        assertEquals(newer.uri,fresh.forProject(original.projectId)?.uri)
        assertEquals(other.uri,fresh.forProject(other.projectId)?.uri)
        assertNull(fresh.forProject("missing"))
    }

    @Test fun readsTheLegacyRecordAndKeepsItWhenAnotherProjectSaves() = inFolder { directory ->
        val file=File(directory,"last-gallery-still-v1")
        val v1=listOf("1",timestamp.toString(),original.projectId,original.uri,original.name,original.format.name,
            original.proof.size.toString(),original.proof.checkpointDigest()).joinToString("\n",postfix="\n")
        file.writeText(v1)
        val checkpoint=GalleryStillCheckpoint(directory){timestamp+1}
        assertEquals(original.uri,checkpoint.forProject(original.projectId)?.uri)
        assertEquals("A read cannot migrate or refresh expiry",v1,file.readText())
        val other=forProject("Other_project",42)
        checkpoint.remember(other)
        assertEquals(original.uri,checkpoint.forProject(original.projectId)?.uri)
        assertEquals(other.uri,checkpoint.forProject(other.projectId)?.uri)
        val expired=GalleryStillCheckpoint(directory){timestamp+86_400_001}
        assertNull(expired.forProject(original.projectId))
        assertEquals(other.uri,expired.forProject(other.projectId)?.uri)
    }

    @Test fun forgettingAProjectAfterStagingCannotResurrectItOnInstall() = inFolder { directory ->
        val checkpoint=GalleryStillCheckpoint(directory){timestamp}
        val other=forProject("Other_project",43)
        val later=forProject("Third_project",44)
        checkpoint.remember(original)
        checkpoint.remember(other)
        checkpoint.stage(later).use { draft ->
            checkpoint.forgetIfCurrent(original)
            assertThrows(IOException::class.java) { draft.install() }
        }
        assertNull(checkpoint.forProject(original.projectId))
        assertNull(checkpoint.forProject(later.projectId))
        assertEquals(other.uri,checkpoint.forProject(other.projectId)?.uri)
        checkpoint.remember(later)
        assertNull(checkpoint.forProject(original.projectId))
        assertEquals(later.uri,checkpoint.forProject(later.projectId)?.uri)
    }

    @Test fun boundsHistoryToEightProjectsAndRejectsAmbiguousRecords() = inFolder { directory ->
        val checkpoint=GalleryStillCheckpoint(directory){timestamp}
        val items=(0..8).map { forProject("Scene_$it",60+it) }
        items.forEach(checkpoint::remember)
        assertNull(checkpoint.forProject(items.first().projectId))
        items.drop(1).forEach { assertEquals(it.uri,checkpoint.forProject(it.projectId)?.uri) }
        val file=File(directory,"last-gallery-still-v1")
        assertTrue(file.length()<=4096)
        val raw=file.readText()
        val rows=raw.trimEnd().split('\n').drop(1)
        file.writeText("2\n"+(rows.take(7)+rows.first()).joinToString("\n",postfix="\n"))
        assertNull(checkpoint.forProject(items.last().projectId))
        file.writeText(raw+"z".repeat(4097))
        assertNull(checkpoint.forProject(items.last().projectId))
    }

    private fun forProject(project:String,id:Int)=original.copy(
        projectId=project,uri="content://media/external_primary/images/media/$id",name="AndroidMocks-$id.png")

    private fun inFolder(run:(File)->Unit) {
        val tmp=Files.createTempDirectory("gallery-checkpoint-test").toFile()
        try { run(tmp) } finally { tmp.deleteRecursively() }
    }
}
