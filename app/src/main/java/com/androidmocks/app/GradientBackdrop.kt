package com.androidmocks.app

import com.androidmocks.model.CameraRig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.tan

/** Original unlit, depth-tested quad. It is not a light source or a shadow receiver. */
internal object GradientBackdrop {
    const val LAYER = 0x02
    private const val DEPTH = 8.0

    /** Column-major camera-aligned transform. A 1% margin covers edge rasterization. */
    fun transform(rig: CameraRig, width: Int, height: Int): FloatArray {
        require(width > 0 && height > 0)
        val eye = rig.position
        val up = rig.up
        val bx = (eye.x-rig.target.x)/rig.distanceMeters
        val by = (eye.y-rig.target.y)/rig.distanceMeters
        val bz = (eye.z-rig.target.z)/rig.distanceMeters
        val rx = up.y*bz-up.z*by
        val ry = up.z*bx-up.x*bz
        val rz = up.x*by-up.y*bx
        val sy = 1.01*DEPTH*tan(rig.verticalFovDegrees*PI/360.0)
        val sx = sy*width/height
        return doubleArrayOf(
            rx*sx,ry*sx,rz*sx,0.0,
            up.x*sy,up.y*sy,up.z*sy,0.0,
            bx,by,bz,0.0,
            eye.x-bx*DEPTH,eye.y-by*DEPTH,eye.z-bz*DEPTH,1.0
        ).map { it.toFloat() }.toFloatArray()
    }

    /** 4 positions (48 B), 4 linear RGB colors (48 B), 6 ushort indices (12 B). */
    fun glb(): ByteBuffer {
        val json = """{"asset":{"version":"2.0"},"extensionsUsed":["KHR_materials_unlit"],"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":0,"COLOR_0":1},"indices":2,"material":0}]}],"materials":[{"extensions":{"KHR_materials_unlit":{}},"doubleSided":true,"pbrMetallicRoughness":{"baseColorFactor":[1,1,1,1]}}],"buffers":[{"byteLength":108}],"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":48,"target":34962},{"buffer":0,"byteOffset":48,"byteLength":48,"target":34962},{"buffer":0,"byteOffset":96,"byteLength":12,"target":34963}],"accessors":[{"bufferView":0,"componentType":5126,"count":4,"type":"VEC3","min":[-1,-1,0],"max":[1,1,0]},{"bufferView":1,"componentType":5126,"count":4,"type":"VEC3"},{"bufferView":2,"componentType":5123,"count":6,"type":"SCALAR"}]}"""
        val padded = json.padEnd((json.length+3)/4*4).toByteArray(Charsets.UTF_8)
        val total = 12+8+padded.size+8+108
        return ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0x46546c67); putInt(2); putInt(total)
            putInt(padded.size); putInt(0x4e4f534a); put(padded)
            putInt(108); putInt(0x004e4942)
            floatArrayOf(-1f,-1f,0f, 1f,-1f,0f, 1f,1f,0f, -1f,1f,0f).forEach { putFloat(it) }
            repeat(2) { repeat(3) { putFloat(0.10f) } }
            repeat(2) { repeat(3) { putFloat(1f) } }
            intArrayOf(0,1,2,0,2,3).forEach { putShort(it.toShort()) }
            flip()
        }
    }
}
