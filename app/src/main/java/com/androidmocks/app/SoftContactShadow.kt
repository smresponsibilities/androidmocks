package com.androidmocks.app

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import com.androidmocks.model.CameraRig
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Original procedural contact matte. No shadow-map receiver or external asset.
 * Geometry is a unit XZ quad at y=0; transform is in world metres.
 */
internal object SoftContactShadow {
    private const val EDGE=64
    fun alpha(x:Double,z:Double):Int {
        val r=sqrt(x*x+z*z)
        // Smooth taper to exact zero before reaching any edge.
        val taper=((.92-r)/.20).coerceIn(0.0,1.0)
        val profile=.30*exp(-12*r*r)+.18*exp(-3*r*r)
        return (255*profile*taper*taper*(3-2*taper)).roundToInt()
    }

    fun opacity(eyeY:Double,floorY:Double):Float =
        ((eyeY-floorY-.015)/.03).coerceIn(0.0,1.0).toFloat()

    fun transform(centerX:Float,minY:Float,centerZ:Float,halfWidth:Float,
                  halfDepth:Float,lightX:Float,lightZ:Float):FloatArray {
        require(listOf(centerX,minY,centerZ,halfWidth,halfDepth,lightX,lightZ).all { it.isFinite() })
        require(halfWidth>0 && halfDepth>0)
        val rx=halfWidth*1.85f
        val rz=maxOf(halfDepth*2f,halfWidth*.95f)
        // The directional-light vector points in the direction rays travel.
        return floatArrayOf(rx,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,rz,0f,
            centerX+lightX*.012f,minY-.002f,centerZ+lightZ*.012f,1f)
    }

    /** Camera-facing ambient matte, faded out below the floor and above shallow views. */
    fun behindOpacity(rig:CameraRig,floorY:Double,explicit:Boolean=false):Float {
        val elevation=(rig.position.y-rig.target.y)/rig.distanceMeters
        val angleFade=if(explicit) 1.0 else (1-abs(elevation)/.309).coerceIn(0.0,1.0)
        return (.65*angleFade*opacity(rig.position.y,floorY)).toFloat()
    }
    fun behindTransform(rig:CameraRig,center:FloatArray,half:FloatArray,lx:Float,ly:Float,lz:Float):FloatArray {
        val eye=rig.position;val up=rig.up
        val bx=(eye.x-rig.target.x)/rig.distanceMeters
        val by=(eye.y-rig.target.y)/rig.distanceMeters
        val bz=(eye.z-rig.target.z)/rig.distanceMeters
        val rx=up.y*bz-up.z*by;val ry=up.z*bx-up.x*bz;val rz=up.x*by-up.y*bx
        fun extent(x:Double,y:Double,z:Double)=abs(x)*half[0]+abs(y)*half[1]+abs(z)*half[2]
        val depth=extent(bx,by,bz)+.012
        val sx=extent(rx,ry,rz)*1.9;val sz=extent(up.x,up.y,up.z)*1.45
        val dot=lx*bx+ly*by+lz*bz
        return doubleArrayOf(rx*sx,ry*sx,rz*sx,0.0,bx,by,bz,0.0,up.x*sz,up.y*sz,up.z*sz,0.0,
            center[0]-bx*depth+(lx-dot*bx)*.012,center[1]-by*depth+(ly-dot*by)*.012,
            center[2]-bz*depth+(lz-dot*bz)*.012,1.0).map {it.toFloat()}.toFloatArray()
    }

    /** PNG with black straight RGB and bounded alpha; generated once per asset. */
    internal fun png():ByteArray {
        val raw=ByteArrayOutputStream()
        DeflaterOutputStream(raw).use { out ->
            for(y in 0 until EDGE) {
                out.write(0)
                for(x in 0 until EDGE) {
                    out.write(0);out.write(0);out.write(0)
                    out.write(alpha(2.0*x/(EDGE-1)-1,2.0*y/(EDGE-1)-1))
                }
            }
        }
        val bytes=ByteArrayOutputStream()
        val out=DataOutputStream(bytes)
        out.write(byteArrayOf(-119,80,78,71,13,10,26,10))
        fun chunk(name:String,data:ByteArray) {
            val type=name.toByteArray(Charsets.US_ASCII)
            out.writeInt(data.size);out.write(type);out.write(data)
            out.writeInt(CRC32().apply { update(type);update(data) }.value.toInt())
        }
        chunk("IHDR",ByteBuffer.allocate(13).putInt(EDGE).putInt(EDGE)
            .put(8).put(6).put(0).put(0).put(0).array())
        chunk("IDAT",raw.toByteArray())
        chunk("IEND",byteArrayOf())
        return bytes.toByteArray()
    }

    fun glb():ByteBuffer {
        val png=png()
        val bin=(92+png.size+3)/4*4
        val json="""{"asset":{"version":"2.0"},"extensionsUsed":["KHR_materials_unlit"],"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":0,"TEXCOORD_0":1},"indices":2,"material":0}]}],"materials":[{"extensions":{"KHR_materials_unlit":{}},"doubleSided":true,"alphaMode":"BLEND","pbrMetallicRoughness":{"baseColorFactor":[1,1,1,1],"baseColorTexture":{"index":0}}}],"textures":[{"source":0,"sampler":0}],"samplers":[{"magFilter":9729,"minFilter":9729,"wrapS":33071,"wrapT":33071}],"images":[{"bufferView":3,"mimeType":"image/png"}],"buffers":[{"byteLength":$bin}],"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":48,"target":34962},{"buffer":0,"byteOffset":48,"byteLength":32,"target":34962},{"buffer":0,"byteOffset":80,"byteLength":12,"target":34963},{"buffer":0,"byteOffset":92,"byteLength":${png.size}}],"accessors":[{"bufferView":0,"componentType":5126,"count":4,"type":"VEC3","min":[-1,0,-1],"max":[1,0,1]},{"bufferView":1,"componentType":5126,"count":4,"type":"VEC2"},{"bufferView":2,"componentType":5123,"count":6,"type":"SCALAR"}]}"""
        val metadata=json.padEnd((json.length+3)/4*4).toByteArray(Charsets.UTF_8)
        val total=28+metadata.size+bin
        return ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0x46546c67);putInt(2);putInt(total)
            putInt(metadata.size);putInt(0x4e4f534a);put(metadata)
            putInt(bin);putInt(0x004e4942)
            for(value in floatArrayOf(-1f,0f,-1f, -1f,0f,1f, 1f,0f,1f, 1f,0f,-1f)) putFloat(value)
            for(value in floatArrayOf(0f,0f,0f,1f,1f,1f,1f,0f)) putFloat(value)
            for(value in shortArrayOf(0,1,2,0,2,3)) putShort(value)
            put(png)
            while(position()<total) put(0)
            flip()
        }
    }
}
