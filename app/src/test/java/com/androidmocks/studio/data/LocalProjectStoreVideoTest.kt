package com.androidmocks.studio.data

import com.androidmocks.studio.model.ProjectDocument
import com.androidmocks.studio.model.ProjectDocumentCodec
import com.androidmocks.studio.model.VideoTrimTimeline
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalProjectStoreVideoTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val directory: File by lazy { temporaryFolder.newFolder("projects") }

    private val store: LocalProjectStore by lazy { LocalProjectStore(directory) }

    private val recordingDocument = ProjectDocument(
        videoSha256 = "d".repeat(64),
        videoTrim = VideoTrimTimeline(sourceDurationUs = 5_000_000L),
    )

    @Test
    fun persistsAndRestoresARecordingByHash() {
        val recording = ByteArray(4096) { (it % 251).toByte() }
        val hash = store.persistVideo(recording)
        val document = ProjectDocument(
            videoSha256 = hash,
            videoTrim = VideoTrimTimeline(sourceDurationUs = 5_000_000L),
        )
        store.save(document)

        val restored = store.load()

        assertEquals(document, restored.document)
        assertNull(restored.statusMessage)
        assertTrue(File(directory, "media/$hash.mp4").isFile)
    }

    @Test
    fun reportsAMissingRecordingWithoutBlockingTheProject() {
        store.save(recordingDocument)

        val restored = store.load()

        assertEquals("Project recording is missing or failed its integrity check; reimport it.", restored.statusMessage)
    }

    @Test
    fun rejectsOversizedRecordingsAndProtectsRecordingProjectsInArchives() {
        assertThrows(IllegalArgumentException::class.java) {
            store.persistVideo(ByteArray(64 * 1024 * 1024 + 1))
        }

        store.save(recordingDocument)
        val json = ProjectDocumentCodec.encode(recordingDocument)
        assertThrows(IllegalArgumentException::class.java) { store.archiveInputs() }
        assertThrows(IllegalArgumentException::class.java) { store.importDocument(json, null) }
    }
}
