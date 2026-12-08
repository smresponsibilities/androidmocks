package com.androidmocks.app

import java.io.File
import java.io.RandomAccessFile

/** Bounded container inspection before platform decoding. Reject animation even
 * on BitmapFactory, which can otherwise return a single frame. This does not
 * validate compressed image data or replace the platform decoder.
 */
internal object StaticImageContainer {
    private const val MAX_CHUNKS = 65_536

    fun requirePng(file: File, dimensions: (Int, Int) -> Unit) = RandomAccessFile(file,"r").use { input ->
        require(input.length()>=8 && input.readLong()==0x89504e470d0a1a0aUL.toLong())
        var chunks=0
        var hasData=false
        while(input.filePointer<input.length()) {
            require(++chunks<=MAX_CHUNKS && input.length()-input.filePointer>=12)
            val size=input.readInt().toLong() and 0xffffffffL
            val type=input.readInt()
            require(size<=input.length()-input.filePointer-4)
            require(type!=0x6163544c && type!=0x6663544c && type!=0x66644154) { "Animated PNG is unsupported" }
            val end=input.filePointer+size+4
            if(chunks==1) {
                require(type==0x49484452 && size==13L)
                val width=input.readInt()
                val height=input.readInt()
                require(width>0 && height>0)
                dimensions(width,height)
            }
            if(type==0x49444154) hasData=true
            input.seek(end) // payload and CRC; decoder validates pixels
            if(type==0x49454e44) {
                require(size==0L && hasData && input.filePointer==input.length())
                return@use
            }
        }
        throw IllegalArgumentException("Missing PNG end chunk")
    }

    fun requireWebp(file: File) = RandomAccessFile(file,"r").use { input ->
        require(input.length()>=12 && input.readInt()==0x52494646)
        val declared=Integer.reverseBytes(input.readInt()).toLong() and 0xffffffffL
        require(declared>=4 && declared+8==input.length() && input.readInt()==0x57454250)
        var chunks=0
        var images=0
        while(input.filePointer<input.length()) {
            require(++chunks<=MAX_CHUNKS && input.length()-input.filePointer>=8)
            val type=input.readInt()
            val size=Integer.reverseBytes(input.readInt()).toLong() and 0xffffffffL
            val padded=size+(size and 1L)
            require(padded<=input.length()-input.filePointer)
            val end=input.filePointer+padded
            require(type!=0x414e494d && type!=0x414e4d46) { "Animated WebP is unsupported" }
            if(type==0x56503858) {
                require(chunks==1 && size==10L)
                require(input.readUnsignedByte() and 2==0) { "Animated WebP is unsupported" }
            }
            if(type==0x56503820 || type==0x5650384c) { require(size>0); images++ }
            input.seek(end)
        }
        require(images==1)
    }
}
