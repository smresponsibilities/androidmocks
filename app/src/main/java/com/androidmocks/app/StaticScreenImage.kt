package com.androidmocks.app

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

internal class AnimatedScreenImage : IOException("A screen image must be a still")

/** Distinguish real animation metadata from text or compressed pixels that
 * happen to contain a four-byte chunk name. Seek only in the bounded private
 * staged file; Android still validates and decodes its actual image data.
 */
internal object StaticScreenImage {
    fun check(file:File,mime:String) {
        if(mime=="image/jpeg") return
        RandomAccessFile(file,"r").use { image ->
            when(mime) {
                "image/png" -> checkPng(image)
                "image/webp" -> checkWebP(image)
                else -> invalid()
            }
        }
    }

    private fun checkPng(image:RandomAccessFile) {
        if(image.length()<8 || image.readInt()!=0x89504e47.toInt() || image.readInt()!=0x0d0a1a0a) invalid()
        val end=image.length()
        repeat(MAX_CHUNKS) {
            if(end-image.filePointer<12) invalid()
            val length=image.readInt().toLong() and UINT_MASK
            val kind=image.readInt()
            val next=image.filePointer+length+4 // the CRC follows the chunk data
            if(next>end) invalid()
            when(kind) {
                // acTL, fcTL and fdAT. Do not collapse animation to PNG's fallback IDAT.
                0x6163544c,0x6663544c,0x66644154 -> throw AnimatedScreenImage()
                0x49454e44 -> { if(length!=0L) invalid(); return } // IEND
            }
            image.seek(next)
        }
        invalid()
    }

    private fun checkWebP(image:RandomAccessFile) {
        if(image.length()<12 || image.readInt()!=0x52494646) invalid() // RIFF
        val end=image.littleLength()+8
        if(end !in 12..image.length() || image.readInt()!=0x57454250) invalid() // WEBP
        repeat(MAX_CHUNKS) {
            val remaining=end-image.filePointer
            if(remaining==0L) return
            if(remaining<8) invalid()
            val kind=image.readInt()
            val length=image.littleLength()
            val next=image.filePointer+length+(length and 1L)
            if(next>end) invalid()
            when(kind) {
                0x414e494d,0x414e4d46 -> throw AnimatedScreenImage() // ANIM, ANMF
                0x56503858 -> { // VP8X: animation flag, even if the frames are missing.
                    if(length!=10L) invalid()
                    if(image.readUnsignedByte() and 2 != 0) throw AnimatedScreenImage()
                }
            }
            image.seek(next)
        }
        invalid()
    }

    private fun RandomAccessFile.littleLength():Long = Integer.reverseBytes(readInt()).toLong() and UINT_MASK
    private fun invalid():Nothing = throw IOException("Invalid screen image container")
    private const val UINT_MASK=0xffff_ffffL
    private const val MAX_CHUNKS=65_536
}
