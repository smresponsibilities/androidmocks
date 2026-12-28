package com.androidmocks.app

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import java.util.zip.CRC32
import org.junit.Assert.*
import org.junit.Test

class StaticScreenImageTest {
    private val png=decode("iVBORw0KGgoAAAANSUhEUgAAABAAAAAgCAIAAACU62+bAAAAHklEQVR4nGNk+M9AEmAiTfmohlENoxpGNYxqGJoaAOJcAT+XfcUpAAAAAElFTkSuQmCC")
    private val pngAnimated=decode("iVBORw0KGgoAAAANSUhEUgAAABAAAAAgCAIAAACU62+bAAAACGFjVEwAAAACAAAAAPONk3AAAAAaZmNUTAAAAAAAAAAQAAAAIAAAAAAAAAAAAAEACgAAr+Fu9AAAAB5JREFUeJxjZPjPQBJgIk35qIZRDaMaRjWMahiaGgDiXAE/l33FKQAAABpmY1RMAAAAAQAAABAAAAAgAAAAAAAAAAAAAQAKAAA0koQgAAAAI2ZkQVQAAAACeJxjZGD4z0AKYCJJ9aiGUQ2jGkY1jGoYohoA4V0BP7YbTdYAAAAASUVORK5CYII=")
    private val webp=decode("UklGRhwAAABXRUJQVlA4TA8AAAAvD8AHAAfQ/4j+ByKi/wEA")
    private val webpAnimated=decode("UklGRoQAAABXRUJQVlA4WAoAAAACAAAADwAAHwAAQU5JTQYAAAAAAAAAAABBTk1GKAAAAAAAAAAAAA8AAB8AAGQAAAJWUDhMDwAAAC8PwAcAB9D/iP4HIqL/AQBBTk1GKAAAAAAAAAAAAA8AAB8AAGQAAABWUDhMDwAAAC8PwAcABxDR//4HIqL/AQA=")

    @Test fun admitsStaticImagesAndIgnoresChunkNamesInsideStaticMetadata() {
        check(png,"image/png")
        check(webp,"image/webp")
        val text="Note\u0000Mention acTL fcTL fdAT, but this is ordinary text".toByteArray()
        val payload="example ANIM ANMF".toByteArray()
        val pngWithText=png.copyOfRange(0,33)+pngChunk("tEXt",text)+png.copyOfRange(33,png.size)
        check(pngWithText,"image/png")
        val withOddChunk=webp+riffChunk("XMP ",payload)
        putLittleLength(withOddChunk,4,withOddChunk.size-8)
        check(withOddChunk,"image/webp")
    }

    @Test fun identifiesDeclaredAnimationAndActualFramesEvenIfTheFeatureFlagIsRemoved() {
        assertThrows(AnimatedScreenImage::class.java) { check(pngAnimated,"image/png") }
        assertThrows(AnimatedScreenImage::class.java) { check(webpAnimated,"image/webp") }
        val framesWithoutFlag=webpAnimated.copyOf().apply { this[20]=0 }
        assertThrows(AnimatedScreenImage::class.java) { check(framesWithoutFlag,"image/webp") }
        val flagWithoutFrames=webpAnimated.copyOf(30).apply { putLittleLength(this,4,size-8) }
        assertThrows(AnimatedScreenImage::class.java) { check(flagWithoutFrames,"image/webp") }
    }

    @Test fun rejectsTruncatedAndUnsignedOversizedChunksWithoutScanningTheirPayload() {
        val bad=mapOf(
            "image/png" to listOf(png.copyOf(png.size-1),png.copyOf().apply { this[8]=(-1).toByte() }),
            "image/webp" to listOf(webp.copyOf(webp.size-1),webp.copyOf().apply { this[19]=(-1).toByte() })
        )
        for((mime,samples) in bad) for(bytes in samples) {
            val rejected=assertThrows(IOException::class.java) { check(bytes,mime) }
            assertFalse(rejected is AnimatedScreenImage)
        }
    }

    private fun check(bytes:ByteArray,mime:String) {
        val file=Files.createTempFile("bounded-still-header",".tmp").toFile()
        try { file.writeBytes(bytes); StaticScreenImage.check(file,mime) } finally { file.delete() }
    }
    private fun decode(base64:String)=Base64.getDecoder().decode(base64)

    private fun putLittleLength(bytes:ByteArray,offset:Int,length:Int) {
        repeat(4) { bytes[offset+it]=(length ushr (8*it)).toByte() }
    }
    private fun riffChunk(type:String,data:ByteArray):ByteArray {
        val size=ByteArray(4).apply { putLittleLength(this,0,data.size) }
        return type.toByteArray()+size+data+ByteArray(data.size%2)
    }
    private fun pngChunk(type:String,data:ByteArray):ByteArray {
        val payload=type.toByteArray()+data
        val crc=CRC32().apply { update(payload) }.value
        return ByteArrayOutputStream().apply {
            DataOutputStream(this).apply { writeInt(data.size); write(payload); writeInt(crc.toInt()) }
        }.toByteArray()
    }
}
