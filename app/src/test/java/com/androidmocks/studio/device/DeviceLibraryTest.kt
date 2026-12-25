package com.androidmocks.studio.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceLibraryTest {
    @Test
    fun builtInsExposeThreeDistinctOriginalShapesWithBoundedGeometry() {
        val devices = DeviceLibrary.builtIns()

        assertEquals(3, devices.size)
        assertEquals(3, devices.map { it.id }.toSet().size)
        assertEquals(3, devices.map { it.displayName }.toSet().size)
        assertEquals(DeviceLibrary.DEFAULT_DEVICE_ID, DeviceLibrary.defaultDevice().id)

        devices.forEach { device ->
            assertTrue(device.displayName.isNotBlank())
            assertFalse(device.imported)
            assertTrue(device.dimensions.widthMeters > 0f)
            assertTrue(device.dimensions.heightMeters > 0f)
            assertTrue(device.dimensions.depthMeters > 0f)
            assertTrue(device.screenAspect in 0.3f..0.85f)
            assertEquals(device.screenAspect, screenBoundsAspect(device.screenMesh), 0.001f)
            assertTrue(device.bodyMeshes.isNotEmpty())
            assertTrue(device.bodyMeshes.all { it.isNotEmpty() && it.size % FLOATS_PER_VERTEX == 0 })
            assertTrue(device.screenMesh.size == 6 * FLOATS_PER_VERTEX)
            assertTrue(device.geometryBytes in 1L..DeviceLibrary.MAX_IMPORTED_GEOMETRY_BYTES)
            assertTrue(device.bodyMeshes.all { mesh -> mesh.all { value -> value.isFinite() } })
            assertTrue(device.screenMesh.all { it.isFinite() })
        }
    }

    @Test
    fun builtInLibraryCannotBeMutatedThroughItsReadOnlyListView() {
        val exposedMutableList = DeviceLibrary.builtIns() as MutableList<*>

        assertThrows(UnsupportedOperationException::class.java) { exposedMutableList.clear() }
        assertEquals(3, DeviceLibrary.builtIns().size)
    }

    @Test
    fun deviceGeometryIsDefensivelyCopiedOnInputAndOutput() {
        val bodyMesh = floatArrayOf(0f, 1f, 2f)
        val screenMesh = floatArrayOf(3f, 4f, 5f)
        val device = DeviceDefinition(
            id = "test-device",
            displayName = "Test device",
            dimensions = DeviceDimensions(0.07f, 0.14f, 0.01f),
            screenAspect = 0.5f,
            bodyMeshes = listOf(bodyMesh),
            screenMesh = screenMesh,
        )

        bodyMesh[0] = 10f
        screenMesh[0] = 20f
        assertEquals(0f, device.bodyMeshes.single()[0], 0f)
        assertEquals(3f, device.screenMesh[0], 0f)

        device.bodyMeshes.single()[0] = 30f
        device.screenMesh[0] = 40f
        assertEquals(0f, device.bodyMeshes.single()[0], 0f)
        assertEquals(3f, device.screenMesh[0], 0f)
        assertThrows(UnsupportedOperationException::class.java) {
            (device.bodyMeshes as MutableList<*>).clear()
        }
    }

    @Test
    fun builtInDevicesCarryACameraModuleBehindTheBody() {
        DeviceLibrary.builtIns().forEach { device ->
            assertTrue(device.bodyMeshes.size >= 2)
            val halfDepth = device.dimensions.depthMeters * DeviceLibrary.SCENE_UNITS_PER_METER / 2f
            val protruding = device.bodyMeshes.any { mesh ->
                (0 until mesh.size / FLOATS_PER_VERTEX).any { vertex ->
                    mesh[vertex * FLOATS_PER_VERTEX + 2] < -halfDepth - 1e-4f
                }
            }
            assertTrue("No camera module protrudes behind the body", protruding)
        }
    }

    @Test
    fun lookupReturnsBuiltInsAndRejectsUnknownIds() {
        val tall = DeviceLibrary.find("built-in-tall-frame")
        assertNotNull(tall)
        assertEquals("Tall frame", tall?.displayName)
        assertTrue(DeviceLibrary.find("missing-device") == null)
    }

    private fun screenBoundsAspect(mesh: FloatArray): Float {
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (vertex in 0 until mesh.size / FLOATS_PER_VERTEX) {
            val x = mesh[vertex * FLOATS_PER_VERTEX]
            val y = mesh[vertex * FLOATS_PER_VERTEX + 1]
            minX = minOf(minX, x)
            maxX = maxOf(maxX, x)
            minY = minOf(minY, y)
            maxY = maxOf(maxY, y)
        }
        return (maxX - minX) / (maxY - minY)
    }

    private companion object {
        const val FLOATS_PER_VERTEX = 8
    }
}
