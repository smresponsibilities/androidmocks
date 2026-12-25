package com.androidmocks.studio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Minimal valid synthetic GLB and manifest bytes for instrumentation tests. */
object SyntheticDeviceAsset {
    private val json: String = """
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

    fun glb(): ByteArray {
        val payload = ByteBuffer.allocate(260).order(ByteOrder.LITTLE_ENDIAN)
        floatArrayOf(
            -0.04f, -0.08f, -0.005f,
            0.04f, -0.08f, -0.005f,
            0.04f, 0.08f, -0.005f,
            -0.04f, 0.08f, -0.005f,
            -0.04f, -0.08f, 0.005f,
            0.04f, -0.08f, 0.005f,
            0.04f, 0.08f, 0.005f,
            -0.04f, 0.08f, 0.005f,
        ).forEach { payload.putFloat(it) }
        intArrayOf(
            0, 1, 2, 0, 2, 3, 4, 6, 5, 4, 7, 6,
            0, 4, 5, 0, 5, 1, 1, 5, 6, 1, 6, 2,
            2, 6, 7, 2, 7, 3, 3, 7, 4, 3, 4, 0,
        ).forEach { payload.putShort(it.toShort()) }
        floatArrayOf(
            -0.03f, -0.07f, 0.005f,
            0.03f, -0.07f, 0.005f,
            0.03f, 0.07f, 0.005f,
            -0.03f, 0.07f, 0.005f,
        ).forEach { payload.putFloat(it) }
        floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f).forEach { payload.putFloat(it) }
        intArrayOf(0, 1, 2, 0, 2, 3).forEach { payload.putShort(it.toShort()) }
        return glbFrom(json, payload.array())
    }

    fun manifestJson(bytes: ByteArray): String {
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
        return """
            {"schemaVersion":1,"id":"user-generic-device","displayName":"Generic device",
             "sha256":"$sha256","dimensionsMeters":{"width":0.08,"height":0.16,"depth":0.01},
             "screenAspect":${0.06f / 0.14f}}
        """
    }

    private fun glbFrom(json: String, binary: ByteArray): ByteArray {
        val jsonBytes = json.toByteArray()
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
}
