package com.androidmocks.studio.data

import com.androidmocks.studio.model.ProjectArchiveCodec
import com.androidmocks.studio.model.ProjectDocument
import com.androidmocks.studio.model.ProjectDocumentCodec
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalProjectStoreArchiveTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val directory: File by lazy { temporaryFolder.newFolder("projects") }

    private val store: LocalProjectStore by lazy { LocalProjectStore(directory) }

    @Test
    fun exportsAndImportsAProjectWithoutMedia() {
        val document = ProjectDocument().copy(title = "Round trip")
        store.save(document)

        val inputs = store.archiveInputs()
        assertNull(inputs.mediaBytes)
        val archive = ProjectArchiveCodec.encode(inputs.projectJson, null)
        val decoded = ProjectArchiveCodec.decode(archive)

        val imported = store.importDocument(decoded.projectJson, decoded.mediaBytes)
        assertEquals("Round trip", imported.title)
        assertEquals(document.projectId, imported.projectId)
    }

    @Test
    fun exportsAndImportsAProjectWithMediaBytes() {
        val media = ByteArray(512) { (it % 251).toByte() }
        val hash = sha256(media)
        store.importDocument(ProjectDocumentCodec.encode(ProjectDocument(mediaSha256 = hash)), media)

        assertTrue(File(directory, "media/$hash.png").isFile)
        val inputs = store.archiveInputs()
        assertTrue(inputs.mediaBytes!!.contentEquals(media))

        val archive = ProjectArchiveCodec.encode(inputs.projectJson, inputs.mediaBytes)
        val decoded = ProjectArchiveCodec.decode(archive)
        val imported = store.importDocument(decoded.projectJson, decoded.mediaBytes)
        assertEquals(hash, imported.mediaSha256)
    }

    @Test
    fun requiresMediaWhenTheProjectReferencesIt() {
        assertThrows(IllegalArgumentException::class.java) {
            store.importDocument(
                ProjectDocumentCodec.encode(ProjectDocument(mediaSha256 = "0".repeat(64))),
                null,
            )
        }
        assertFalse(File(directory, "project.json").isFile)
    }

    @Test
    fun rejectsArchiveMediaThatDoesNotMatchTheProjectHash() {
        assertThrows(IllegalArgumentException::class.java) {
            store.importDocument(
                ProjectDocumentCodec.encode(ProjectDocument(mediaSha256 = "0".repeat(64))),
                ByteArrayInputStream(ByteArray(512) { (it % 251).toByte() }),
            )
        }
        assertFalse(File(directory, "project.json").isFile)
    }

    @Test
    fun refusesToExportWhenReferencedMediaIsMissing() {
        store.save(ProjectDocument(mediaSha256 = "1".repeat(64)))

        assertThrows(IllegalArgumentException::class.java) { store.archiveInputs() }
    }

    @Test
    fun roundTripsThroughAnArchiveStream() {
        val document = ProjectDocument().copy(title = "Streamed")
        val json = ProjectDocumentCodec.encode(document)
        val archive = ProjectArchiveCodec.encode(json, null)
        val stream = ByteArrayInputStream(archive)

        val decoded = ProjectArchiveCodec.decode(stream.readBytes())
        val imported = store.importDocument(decoded.projectJson, decoded.mediaBytes)
        assertEquals("Streamed", imported.title)
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
}
