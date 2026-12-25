package com.androidmocks.studio.device

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** Minimal valid synthetic GLB and manifest bytes shared by device import tests. */
object SyntheticDeviceGlb {
    val defaultJson: String = """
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

    fun minimalGlb(): ByteArray = glb(defaultJson, binaryPayload())

    fun binaryPayload(): ByteArray {
        val buffer = ByteBuffer.allocate(260).order(ByteOrder.LITTLE_ENDIAN)
        floatArrayOf(
            -0.04f, -0.08f, -0.005f,
            0.04f, -0.08f, -0.005f,
            0.04f, 0.08f, -0.005f,
            -0.04f, 0.08f, -0.005f,
            -0.04f, -0.08f, 0.005f,
            0.04f, -0.08f, 0.005f,
            0.04f, 0.08f, 0.005f,
            -0.04f, 0.08f, 0.005f,
        ).forEach { buffer.putFloat(it) }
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

    fun glb(json: String, binary: ByteArray): ByteArray {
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

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }

    fun manifestJson(
        bytes: ByteArray,
        id: String = "user-generic-device",
        displayName: String = "Generic device",
    ): String = """
        {"schemaVersion":1,"id":"$id","displayName":"$displayName",
         "sha256":"${sha256(bytes)}","dimensionsMeters":{"width":0.08,"height":0.16,"depth":0.01},
         "screenAspect":${0.06f / 0.14f}}
    """

    /** A real 1×1 RGBA PNG, small enough to embed several times in fixtures. */
    fun tinyPng(): ByteArray {
        val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        fun chunk(type: String, data: ByteArray): ByteArray {
            val typeBytes = type.toByteArray(StandardCharsets.US_ASCII)
            val output = java.io.ByteArrayOutputStream()
            output.write(
                byteArrayOf(
                    ((data.size ushr 24) and 0xFF).toByte(),
                    ((data.size ushr 16) and 0xFF).toByte(),
                    ((data.size ushr 8) and 0xFF).toByte(),
                    (data.size and 0xFF).toByte(),
                ),
            )
            output.write(typeBytes)
            output.write(data)
            val crc = java.util.zip.CRC32().apply { update(typeBytes); update(data) }
            val value = crc.value.toInt()
            output.write(
                byteArrayOf(
                    (value ushr 24).toByte(),
                    (value ushr 16).toByte(),
                    (value ushr 8).toByte(),
                    value.toByte(),
                ),
            )
            return output.toByteArray()
        }
        val ihdr = byteArrayOf(0, 0, 0, 1, 0, 0, 0, 1, 8, 6, 0, 0, 0)
        val scanline = byteArrayOf(0, 0x33.toByte(), 0x66, 0x99.toByte(), 0xFF.toByte())
        val compressed = java.io.ByteArrayOutputStream().also { output ->
            java.util.zip.DeflaterOutputStream(output).use { stream -> stream.write(scanline) }
        }.toByteArray()
        return signature + chunk("IHDR", ihdr) + chunk("IDAT", compressed) + chunk("IEND", ByteArray(0))
    }

    /** One body primitive with normals, UVs and one embedded base-color texture. */
    fun texturedGlb(imageCount: Int = 1): ByteArray {
        require(imageCount in 1..2)
        val png = tinyPng()
        val base = binaryPayload()
        // Deliberately non-flat normals so passthrough is distinguishable from flat recalculation.
        val bodyNormals = FloatArray(24) { index -> if (index % 3 == 1) 1f else 0f }
        val bodyUvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f, 0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        val normalsBytes = ByteBuffer.allocate(bodyNormals.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            .apply { bodyNormals.forEach { putFloat(it) } }.array()
        val uvBytes = ByteBuffer.allocate(bodyUvs.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            .apply { bodyUvs.forEach { putFloat(it) } }.array()
        val binary = base + normalsBytes + uvBytes + png + (if (imageCount == 2) png else ByteArray(0))
        val normalViewOffset = base.size
        val uvViewOffset = normalViewOffset + normalsBytes.size
        val firstImageOffset = uvViewOffset + uvBytes.size
        return glb(
            texturedJson(
                imageCount,
                binary.size,
                normalViewOffset,
                uvViewOffset,
                firstImageOffset,
                png.size,
            ),
            binary,
        )
    }

    private fun texturedJson(
        imageCount: Int,
        bufferLength: Int,
        normalViewOffset: Int,
        uvViewOffset: Int,
        firstImageOffset: Int,
        pngLength: Int,
    ): String {
        val baseViews = """
            {"buffer":0,"byteOffset":0,"byteLength":96},
            {"buffer":0,"byteOffset":96,"byteLength":72},
            {"buffer":0,"byteOffset":168,"byteLength":48},
            {"buffer":0,"byteOffset":216,"byteLength":32},
            {"buffer":0,"byteOffset":248,"byteLength":12}
        """
        val imageViews = (0 until imageCount).joinToString(",") { index ->
            "{\"buffer\":0,\"byteOffset\":${firstImageOffset + index * pngLength},\"byteLength\":$pngLength}"
        }
        val secondPrimitive = if (imageCount == 2) {
            ",{\"attributes\":{\"POSITION\":0,\"NORMAL\":5,\"TEXCOORD_0\":6},\"indices\":1,\"material\":1}"
        } else {
            ""
        }
        return """
            {"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0,1]}],
             "nodes":[{"name":"body","mesh":0},{"name":"screen","mesh":1}],
             "meshes":[
               {"primitives":[{"attributes":{"POSITION":0,"NORMAL":5,"TEXCOORD_0":6},"indices":1,"material":0}$secondPrimitive]},
               {"primitives":[{"attributes":{"POSITION":2,"TEXCOORD_0":3},"indices":4}]}
             ],
             "materials":[${(0 until imageCount).joinToString(",") { "{\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":$it}}}" }}],
             "textures":[${(0 until imageCount).joinToString(",") { "{\"source\":$it}" }}],
             "images":[${(0 until imageCount).joinToString(",") { "{\"bufferView\":${7 + it},\"mimeType\":\"image/png\"}" }}],
             "buffers":[{"byteLength":$bufferLength}],
             "bufferViews":[$baseViews,
               {"buffer":0,"byteOffset":$normalViewOffset,"byteLength":96},
               {"buffer":0,"byteOffset":$uvViewOffset,"byteLength":64},
               $imageViews],
             "accessors":[
               {"bufferView":0,"componentType":5126,"count":8,"type":"VEC3"},
               {"bufferView":1,"componentType":5123,"count":36,"type":"SCALAR"},
               {"bufferView":2,"componentType":5126,"count":4,"type":"VEC3"},
               {"bufferView":3,"componentType":5126,"count":4,"type":"VEC2"},
               {"bufferView":4,"componentType":5123,"count":6,"type":"SCALAR"},
               {"bufferView":5,"componentType":5126,"count":8,"type":"VEC3"},
               {"bufferView":6,"componentType":5126,"count":8,"type":"VEC2"}
             ]}
        """
    }
}
