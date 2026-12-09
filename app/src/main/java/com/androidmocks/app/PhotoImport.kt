package com.androidmocks.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import androidx.core.graphics.createBitmap
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Only private temporary staging; never persist provider URI or original content. */
internal object PhotoImport {
    const val MAX_BYTES = 50L * 1024 * 1024
    private const val MAX_EDGE = 2048
    private const val MAX_SOURCE_PIXELS = 100_000_000L

    fun read(context: Context, uri: Uri): Bitmap {
        require(uri.scheme == "content")
        val staged = File.createTempFile("photo-", ".tmp", context.cacheDir)
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input)
                stage(input, staged)
            }
            return decode(staged)
        } finally {
            staged.delete()
        }
    }

    internal fun stage(input: InputStream, file: File, limit: Long = MAX_BYTES) {
        require(limit in 1..MAX_BYTES)
        file.outputStream().use { output ->
            val buffer = ByteArray(32 * 1024)
            var total = 0L
            while (true) {
                if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
                val n = input.read(buffer)
                if (n < 0) break
                if (n == 0) throw java.io.IOException("Empty stream read")
                total += n
                require(total <= limit)
                output.write(buffer, 0, n)
            }
            require(total > 0)
        }
    }

    private fun dimensions(w: Int, h: Int) {
        require(w > 0 && h > 0 && w.toLong()*h <= MAX_SOURCE_PIXELS) { "Image dimensions exceed source pixel budget" }
    }

    internal fun decode(file: File): Bitmap {
        val header = file.inputStream().use { it.readNBytesCompat(12) }
        val jpeg = header.size >= 3 && header[0].toInt() and 255 == 255 &&
            header[1].toInt() and 255 == 216 && header[2].toInt() and 255 == 255
        val png = header.size >= 8 && header.take(8).map { it.toInt() and 255 } ==
            listOf(137,80,78,71,13,10,26,10)
        val webp = header.size >= 12 && String(header,0,4,Charsets.US_ASCII) == "RIFF" &&
            String(header,8,4,Charsets.US_ASCII) == "WEBP"
        require(jpeg || png || webp)
        if(png) StaticImageContainer.requirePng(file,::dimensions)
        if(webp) StaticImageContainer.requireWebp(file)
        val decoded = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                dimensions(info.size.width, info.size.height)
                require(!info.isAnimated)
                val scale = min(1.0, MAX_EDGE.toDouble()/max(info.size.width, info.size.height))
                decoder.setTargetSize(max(1,(info.size.width*scale).roundToInt()), max(1,(info.size.height*scale).roundToInt()))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            dimensions(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (ceil(max(bounds.outWidth,bounds.outHeight).toDouble()/sample) > MAX_EDGE) sample *= 2
            val raw = requireNotNull(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
            }))
            val orientation = try {
                ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } catch (_: java.io.IOException) { ExifInterface.ORIENTATION_NORMAL }
            val matrix = orientationMatrix(orientation)
            try {
                Bitmap.createBitmap(raw,0,0,raw.width,raw.height,matrix,true).also { if (it !== raw) raw.recycle() }
            } catch (e: RuntimeException) { raw.recycle(); throw e }
        }
        try {
            require(decoded.width in 1..MAX_EDGE && decoded.height in 1..MAX_EDGE)
            // New 8-bit sRGB bitmap; no Gainmap or source metadata is carried forward.
            val sdr = createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888,
                false, ColorSpace.get(ColorSpace.Named.SRGB))
            Canvas(sdr).apply {
                drawColor(Color.BLACK)
                drawBitmap(decoded,0f,0f,Paint(Paint.FILTER_BITMAP_FLAG))
            }
            return sdr
        } finally { decoded.recycle() }
    }

    internal fun orientationMatrix(orientation: Int) = Matrix().apply {
        when (orientation) {
            2 -> setScale(-1f,1f)
            3 -> setRotate(180f)
            4 -> setScale(1f,-1f)
            5 -> { setRotate(90f); postScale(-1f,1f) }
            6 -> setRotate(90f)
            7 -> { setRotate(270f); postScale(-1f,1f) }
            8 -> setRotate(270f)
        }
    }

    private fun InputStream.readNBytesCompat(n: Int): ByteArray {
        val buffer = ByteArray(n)
        var offset = 0
        while (offset < n) {
            val count = read(buffer,offset,n-offset)
            if (count <= 0) break
            offset += count
        }
        return buffer.copyOf(offset)
    }
}

internal enum class ScreenFit { CONTAIN, COVER }

internal data class ScreenPixels(val width: Int, val height: Int, val rgba: ByteBuffer)

internal fun screenPixels(photo: Bitmap, device: com.androidmocks.model.StudioDevice, fit: ScreenFit,
    targetHeight: Int = 1536): ScreenPixels {
    // Existing preview/video contract stays at 1536; higher resolution is a bounded still diagnostic.
    require(targetHeight in 1536..2048)
    val aspect = device.screenAspect
    val h = targetHeight
    val w = (h*aspect).roundToInt()
    val scale = if (fit == ScreenFit.CONTAIN) min(w.toFloat()/photo.width,h.toFloat()/photo.height)
        else max(w.toFloat()/photo.width,h.toFloat()/photo.height)
    val dw = photo.width*scale
    val dh = photo.height*scale
    val fitted = createBitmap(w,h,Bitmap.Config.ARGB_8888,false,ColorSpace.get(ColorSpace.Named.SRGB))
    try {
        Canvas(fitted).apply {
            drawColor(Color.BLACK)
            drawBitmap(photo,null,RectF((w-dw)/2,(h-dh)/2,(w+dw)/2,(h+dh)/2),Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val rgba = ByteBuffer.allocateDirect(w*h*4)
        // Android ARGB_8888 native pixel packing is RGBA on little-endian targets.
        // Keep explicit conversion for unexpected stride or byte order.
        if (fitted.rowBytes == w*4 && java.nio.ByteOrder.nativeOrder() == java.nio.ByteOrder.LITTLE_ENDIAN) {
            fitted.copyPixelsToBuffer(rgba)
        } else {
            val row = IntArray(w)
            for (y in 0 until h) {
                fitted.getPixels(row,0,w,0,y,w,1)
                for (pixel in row) {
                    rgba.put(Color.red(pixel).toByte()); rgba.put(Color.green(pixel).toByte())
                    rgba.put(Color.blue(pixel).toByte()); rgba.put(255.toByte())
                }
            }
        }
        rgba.flip()
        return ScreenPixels(w,h,rgba)
    } finally { fitted.recycle() }
}
