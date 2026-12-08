package com.androidmocks.app

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.google.android.filament.Filament
import com.google.android.filament.gltfio.Gltfio
import kotlin.math.abs

/** Separate visual benchmark; not a replacement for the failed API26 gate.
 * Original neutral screenshot content, real decode/fit/freeze/encode path.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion=29)
class MockupHeroVideoTest {
    private fun source(file:File,tablet:Boolean=false) {
        val image=FieldNotesDemo.create(if(tablet) StudioDevice.TABLET else StudioDevice.PHONE)
        try { file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it)) } }
        finally { image.recycle() }
    }

    /** Matched native stills for the actual generated assets; no fabricated image
     * or screenshot texture substitution. Fixed source, grading, lighting and aspect.
     */
    @Test fun flagshipMatchedStillTurntable() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val evidence=File(context.cacheDir,"hero-video-evidence").apply { mkdirs() }
        val input=File(evidence,"shared-screen.png")
        source(input)
        val tabletInput=File(evidence,"tablet-screen.png")
        source(tabletInput,tablet=true)
        Filament.init()
        Gltfio.init()
        val probe=context.assets.open("studio-reflections.amibl").use { it.readBytes() }
        val size=StillSize(720,1280)
        for(device in StudioDevice.entries) {
            val model=context.assets.open(device.assetName).use { it.readBytes() }
            require(model.size in 1..200_000)
            val session=RenderSession.open(ByteBuffer.wrap(model),probe)
            var unsafe=false
            try {
                session.studioDevice=device
                session.background(StudioBackground.GRADIENT_SLATE)
                session.lighting(StudioLighting.WARM)
                session.contactShadows(true)
                session.focus(StudioFocus.OFF)
                session.finish(StudioFinish.TITANIUM)
                session.glare(StudioGlare.OFF)
                session.resize(size.width,size.height)
                val bitmap=PhotoImport.decode(if(device==StudioDevice.TABLET) tabletInput else input)
                try { session.setScreen(screenPixels(bitmap,device,ScreenFit.CONTAIN)) }
                finally { bitmap.recycle() }
                val front=device.bound(device.homeRig().dolly(.72))
                val rear=front.orbit(160.0,-8.0)
                val poses=linkedMapOf("front" to front,
                    "middle" to front.orbit(12.0,-4.5).roll(-2.5),
                    "hero" to front.orbit(24.0,-9.0).roll(-5.0),
                    "rear" to rear,
                    "side" to front.orbit(90.0,0.0),
                    "rear-straight" to front.orbit(180.0,0.0),
                    "rear-edge" to rear,
                    "rear-silver" to rear)
                // Compare the same transparent export with/without the matte.
                // Require exact clear corners and actual extra translucent pixels.
                if(device==StudioDevice.PHONE) {
                    fun matte(enabled:Boolean,rig:CameraRig=front,suffix:String=""):Bitmap {
                        session.contactShadows(enabled)
                        val done=CountDownLatch(1)
                        var pixels:ByteBuffer?=null
                        session.captureStill(rig,size.width,size.height,size,true,rig) {
                            pixels=it
                            done.countDown()
                        }
                        assertTrue(done.await(20,TimeUnit.SECONDS))
                        val png=StillPng.encode(size,requireNotNull(pixels))
                        File(evidence,"shadow-${if(enabled) "on" else "off"}$suffix.png").writeBytes(png)
                        return requireNotNull(android.graphics.BitmapFactory.decodeByteArray(png,0,png.size))
                    }
                    val off=matte(false)
                    try {
                        val on=matte(true)
                        try {
                            for(x in listOf(2,on.width-3)) for(y in listOf(2,on.height-3))
                                assertEquals(0,Color.alpha(on.getPixel(x,y)))
                            var extra=0
                            for(y in on.height/2 until on.height) for(x in 0 until on.width) {
                                val a=Color.alpha(on.getPixel(x,y))
                                if(Color.alpha(off.getPixel(x,y))==0 && a in 2..70) extra++
                            }
                            assertTrue("Visible translucent grounding: $extra",extra>100)
                        } finally { on.recycle() }
                    } finally { off.recycle() }
                    val low=front.orbit(0.0,45.0)
                    val lowOff=matte(false,low,"-low")
                    try {
                        val lowOn=matte(true,low,"-low")
                        try {
                            val a=IntArray(size.width*size.height)
                            val b=IntArray(a.size)
                            lowOff.getPixels(a,0,size.width,0,0,size.width,size.height)
                            lowOn.getPixels(b,0,size.width,0,0,size.width,size.height)
                            assertEquals("Floor matte must disappear below floor",0,a.indices.count {
                                Color.alpha(a[it])==0 && Color.alpha(b[it])>1
                            })
                        } finally { lowOn.recycle() }
                    } finally { lowOff.recycle() }
                }
                val hashes=mutableSetOf<String>()
                for((label,rig) in poses) {
                    // Same rear pose/background/exposure/source. Change one
                    // variable per alternative; reset baseline on every shot.
                    session.lighting(if(label=="rear-edge") StudioLighting.EDGE else StudioLighting.WARM)
                    session.finish(if(label=="rear-silver") StudioFinish.SILVER else StudioFinish.TITANIUM)
                    val done=CountDownLatch(1)
                    var pixels:ByteBuffer?=null
                    session.captureStill(rig,size.width,size.height,size,false,rig) {
                        pixels=it
                        done.countDown()
                    }
                    assertTrue("Readback $device/$label",done.await(20,TimeUnit.SECONDS))
                    val png=StillPng.encode(size,requireNotNull(pixels))
                    val file=File(evidence,"${device.assetName.substringBefore('-')}-$label-still.png")
                    file.writeBytes(png)
                    assertTrue("Duplicate pose image $device/$label",hashes.add(VerifiedVideoBytes.identify(file).sha256))
                    val image=requireNotNull(android.graphics.BitmapFactory.decodeByteArray(png,0,png.size))
                    try {
                        assertEquals(size.width,image.width)
                        assertEquals(size.height,image.height)
                        for(x in listOf(2,image.width-3)) for(y in listOf(2,image.height-3))
                            assertEquals(255,Color.alpha(image.getPixel(x,y)))
                        val sample=Bitmap.createScaledBitmap(image,64,64,true)
                        try {
                            val rgb=IntArray(4096)
                            sample.getPixels(rgb,0,64,0,0,64,64)
                            val luma=rgb.map { (Color.red(it)*3+Color.green(it)*6+Color.blue(it))/10 }
                            assertTrue("Visible scene $device/$label",luma.max()-luma.min()>16)
                            if(label in setOf("front","middle","hero")) assertTrue("Visible imported screen $device/$label",
                                rgb.count { Color.green(it)>Color.red(it)+12 && Color.green(it)>Color.blue(it)+8 }>12)
                        } finally { if(sample!==image) sample.recycle() }
                    } finally { image.recycle() }
                    if(device==StudioDevice.PHONE && label=="hero") {
                        val glareHashes=mutableSetOf(VerifiedVideoBytes.identify(file).sha256)
                        for(glare in listOf(StudioGlare.SUBTLE,StudioGlare.CRISP)) {
                            session.glare(glare)
                            val doneGlare=CountDownLatch(1)
                            var glarePixels:ByteBuffer?=null
                            session.captureStill(rig,size.width,size.height,size,false,rig) {
                                glarePixels=it
                                doneGlare.countDown()
                            }
                            assertTrue(doneGlare.await(20,TimeUnit.SECONDS))
                            val glareFile=File(evidence,"phone-hero-glare-${glare.name.lowercase(java.util.Locale.ROOT)}.png")
                            glareFile.writeBytes(StillPng.encode(size,requireNotNull(glarePixels)))
                            assertTrue("Distinct glass reflection $glare",glareHashes.add(VerifiedVideoBytes.identify(glareFile).sha256))
                        }
                        session.glare(StudioGlare.OFF)
                    }
                }
            } catch(failure:Throwable) {
                unsafe=failure is NativeCleanupFailure || (failure is Error && failure !is AssertionError)
                throw failure
            } finally {
                if(!unsafe) session.close()
            }
        }
    }

    @Test fun importedScreenThreeSecondHeroVideo() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val evidence=File(context.cacheDir,"hero-video-evidence").apply { mkdirs() }
        val input=File(evidence,"shared-screen.png")
        source(input)
        val device=StudioDevice.PHONE
        val decoded=PhotoImport.decode(input)
        val frozen=try {
            val pixels=screenPixels(decoded,device,ScreenFit.CONTAIN)
            FrozenVideoScreen.freeze(pixels.width,pixels.height,pixels.rgba)
        } finally { decoded.recycle() }
        val output=VideoOutput(VideoQuality.FULL_HD,VideoFraming.PORTRAIT)
        // This is a test of the exact requested profile, not permission to silently
        // downgrade. The established nine-frame gates remain unchanged.
        val front=device.bound(device.homeRig().dolly(.72))
        val hero=device.bound(front.orbit(24.0,-9.0).roll(-5.0))
        val motion=MotionTimeline(listOf(
            MotionKeyframe(front,holdUs=500_000,transitionUs=2_000_000,ease=MotionEase.SMOOTH),
            MotionKeyframe(hero,holdUs=500_000)
        ))
        val scene=Scene(device=device,motion=motion,background=StudioBackground.GRADIENT_SLATE,
            lighting=StudioLighting.WARM,finish=StudioFinish.TITANIUM,contactShadows=true,
            focus=StudioFocus.OFF)
        val plan=VideoExportPlan(scene,output,frozen.sha256)
        assertEquals(90L,plan.frameCount)
        val video=File(evidence,"hero-fhd-portrait.mp4")
        RouteAVideoEncoder.encode(context,plan,frozen).use { staged ->
            assertEquals(90L,staged.report.frameCount)
            staged.file.copyTo(video,overwrite=true)
            assertEquals(staged.report.identity,VerifiedVideoBytes.identify(video))
        }
        // Android frame extraction gives visual checkpoints, not a frame identity
        // oracle. Host ffprobe/FFmpeg must independently verify exact PTS/count.
        val retriever=MediaMetadataRetriever()
        try {
            retriever.setDataSource(video.absolutePath)
            for ((label,pts) in listOf("front" to 0L,"middle" to 1_500_000L,"hero" to 2_900_000L)) {
                val bitmap=requireNotNull(retriever.getFrameAtTime(pts,MediaMetadataRetriever.OPTION_CLOSEST))
                try {
                    assertEquals(output.size.width,bitmap.width)
                    assertEquals(output.size.height,bitmap.height)
                    val sample=Bitmap.createScaledBitmap(bitmap,64,64,true)
                    try {
                        val colors=IntArray(64*64)
                        sample.getPixels(colors,0,64,0,0,64,64)
                        val values=colors.map { (Color.red(it)*3+Color.green(it)*6+Color.blue(it))/10 }
                        assertTrue("Visible scene at $label",requireNotNull(values.maxOrNull())-
                            requireNotNull(values.minOrNull())>16)
                        assertTrue("Green screen content at $label",colors.count {
                            Color.green(it)>Color.red(it)+12 && Color.green(it)>Color.blue(it)+8
                        }>12)
                    } finally { if(sample!==bitmap) sample.recycle() }
                    File(evidence,"$label.png").outputStream().use {
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
                    }
                } finally { bitmap.recycle() }
            }
        } finally { retriever.release() }
        File(evidence,"capture.txt").writeText(
            "screen_sha256=${VerifiedVideoBytes.identify(input).sha256}\n"+
            "fitted_sha256=${frozen.sha256}\n"+
            "video_sha256=${VerifiedVideoBytes.identify(video).sha256}\n"+
            "dimensions=${output.size.width}x${output.size.height}\n"+
            "frames=${plan.frameCount}\nduration_us=${plan.durationUs}\n"+
            "front_distance=${front.distanceMeters}\nhero_distance=${hero.distanceMeters}\n"+
            "hero_yaw=24\nhero_pitch=-9\nhero_roll=-5\nbackground=GRADIENT_SLATE\nlighting=WARM\n")
    }
}
