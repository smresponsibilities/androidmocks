package com.androidmocks.app

import com.androidmocks.model.CameraRig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.tan
import kotlin.math.exp
import kotlin.math.roundToInt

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

    // 81 positions, normalized RGBA8 colors, and 128 triangles.
    private const val GRID = 9
    private const val COUNT = GRID*GRID
    private const val POSITION_BYTES = COUNT*12
    private const val COLOR_BYTES = COUNT*4
    private const val INDEX_COUNT = (GRID-1)*(GRID-1)*6
    private const val BIN_BYTES = POSITION_BYTES+COLOR_BYTES+INDEX_COUNT*2

    /** Linear-light radial sweep; center slightly above the image midpoint.
     * Camera-aligned transform and crop contract remain unchanged.
     */
    fun luminance(x:Float,y:Float):Float {
        val radius=(x*x+(y-.15f)*(y-.15f)).toDouble()
        return (.10+.90*exp(-1.8*radius)).toFloat()
    }

    fun glb(): ByteBuffer {
        val json = """{"asset":{"version":"2.0"},"extensionsUsed":["KHR_materials_unlit"],"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":0,"COLOR_0":1},"indices":2,"material":0}]}],"materials":[{"extensions":{"KHR_materials_unlit":{}},"doubleSided":true,"pbrMetallicRoughness":{"baseColorFactor":[1,1,1,1]}}],"buffers":[{"byteLength":$BIN_BYTES}],"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":$POSITION_BYTES,"target":34962},{"buffer":0,"byteOffset":$POSITION_BYTES,"byteLength":$COLOR_BYTES,"target":34962},{"buffer":0,"byteOffset":${POSITION_BYTES+COLOR_BYTES},"byteLength":${INDEX_COUNT*2},"target":34963}],"accessors":[{"bufferView":0,"componentType":5126,"count":$COUNT,"type":"VEC3","min":[-1,-1,0],"max":[1,1,0]},{"bufferView":1,"componentType":5121,"normalized":true,"count":$COUNT,"type":"VEC4"},{"bufferView":2,"componentType":5123,"count":$INDEX_COUNT,"type":"SCALAR"}]}"""
        val padded = json.padEnd((json.length+3)/4*4).toByteArray(Charsets.UTF_8)
        val total = 12+8+padded.size+8+BIN_BYTES
        fun coordinate(i:Int)=2f*i/(GRID-1)-1f
        return ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0x46546c67); putInt(2); putInt(total)
            putInt(padded.size); putInt(0x4e4f534a); put(padded)
            putInt(BIN_BYTES); putInt(0x004e4942)
            for(y in 0 until GRID) for(x in 0 until GRID) {
                putFloat(coordinate(x)); putFloat(coordinate(y)); putFloat(0f)
            }
            for(y in 0 until GRID) for(x in 0 until GRID) {
                val value=(255*luminance(coordinate(x),coordinate(y))).roundToInt().toByte()
                repeat(3) { put(value) }
                put(255.toByte())
            }
            for(y in 0 until GRID-1) for(x in 0 until GRID-1) {
                val a=y*GRID+x; val b=a+1; val c=a+GRID; val d=c+1
                putShort(a.toShort()); putShort(b.toShort()); putShort(d.toShort())
                putShort(a.toShort()); putShort(d.toShort()); putShort(c.toShort())
            }
            flip()
        }
    }
}
