package com.androidmocks.studio.device

import com.androidmocks.studio.device.SyntheticDeviceGlb.manifestJson
import com.androidmocks.studio.device.SyntheticDeviceGlb.minimalGlb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportedDeviceCatalogTest {
    @Test
    fun listsBuiltInsAndFindsImportedDevicesById() {
        // DeviceDefinition compares by identity, so register and assert on the same instance.
        val device = importedDevice(id = "user-tall-phone")
        val catalog = ImportedDeviceCatalog().register(device)

        assertEquals(DeviceLibrary.builtIns() + listOf(device), catalog.all())
        assertEquals("user-tall-phone", catalog.find("user-tall-phone")?.id)
        assertNull(catalog.find("missing"))
    }

    @Test
    fun replacesAnImportWithTheSameId() {
        val catalog = ImportedDeviceCatalog()
            .register(importedDevice(id = "user-tall-phone", name = "First"))
            .register(importedDevice(id = "user-tall-phone", name = "Second"))

        assertEquals(1, catalog.imported.size)
        assertEquals("Second", catalog.imported.single().displayName)
    }

    @Test
    fun rejectsBuiltInIdCollisionsAndNonImportedDefinitions() {
        assertThrows(IllegalArgumentException::class.java) {
            ImportedDeviceCatalog().register(DeviceLibrary.defaultDevice())
        }
        assertThrows(IllegalArgumentException::class.java) {
            ImportedDeviceCatalog().register(nonImportedDevice(id = "user-tall-phone"))
        }
    }

    @Test
    fun boundsTheImportedDeviceCount() {
        var catalog = ImportedDeviceCatalog()
        repeat(DeviceLibrary.MAX_IMPORTED_DEVICES) { index ->
            catalog = catalog.register(importedDevice(id = "user-device-$index"))
        }

        assertThrows(IllegalArgumentException::class.java) {
            catalog.register(importedDevice(id = "user-device-one-too-many"))
        }
        assertEquals(DeviceLibrary.MAX_IMPORTED_DEVICES, catalog.imported.size)
        assertTrue(catalog.find("user-device-0") != null)
    }

    @Test
    fun removesImportedDevicesWithoutTouchingBuiltIns() {
        val catalog = ImportedDeviceCatalog()
            .register(importedDevice(id = "user-tall-phone"))
            .remove("user-tall-phone")

        assertEquals(DeviceLibrary.builtIns(), catalog.all())
        assertEquals(emptyList<DeviceDefinition>(), catalog.imported)
        assertNull(catalog.find("user-tall-phone"))
        assertEquals(DeviceLibrary.builtIns(), ImportedDeviceCatalog().remove("user-tall-phone").all())
    }

    private fun importedDevice(id: String, name: String = "Imported device"): DeviceDefinition {
        val base = GlbDeviceValidator.validate(
            minimalGlb(),
            GlbDeviceValidator.parseManifest(manifestJson(minimalGlb())),
        ).deviceDefinition
        return DeviceDefinition(
            id = id,
            displayName = name,
            dimensions = base.dimensions,
            screenAspect = base.screenAspect,
            bodyMeshes = base.bodyMeshes,
            screenMesh = base.screenMesh,
            imported = true,
            sha256 = base.sha256,
        )
    }

    private fun nonImportedDevice(id: String): DeviceDefinition = DeviceDefinition(
        id = id,
        displayName = "Local device",
        dimensions = DeviceDimensions(0.08f, 0.16f, 0.01f),
        screenAspect = 0.5f,
        bodyMeshes = listOf(floatArrayOf(0f, 0f, 0f)),
        screenMesh = floatArrayOf(0f, 0f, 0f),
    )
}
