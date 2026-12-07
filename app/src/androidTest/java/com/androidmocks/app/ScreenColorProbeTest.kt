package com.androidmocks.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.*
import com.google.android.filament.Filament
import com.google.android.filament.ToneMapper
import com.google.android.filament.gltfio.Gltfio
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Compare explicit alternatives against the actual production grade, using PNG. */
@RunWith(AndroidJUnit4::class)
class ScreenColorProbeTest {
    @Test fun compareStillToneMappers() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val dir=File(context.cacheDir,"screen-color-probe").apply { mkdirs() }
        val colors=linkedMapOf("red" to 0xe62020,"green" to 0x20e620,
            "blue" to 0x2020e6,"yellow" to 0xe6e620,"gray" to 0x808080,"white" to 0xffffff,
            "teal" to 0x205342)
        Filament.init()
        Gltfio.init()
        val modes=linkedMapOf<String,ToneMapper?>("default" to ToneMapper.ACESLegacy(),
            "agx" to ToneMapper.Agx(),"linear" to null,
            "pbr_neutral" to ToneMapper.PBRNeutral())
        val device=StudioDevice.PHONE
        val model=context.assets.open(device.assetName).use { it.readBytes() }
        val probe=context.assets.open("studio-reflections.amibl").use { it.readBytes() }
        val session=RenderSession.open(ByteBuffer.wrap(model),probe)
        val size=StillSize(480,480)
        val rig=device.bound(device.homeRig().dolly(.72))
        var unsafe=false
        try {
            session.studioDevice=device
            session.background(StudioBackground.CHARCOAL)
            session.lighting(StudioLighting.NEUTRAL)
            session.contactShadows(false)
            session.focus(StudioFocus.OFF)
            session.finish(StudioFinish.TITANIUM)
            session.glare(StudioGlare.OFF)
            session.resize(size.width,size.height)
            val rows=mutableListOf("mapper,patch,source_r,source_g,source_b,render_r,render_g,render_b,max_channel_error")
            for((label,rgb) in colors) {
                val input=Bitmap.createBitmap(320,640,Bitmap.Config.ARGB_8888)
                try {
                    input.eraseColor(rgb or (255 shl 24))
                    File(dir,"source-$label.png").outputStream().use {
                        assertTrue(input.compress(Bitmap.CompressFormat.PNG,100,it))
                    }
                    session.setScreen(screenPixels(input,device,ScreenFit.COVER))
                } finally { input.recycle() }
                for((mode,mapper) in modes) {
                    val done=CountDownLatch(1)
                    var pixels:ByteBuffer?=null
                    session.captureStill(rig,size.width,size.height,size,false,rig,mapper) {
                        pixels=it
                        done.countDown()
                    }
                    assertTrue("Readback $mode/$label",done.await(15,TimeUnit.SECONDS))
                    val png=StillPng.encode(size,requireNotNull(pixels))
                    File(dir,"$mode-$label.png").writeBytes(png)
                    val bitmap=requireNotNull(BitmapFactory.decodeByteArray(png,0,png.size))
                    try {
                        val sums=IntArray(3)
                        for(y in 224 until 256) for(x in 224 until 256) {
                            val p=bitmap.getPixel(x,y)
                            assertEquals(255,Color.alpha(p))
                            sums[0]+=Color.red(p); sums[1]+=Color.green(p); sums[2]+=Color.blue(p)
                        }
                        val measured=sums.map { (it+512)/1024 }
                        val source=listOf(rgb shr 16 and 255,rgb shr 8 and 255,rgb and 255)
                        val error=source.zip(measured).maxOf { (a,b)->abs(a-b) }
                        if(mode=="linear") assertTrue("Production screen color $label: $measured",error<=12)
                        rows.add("$mode,$label,${source.joinToString(",")},${measured.joinToString(",")},$error")
                    } finally { bitmap.recycle() }
                }
            }
            assertEquals(29,rows.size)
            File(dir,"patches.csv").writeText(rows.joinToString("\n",postfix="\n"))
            File(dir,"device.txt").writeText("sdk=${Build.VERSION.SDK_INT}\nfingerprint=${Build.FINGERPRINT}\n")
        } catch(failure: Throwable) {
            unsafe=failure is NativeCleanupFailure || (failure is Error && failure !is AssertionError)
            throw failure
        } finally {
            if(!unsafe) session.close()
        }
    }
}
