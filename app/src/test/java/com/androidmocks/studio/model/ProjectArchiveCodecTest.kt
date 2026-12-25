package com.androidmocks.studio.model

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectArchiveCodecTest {
    @Test
    fun roundTripsProjectJsonAndMedia() {
        val projectJson = ProjectDocumentCodec.encode(ProjectDocument())
        val media = ByteArray(1024) { (it % 251).toByte() }

        val decoded = ProjectArchiveCodec.decode(ProjectArchiveCodec.encode(projectJson, media))

        assertEquals(projectJson, decoded.projectJson)
        assertTrue(decoded.mediaBytes!!.contentEquals(media))
    }

    @Test
    fun roundTripsProjectWithoutMedia() {
        val projectJson = ProjectDocumentCodec.encode(ProjectDocument())

        val decoded = ProjectArchiveCodec.decode(ProjectArchiveCodec.encode(projectJson, null))

        assertEquals(projectJson, decoded.projectJson)
        assertNull(decoded.mediaBytes)
    }

    @Test
    fun rejectsBytesThatAreNotAnArchive() {
        assertThrows(Exception::class.java) {
            ProjectArchiveCodec.decode(ByteArray(64) { it.toByte() })
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectArchiveCodec.decode(ByteArray(0))
        }
    }

    @Test
    fun rejectsAnArchiveWithoutManifestOrProject() {
        val projectJson = ProjectDocumentCodec.encode(ProjectDocument())
        val manifest = manifestJson(listOf(entry(PROJECT_ENTRY_NAME, projectJson.toByteArray())))

        assertThrows(IllegalArgumentException::class.java) {
            ProjectArchiveCodec.decode(zipOf(MANIFEST_ENTRY_NAME to manifest.toByteArray(StandardCharsets.UTF_8)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectArchiveCodec.decode(zipOf(PROJECT_ENTRY_NAME to projectJson.toByteArray()))
        }
    }

    @Test
    fun rejectsUndeclaredUnsafeOrDuplicateEntries() {
        val projectJson = ProjectDocumentCodec.encode(ProjectDocument())
        val projectBytes = projectJson.toByteArray(StandardCharsets.UTF_8)
        val manifest = manifestJson(listOf(entry(PROJECT_ENTRY_NAME, projectBytes)))

        assertThrows(IllegalArgumentException::class.java) {
            ProjectArchiveCodec.decode(
                zipOf(
                    PROJECT_ENTRY_NAME to projectBytes,
                    MANIFEST_ENTRY_NAME to manifest.toByteArray(),
                    "extra.txt" to "x".toByteArray(),
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectArchiveCodec.decode(
                zipOf("../evil.json" to projectBytes, MANIFEST_ENTRY_NAME to manifest.toByteArray()),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectArchiveCodec.decode(
                rawZipOf(
                    PROJECT_ENTRY_NAME to projectBytes,
                    PROJECT_ENTRY_NAME to projectBytes,
                    MANIFEST_ENTRY_NAME to manifest.toByteArray(),
                ),
            )
        }
    }

    @Test
    fun rejectsEntriesThatDoNotMatchTheirManifest() {
        val projectJson = ProjectDocumentCodec.encode(ProjectDocument())
        val tampered = projectJson.replace("\"title\":", "\"title\": \"x\",\"unused\":").toByteArray(StandardCharsets.UTF_8)
        val manifest = manifestJson(listOf(entry(PROJECT_ENTRY_NAME, projectJson.toByteArray(StandardCharsets.UTF_8))))

        assertThrows(IllegalArgumentException::class.java) {
            ProjectArchiveCodec.decode(zipOf(PROJECT_ENTRY_NAME to tampered, MANIFEST_ENTRY_NAME to manifest.toByteArray()))
        }
    }

    @Test
    fun rejectsOversizedProjectEntries() {
        val oversized = ByteArray(ProjectArchiveCodec.MAX_PROJECT_BYTES + 1) { 0x20 }
        val manifest = manifestJson(listOf(entry(PROJECT_ENTRY_NAME, oversized)))

        assertThrows(IllegalArgumentException::class.java) {
            ProjectArchiveCodec.decode(zipOf(PROJECT_ENTRY_NAME to oversized, MANIFEST_ENTRY_NAME to manifest.toByteArray()))
        }
    }

    @Test
    fun rejectsUnsupportedManifestSchemaVersions() {
        val projectJson = ProjectDocumentCodec.encode(ProjectDocument())
        val manifest = manifestJson(listOf(entry(PROJECT_ENTRY_NAME, projectJson.toByteArray())))
            .replace("\"schemaVersion\":1", "\"schemaVersion\":2")

        assertThrows(IllegalArgumentException::class.java) {
            ProjectArchiveCodec.decode(zipOf(PROJECT_ENTRY_NAME to projectJson.toByteArray(), MANIFEST_ENTRY_NAME to manifest.toByteArray()))
        }
    }

    private fun entry(path: String, bytes: ByteArray): Pair<String, ByteArray> = path to bytes

    private fun manifestJson(entries: List<Pair<String, ByteArray>>): String = buildString {
        append("{\"schemaVersion\":1,\"entries\":[")
        entries.forEachIndexed { index, (path, bytes) ->
            if (index > 0) append(',')
            append("{\"path\":\"$path\",\"sha256\":\"${sha256(bytes)}\",\"size\":${bytes.size}}")
        }
        append("]}")
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    /**
     * Handcrafted stored-entry ZIP. ZipOutputStream refuses duplicate names at write time, so the
     * codec's duplicate-entry rejection must be fed a crafted archive with repeated local entries.
     */
    private fun rawZipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        val centralDirectory = ByteArrayOutputStream()
        var offset = 0
        entries.forEach { (name, data) ->
            val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
            val crc = java.util.zip.CRC32().apply { update(data) }.value.toInt()
            val local = ByteBuffer.allocate(30 + nameBytes.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            local.putInt(0x04034b50)
            local.putShort(20.toShort())
            local.putShort(0.toShort())
            local.putShort(0.toShort())
            local.putShort(0.toShort())
            local.putShort(0.toShort())
            local.putInt(crc)
            local.putInt(data.size)
            local.putInt(data.size)
            local.putShort(nameBytes.size.toShort())
            local.putShort(0.toShort())
            local.put(nameBytes)
            val localBytes = local.array()
            output.write(localBytes)
            output.write(data)
            val central = ByteBuffer.allocate(46 + nameBytes.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            central.putInt(0x02014b50)
            central.putShort(20.toShort())
            central.putShort(20.toShort())
            central.putShort(0.toShort())
            central.putShort(0.toShort())
            central.putShort(0.toShort())
            central.putShort(0.toShort())
            central.putInt(crc)
            central.putInt(data.size)
            central.putInt(data.size)
            central.putShort(nameBytes.size.toShort())
            central.putShort(0.toShort())
            central.putShort(0.toShort())
            central.putShort(0.toShort())
            central.putShort(0.toShort())
            central.putInt(0)
            central.putInt(offset)
            central.put(nameBytes)
            centralDirectory.write(central.array())
            offset += localBytes.size + data.size
        }
        output.write(centralDirectory.toByteArray())
        val end = ByteBuffer.allocate(22).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        end.putInt(0x06054b50)
        end.putShort(0.toShort())
        end.putShort(0.toShort())
        end.putShort(entries.size.toShort())
        end.putShort(entries.size.toShort())
        end.putInt(centralDirectory.size())
        end.putInt(offset)
        end.putShort(0.toShort())
        output.write(end.array())
        return output.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }

    private companion object {
        const val PROJECT_ENTRY_NAME = ProjectArchiveCodec.PROJECT_ENTRY
        const val MANIFEST_ENTRY_NAME = ProjectArchiveCodec.MANIFEST_ENTRY
    }
}
