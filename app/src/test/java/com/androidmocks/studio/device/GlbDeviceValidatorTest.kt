package com.androidmocks.studio.device

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GlbDeviceValidatorTest {
    @Test
    fun parsesVersionedSidecarManifestBeforeValidatingGlb() {
        val bytes = minimalGlb()
        val manifest = GlbDeviceValidator.parseManifest(manifestJson(bytes))

        assertEquals("user-generic-device", manifest.id)
        assertEquals(14L, GlbDeviceValidator.validate(bytes, manifest).triangleCount)
    }

    @Test
    fun rejectsUnsupportedManifestSchemaVersion() {
        val bytes = minimalGlb()
        val invalidManifest = manifestJson(bytes).replace("\"schemaVersion\":1", "\"schemaVersion\":2")

        assertThrows(IllegalArgumentException::class.java) {
            GlbDeviceValidator.parseManifest(invalidManifest)
        }
    }

    @Test
    fun validatesBoundedGlbAgainstManifestAndReportsGeometry() {
        val bytes = minimalGlb()
        val report = GlbDeviceValidator.validate(bytes, manifestFor(bytes))

        assertEquals(14L, report.triangleCount)
        assertEquals(260L, report.sourceGeometryBytes)
        assertEquals(1344L, report.geometryBytes)
        assertEquals(0L, report.decodedTextureBytes)
        assertEquals(0.08f, report.dimensions.widthMeters, 0.0001f)
        assertEquals(0.16f, report.dimensions.heightMeters, 0.0001f)
        assertEquals(0.01f, report.dimensions.depthMeters, 0.0001f)
        assertEquals(0.06f / 0.14f, report.screenAspect, 0.001f)
        assertEquals(sha256(bytes), report.sha256)
    }

    @Test
    fun acceptsCallerOwnedStreamWithoutClosingIt() {
        val bytes = minimalGlb()
        val input = TrackingInputStream(bytes)

        GlbDeviceValidator.validate(input, manifestFor(bytes))

        assertTrue(input.wasRead)
        assertFalse(input.wasClosed)
    }

    @Test
    fun convertsValidatedGeometryIntoASceneSpaceDeviceDefinition() {
        val bytes = minimalGlb()
        val definition = GlbDeviceValidator.validate(bytes, manifestFor(bytes)).deviceDefinition

        assertTrue(definition.imported)
        assertEquals("user-generic-device", definition.id)
        assertEquals("Generic device", definition.displayName)
        assertEquals(sha256(bytes), definition.sha256)
        assertEquals(0.08f, definition.dimensions.widthMeters, 0.0001f)
        assertEquals(0.16f, definition.dimensions.heightMeters, 0.0001f)
        assertEquals(0.01f, definition.dimensions.depthMeters, 0.0001f)
        assertEquals(1, definition.bodyMeshes.size)
        assertEquals(288, definition.bodyMeshes[0].size)
        assertEquals(48, definition.screenMesh.size)
        // Body vertex 0 is (-0.04 m, -0.08 m, -0.005 m) scaled by 10 scene units per meter, with a
        // flat +Z face normal and no UVs.
        assertEquals(-0.4f, definition.bodyMeshes[0][0], 0.0001f)
        assertEquals(-0.8f, definition.bodyMeshes[0][1], 0.0001f)
        assertEquals(-0.05f, definition.bodyMeshes[0][2], 0.0001f)
        assertEquals(0f, definition.bodyMeshes[0][3], 0.0001f)
        assertEquals(0f, definition.bodyMeshes[0][4], 0.0001f)
        assertEquals(1f, definition.bodyMeshes[0][5], 0.0001f)
        assertEquals(0f, definition.bodyMeshes[0][6], 0.0001f)
        assertEquals(0f, definition.bodyMeshes[0][7], 0.0001f)
        // Screen vertex 0 is (-0.03 m, -0.07 m, 0.005 m) with its glTF UV (0, 1) unchanged.
        assertEquals(-0.3f, definition.screenMesh[0], 0.0001f)
        assertEquals(-0.7f, definition.screenMesh[1], 0.0001f)
        assertEquals(0.05f, definition.screenMesh[2], 0.0001f)
        assertEquals(0f, definition.screenMesh[6], 0.0001f)
        assertEquals(1f, definition.screenMesh[7], 0.0001f)
    }

    @Test
    fun resolvesOneBoundedBodyTextureAndFlagsUvMeshes() {
        val bytes = SyntheticDeviceGlb.texturedGlb()
        val report = GlbDeviceValidator.validate(bytes, manifestFor(bytes))

        assertTrue(report.bodyTextureBytes!!.contentEquals(SyntheticDeviceGlb.tinyPng()))
        assertEquals(listOf(true), report.deviceDefinition.bodyMeshHasUvs)
        assertEquals(1, report.deviceDefinition.bodyMeshes.size)
    }

    @Test
    fun passesProvidedNormalsThroughWithoutFlatRecalculation() {
        val bytes = SyntheticDeviceGlb.texturedGlb()
        val definition = GlbDeviceValidator.validate(bytes, manifestFor(bytes)).deviceDefinition

        // The fixture normals are deliberately (0, 1, 0), which flat recalculation would not produce.
        assertEquals(0f, definition.bodyMeshes[0][3], 0.0001f)
        assertEquals(1f, definition.bodyMeshes[0][4], 0.0001f)
        assertEquals(0f, definition.bodyMeshes[0][5], 0.0001f)
    }

    @Test
    fun rejectsMoreThanOneDistinctBodyTexture() {
        val bytes = SyntheticDeviceGlb.texturedGlb(imageCount = 2)

        assertThrows(IllegalArgumentException::class.java) {
            GlbDeviceValidator.validate(bytes, manifestFor(bytes))
        }
    }

    @Test
    fun rejectsScreenMeshWithoutUvAttribute() {
        val json = defaultJson.replace(
            "\"attributes\":{\"POSITION\":2,\"TEXCOORD_0\":3}",
            "\"attributes\":{\"POSITION\":2}",
        )
        val bytes = glb(json, binaryPayload())

        assertThrows(IllegalArgumentException::class.java) {
            GlbDeviceValidator.validate(bytes, manifestFor(bytes))
        }
    }

    @Test
    fun rejectsManifestHashMismatch() {
        val bytes = minimalGlb()
        val manifest = manifestFor(bytes).copy(sha256 = "0".repeat(64))

        assertThrows(IllegalArgumentException::class.java) {
            GlbDeviceValidator.validate(bytes, manifest)
        }
    }

    @Test
    fun rejectsExternalUrisAndRequiredExtensions() {
        val externalUriJson = defaultJson.replace(
            "\"buffers\":[{\"byteLength\":260}]",
            "\"buffers\":[{\"uri\":\"file:///tmp/model.bin\",\"byteLength\":260}]",
        )
        val extensionJson = defaultJson.replace(
            "\"asset\":{\"version\":\"2.0\"}",
            "\"asset\":{\"version\":\"2.0\"},\"extensionsRequired\":[\"KHR_draco_mesh_compression\"]",
        )

        assertThrows(IllegalArgumentException::class.java) {
            val bytes = glb(externalUriJson, binaryPayload())
            GlbDeviceValidator.validate(bytes, manifestFor(bytes))
        }
        assertThrows(IllegalArgumentException::class.java) {
            val bytes = glb(extensionJson, binaryPayload())
            GlbDeviceValidator.validate(bytes, manifestFor(bytes))
        }
    }

    @Test
    fun rejectsScreenAspectThatDoesNotMatchTheScreenMesh() {
        val bytes = minimalGlb()
        val manifest = manifestFor(bytes).copy(screenAspect = 0.5f)

        assertThrows(IllegalArgumentException::class.java) {
            GlbDeviceValidator.validate(bytes, manifest)
        }
    }

    @Test
    fun rejectsBodyBoundsThatDoNotMatchManifestDimensions() {
        val bytes = minimalGlb()
        val manifest = manifestFor(bytes).copy(
            dimensions = DeviceDimensions(0.09f, 0.16f, 0.01f),
        )

        assertThrows(IllegalArgumentException::class.java) {
            GlbDeviceValidator.validate(bytes, manifest)
        }
    }

    @Test
    fun rejectsOutOfRangeIndicesAndMalformedChunkLengths() {
        val binary = binaryPayload()
        binary[96] = 9
        binary[97] = 0
        val invalidIndices = glb(defaultJson, binary)
        val badChunkLength = minimalGlb().also {
            ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(12, Int.MAX_VALUE)
        }

        assertThrows(IllegalArgumentException::class.java) {
            GlbDeviceValidator.validate(invalidIndices, manifestFor(invalidIndices))
        }
        assertThrows(IllegalArgumentException::class.java) {
            GlbDeviceValidator.validate(badChunkLength, manifestFor(badChunkLength))
        }
    }

    private fun manifestFor(bytes: ByteArray, aspect: Float = 0.06f / 0.14f) = DeviceAssetManifest(
        id = "user-generic-device",
        displayName = "Generic device",
        sha256 = sha256(bytes),
        dimensions = DeviceDimensions(0.08f, 0.16f, 0.01f),
        screenAspect = aspect,
    )

    private fun manifestJson(bytes: ByteArray): String = """
        {"schemaVersion":1,"id":"user-generic-device","displayName":"Generic device",
         "sha256":"${sha256(bytes)}","dimensionsMeters":{"width":0.08,"height":0.16,"depth":0.01},
         "screenAspect":${0.06f / 0.14f}}
    """

    private fun minimalGlb(): ByteArray = glb(defaultJson, binaryPayload())

    private fun binaryPayload(): ByteArray {
        val buffer = ByteBuffer.allocate(260).order(ByteOrder.LITTLE_ENDIAN)
        val bodyPositions = floatArrayOf(
            -0.04f, -0.08f, -0.005f,
            0.04f, -0.08f, -0.005f,
            0.04f, 0.08f, -0.005f,
            -0.04f, 0.08f, -0.005f,
            -0.04f, -0.08f, 0.005f,
            0.04f, -0.08f, 0.005f,
            0.04f, 0.08f, 0.005f,
            -0.04f, 0.08f, 0.005f,
        )
        bodyPositions.forEach { buffer.putFloat(it) }
        intArrayOf(
            0, 1, 2, 0, 2, 3, 4, 6, 5, 4, 7, 6,
            0, 4, 5, 0, 5, 1, 1, 5, 6, 1, 6, 2,
            2, 6, 7, 2, 7, 3, 3, 7, 4, 3, 4, 0,
        ).forEach { buffer.putShort(it.toShort()) }
        floatArrayOf(
            -0.03f, -0.07f, 0.005f,
            0.03f, -0.07f, 0.005f,
            0.03f, 0.07f, 0.005f,
            -0.03f, 0.07f, 0.005f,
        ).forEach { buffer.putFloat(it) }
        floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f).forEach { buffer.putFloat(it) }
        intArrayOf(0, 1, 2, 0, 2, 3).forEach { buffer.putShort(it.toShort()) }
        return buffer.array()
    }

    private fun glb(json: String, binary: ByteArray): ByteArray {
        val jsonBytes = json.toByteArray(StandardCharsets.UTF_8)
        val jsonLength = (jsonBytes.size + 3) and 3.inv()
        val binaryLength = (binary.size + 3) and 3.inv()
        val totalLength = 12 + 8 + jsonLength + 8 + binaryLength
        return ByteBuffer.allocate(totalLength).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0x46546C67)
            putInt(2)
            putInt(totalLength)
            putInt(jsonLength)
            putInt(0x4E4F534A)
            put(jsonBytes)
            repeat(jsonLength - jsonBytes.size) { put(0x20.toByte()) }
            putInt(binaryLength)
            putInt(0x004E4942)
            put(binary)
            repeat(binaryLength - binary.size) { put(0.toByte()) }
        }.array()
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }

    private class TrackingInputStream(private val bytes: ByteArray) : ByteArrayInputStream(bytes) {
        var wasRead = false
        var wasClosed = false

        override fun read(): Int {
            wasRead = true
            return super.read()
        }

        override fun read(target: ByteArray, offset: Int, length: Int): Int {
            wasRead = true
            return super.read(target, offset, length)
        }

        override fun close() {
            wasClosed = true
            super.close()
        }
    }

    private companion object {
        const val defaultJson = """
            {"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0,1]}],
             "nodes":[{"name":"body","mesh":0},{"name":"screen","mesh":1}],
             "meshes":[
               {"primitives":[{"attributes":{"POSITION":0},"indices":1}]},
               {"primitives":[{"attributes":{"POSITION":2,"TEXCOORD_0":3},"indices":4}]}
             ],
             "buffers":[{"byteLength":260}],
             "bufferViews":[
               {"buffer":0,"byteOffset":0,"byteLength":96},
               {"buffer":0,"byteOffset":96,"byteLength":72},
               {"buffer":0,"byteOffset":168,"byteLength":48},
               {"buffer":0,"byteOffset":216,"byteLength":32},
               {"buffer":0,"byteOffset":248,"byteLength":12}
             ],
             "accessors":[
               {"bufferView":0,"componentType":5126,"count":8,"type":"VEC3"},
               {"bufferView":1,"componentType":5123,"count":36,"type":"SCALAR"},
               {"bufferView":2,"componentType":5126,"count":4,"type":"VEC3"},
               {"bufferView":3,"componentType":5126,"count":4,"type":"VEC2"},
               {"bufferView":4,"componentType":5123,"count":6,"type":"SCALAR"}
             ]}
        """
    }
}
