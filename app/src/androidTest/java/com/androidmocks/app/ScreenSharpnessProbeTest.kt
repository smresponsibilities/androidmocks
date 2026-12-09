package com.androidmocks.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.*
import com.google.android.filament.Filament
import com.google.android.filament.gltfio.Gltfio
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** V0: isolate the fitted texture height, not a visual acceptance or Paper implementation. */
@RunWith(AndroidJUnit4::class)
class ScreenSharpnessProbeTest {
    @Test fun compareFittedTextureHeight() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val dir=File(context.cacheDir,"screen-sharpness-probe").apply { mkdirs() }
        val device=StudioDevice.PHONE
        val sourceHeight=2048
        val sourceWidth=(sourceHeight*device.screenAspect).roundToInt()
        val input=File(dir,"source.png")
        val source=Bitmap.createBitmap(sourceWidth,sourceHeight,Bitmap.Config.ARGB_8888)
        try {
            val canvas=Canvas(source)
            val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            canvas.drawColor(Color.rgb(244,241,232))
            paint.color=Color.rgb(28,46,40)
            for((index,px) in listOf(12f,16f,20f,24f,32f,40f).withIndex()) {
                paint.textSize=px
                canvas.drawText("Field Notes 0123456789",40f,540f+index*90f,paint)
            }
            // Fine bars and a slanted edge; source created at native diagnostic resolution.
            for(i in 0 until 120) {
                paint.color=if(i%2==0) Color.BLACK else Color.WHITE
                canvas.drawRect(100f+i*3f,1100f,103f+i*3f,1260f,paint)
            }
            paint.color=Color.BLACK
            canvas.drawPath(android.graphics.Path().apply {
                moveTo(100f,1350f);lineTo(400f,1375f);lineTo(400f,1600f)
                lineTo(100f,1600f);close()
            },paint)
            input.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.PNG,100,it)) }
        } finally { source.recycle() }
        val bitmap=PhotoImport.decode(input)
        var session:RenderSession?=null
        var unsafe=false
        try {
            assertEquals(sourceWidth,bitmap.width)
            assertEquals(sourceHeight,bitmap.height)
            Filament.init()
            Gltfio.init()
            val model=context.assets.open(device.assetName).use { it.readBytes() }
            val probe=context.assets.open("studio-reflections.amibl").use { it.readBytes() }
            val render=RenderSession.open(ByteBuffer.wrap(model),probe)
            session=render
            val size=StillSize(1536,2048)
            val rig=device.bound(device.homeRig().dolly(.72))
            render.studioDevice=device
            render.background(StudioBackground.IVORY)
            render.lighting(StudioLighting.NEUTRAL)
            render.contactShadows(false)
            render.focus(StudioFocus.OFF)
            render.finish(StudioFinish.TITANIUM)
            render.glare(StudioGlare.OFF)
            render.resize(size.width,size.height)
            val report=mutableListOf("sdk=${Build.VERSION.SDK_INT}","fingerprint=${Build.FINGERPRINT}",
                "source=${sourceWidth}x${sourceHeight}","decoded=${bitmap.width}x${bitmap.height}",
                "output=${size.width}x${size.height}","focus=OFF","glare=OFF","fit=CONTAIN")
            for(height in listOf(1536,2048)) {
                val fitted=screenPixels(bitmap,device,ScreenFit.CONTAIN,height)
                assertEquals(height,fitted.height)
                assertEquals((height*device.screenAspect).roundToInt(),fitted.width)
                render.setScreen(fitted)
                val latch=CountDownLatch(1)
                var pixels:ByteBuffer?=null
                render.captureStill(rig,size.width,size.height,size,false,rig) {
                    pixels=it
                    latch.countDown()
                }
                assertTrue("Readback ${height}",latch.await(45,TimeUnit.SECONDS))
                val png=StillPng.encode(size,requireNotNull(pixels))
                val file=File(dir,"fit-${height}.png")
                file.writeBytes(png)
                val image=requireNotNull(BitmapFactory.decodeByteArray(png,0,png.size))
                try {
                    assertEquals(size.width,image.width)
                    assertEquals(size.height,image.height)
                    assertEquals(255,Color.alpha(image.getPixel(size.width/2,size.height/2)))
                } finally { image.recycle() }
                report.add("fit_${height}=${fitted.width}x${fitted.height};sha256=${VerifiedVideoBytes.identify(file).sha256}")
            }
            File(dir,"report.txt").writeText(report.joinToString("\n",postfix="\n"))
        } catch(failure:Throwable) {
            unsafe=failure is NativeCleanupFailure || (failure is Error && failure !is AssertionError)
            throw failure
        } finally {
            bitmap.recycle()
            if(!unsafe) session?.close()
        }
    }
}
