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

    private fun inFolder(run:(File)->Unit) {
        val tmp=Files.createTempDirectory("gallery-checkpoint-test").toFile()
        try { run(tmp) } finally { tmp.deleteRecursively() }
    }
}
