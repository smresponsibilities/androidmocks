package com.androidmocks.studio.data

import com.androidmocks.studio.device.DeviceDefinition
import com.androidmocks.studio.device.SyntheticDeviceGlb.manifestJson
import com.androidmocks.studio.device.SyntheticDeviceGlb.minimalGlb
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalDeviceStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val directory: File by lazy { temporaryFolder.newFolder("devices") }

    private val store: LocalDeviceStore by lazy { LocalDeviceStore(directory) }

    @Test
    fun persistsAndReloadsAValidatedDevicePair() {
        val bytes = minimalGlb()

        val definition = store.persist(manifestJson(bytes), ByteArrayInputStream(bytes))
        val loaded = store.loadAll()

        assertEquals(listOf("user-generic-device" to "Generic device"), loaded.map { it.id to it.displayName })
        assertTrue(loaded.single().imported)
        assertEquals("user-generic-device", loaded.single().id)
        assertTrue(File(directory, "user-generic-device.glb").isFile)
        assertTrue(File(directory, "user-generic-device.manifest.json").isFile)
    }

    @Test
    fun replacesAnImportWithTheSameId() {
        val bytes = minimalGlb()
        store.persist(manifestJson(bytes, displayName = "First name"), ByteArrayInputStream(bytes))

        store.persist(manifestJson(bytes, displayName = "Second name"), ByteArrayInputStream(bytes))

        val loaded = store.loadAll()
        assertEquals(1, loaded.size)
        assertEquals("Second name", loaded.single().displayName)
    }

    @Test
    fun rejectsInvalidAssetsWithoutPersistingThem() {
        val bytes = minimalGlb()
        val mismatched = manifestJson(bytes)
            .replace(Regex("\"sha256\":\"[0-9a-f]{64}\""), "\"sha256\":\"${"0".repeat(64)}\"")

        assertThrows(IllegalArgumentException::class.java) {
            store.persist(mismatched, ByteArrayInputStream(bytes))
        }
        assertEquals(emptyList<DeviceDefinition>(), store.loadAll())
    }

    @Test
    fun rejectsUnsafeDeviceIds() {
        val bytes = minimalGlb()

        assertThrows(IllegalArgumentException::class.java) {
            store.persist(manifestJson(bytes, id = "../escape"), ByteArrayInputStream(bytes))
        }
    }

    @Test
    fun skipsCorruptStoredPairsAndPreservesTheirFiles() {
        val bytes = minimalGlb()
        store.persist(manifestJson(bytes, id = "good-device"), ByteArrayInputStream(bytes))
        val corrupt = File(directory, "bad-device.glb")
        corrupt.writeBytes(ByteArray(64) { it.toByte() })
        File(directory, "bad-device.manifest.json")
            .writeBytes(manifestJson(bytes, id = "bad-device").toByteArray())

        val loaded = store.loadAll()

        assertEquals(listOf("good-device"), loaded.map { it.id })
        assertTrue(corrupt.isFile)
    }

    @Test
    fun readsBoundedManifestText() {
        val bytes = minimalGlb()

        val json = store.readManifest(ByteArrayInputStream(manifestJson(bytes).toByteArray()))

        assertTrue(json.contains("\"schemaVersion\":1"))
        assertThrows(IllegalArgumentException::class.java) {
            store.readManifest(ByteArrayInputStream(ByteArray(300 * 1024) { 0x20 }))
        }
    }

    @Test
    fun deletesAStoredPairAndReportsUnknownIds() {
        val bytes = minimalGlb()
        store.persist(manifestJson(bytes, id = "removable-device"), ByteArrayInputStream(bytes))

        assertTrue(store.delete("removable-device"))
        assertTrue(store.loadAll().isEmpty())
        assertTrue(File(directory, "removable-device.glb").let { !it.exists() })
        assertTrue(File(directory, "removable-device.manifest.json").let { !it.exists() })

        assertThrows(IllegalArgumentException::class.java) { store.delete("../escape") }
        assertFalse(store.delete("never-stored"))
    }
}
