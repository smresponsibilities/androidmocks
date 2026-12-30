package com.androidmocks.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.PixelCopy
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.StillSize
import com.androidmocks.model.StudioDevice
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class FixedStageNativeTest {
    @Test fun v8ReloadRendersIndependentScreensAndReplacingSlotTwoPreservesSlotOne() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val root=File(context.cacheDir,"fixed-stage-"+UUID.randomUUID()).also { assertTrue(it.mkdir()) }
        val io=ScheduledThreadPoolExecutor(1)
        val storage=ProjectStorage(root,ProjectJson)
        val store=ProjectStore({ ProjectStorage(root,ProjectJson) },{ null },io,root)
        fun import(color:Int,owner:ProjectStore=store):ProjectStore.ImportedPhoto {
            val image=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888)
            val packed=try {
                image.eraseColor(color)
                ByteArrayOutputStream().also { assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it)) }.toByteArray()
            } finally { image.recycle() }
            return owner.importPhotoStream { ByteArrayInputStream(packed) }.get(15,TimeUnit.SECONDS)
        }
        val frame=StillSize(640,400)
        fun render(snapshot:FixedStageSnapshot):ByteBuffer {
            val out=AtomicReference<ByteBuffer>()
            val done=CountDownLatch(1)
            instrumentation.runOnMainSync {
                FixedStagePreview.render(context,snapshot,frame) { out.set(it); done.countDown() }
            }
            assertTrue("read back the real Filament frame",done.await(15,TimeUnit.SECONDS))
            return checkNotNull(out.get())
        }
        fun markers(pixels:ByteBuffer):IntArray {
            val counts=IntArray(6)
            for(x in 0 until frame.width) for(y in 0 until frame.height) {
                val p=(y*frame.width+x)*4
                val r=pixels.get(p).toInt() and 255
                val g=pixels.get(p+1).toInt() and 255
                val b=pixels.get(p+2).toInt() and 255
                val side=if(x<frame.width/2) 0 else 3
                if(r>=105 && b>=105 && g+30<minOf(r,b)) counts[side]++
                if(g>=105 && b>=105 && r+30<minOf(g,b)) counts[side+1]++
                if(g>=105 && maxOf(r,b)+30<g) counts[side+2]++
            }
            return counts
        }
        try {
            val original=ProjectDocument.empty("primary-only")
            storage.createNew(original)
            val single=File(root,"projects/primary-only/project.json")
            val v7=single.readBytes()
            assertTrue(runCatching { store.loadFixedStageSnapshot(original.projectId).get(5,TimeUnit.SECONDS) }.isFailure)
            assertTrue(runCatching { store.createFixedStage(original.projectId).get(5,TimeUnit.SECONDS) }.isFailure)
            assertArrayEquals(v7,single.readBytes())
            val blank=store.createFixedStage("paired").get(5,TimeUnit.SECONDS)
            assertEquals(listOf("paired"),store.listFixedStageIds().get(5,TimeUnit.SECONDS))
            assertEquals(listOf("primary-only"),store.listSingleDeviceIds().get(5,TimeUnit.SECONDS))
            val left=import(Color.MAGENTA)
            val leftMedia=left.media
            val first=store.attachFixedStagePhoto(FixedStageRevision.of(blank),FixedStageSlot.PRIMARY,left)
                .get(5,TimeUnit.SECONDS)
            assertEquals(leftMedia,first.screenMedia)
            assertNull(first.stageCompanion?.screenMedia)
            val right=import(Color.CYAN)
            val rightMedia=right.media
            assertNotEquals(leftMedia.sha256,rightMedia.sha256)
            val pair=store.attachFixedStagePhoto(FixedStageRevision.of(first),FixedStageSlot.COMPANION,right)
                .get(5,TimeUnit.SECONDS)
            val model=store.editFixedStage(FixedStageRevision.of(pair),FixedStageEdit.CompanionDevice(StudioDevice.SLAB))
                .get(5,TimeUnit.SECONDS)
            assertEquals(StudioDevice.SLAB,model.stageCompanion?.device)
            val staged=store.editFixedStage(FixedStageRevision.of(model),FixedStageEdit.Fit(FixedStageSlot.COMPANION,ScreenFit.COVER))
                .get(5,TimeUnit.SECONDS)
            assertEquals(first.screenMedia,staged.screenMedia)
            assertEquals(first.scene,staged.scene)
            assertEquals(rightMedia,staged.stageCompanion?.screenMedia)
            assertEquals(ScreenFit.COVER,staged.stageCompanion?.screenFit)
            val document=File(root,"projects/paired/project.json")
            val v8=document.readBytes()
            assertEquals(8,JSONObject(v8.decodeToString()).getInt("schemaVersion"))
            // Use Android's real JSON codec, not the JVM android.jar stubs.
            val encoded=FixedStageRevision.of(staged)
            assertEquals(encoded,FixedStageRevision.of(ProjectJson.decode(v8)))
            val rival=staged.copy(stageCompanion=staged.stageCompanion?.copy(device=StudioDevice.TABLET))
            assertEquals(staged.revision,rival.revision)
            assertNotEquals(encoded,FixedStageRevision.of(rival))
            val stale=import(Color.RED)
            assertTrue(runCatching { store.attachFixedStagePhoto(FixedStageRevision.of(pair),FixedStageSlot.PRIMARY,stale)
                .get(5,TimeUnit.SECONDS) }.isFailure)
            assertArrayEquals(v8,document.readBytes())
            val loaded=store.loadFixedStageSnapshot("paired").get(5,TimeUnit.SECONDS)
            assertEquals(staged,loaded.document)
            val probe=markers(render(loaded))
            assertTrue("offscreen magenta left and cyan right: ${probe.toList()}",
                probe[0]>200 && probe[4]>200 && probe[1]<20 && probe[3]<20)
            val before=previewMarkers(loaded)
            assertTrue("PixelCopy magenta left and cyan right: ${before.toList()}",
                before[0]>200 && before[4]>200 && before[1]<20 && before[3]<20)
            assertArrayEquals(v8,document.readBytes())

            val reopened=ProjectStorage(root,ProjectJson)
            val again=ProjectStore({ reopened },{ null },io,root)
            val green=import(Color.GREEN,again)
            val greenMedia=green.media
            val next=again.attachFixedStagePhoto(FixedStageRevision.of(staged),FixedStageSlot.COMPANION,green)
                .get(5,TimeUnit.SECONDS)
            val changed=again.loadFixedStageSnapshot("paired").get(5,TimeUnit.SECONDS)
            assertEquals(next,changed.document)
            val after=previewMarkers(changed)
            assertTrue("PixelCopy magenta left and green right: ${after.toList()}",
                after[0]>200 && after[5]>200 && after[2]<20 && after[3]<20 && after[4]<20)
            assertTrue("first slot marker count unchanged within antialiasing noise: ${before[0]} vs ${after[0]}",
                kotlin.math.abs(before[0]-after[0])<25)
            assertNotNull(reopened.resolve(leftMedia.sha256))
            assertArrayEquals(v7,single.readBytes())
            // The same bytes can be attached to both slots. Clearing the
            // companion and collecting a real orphan must not evict the
            // shared, still-visible primary media or edit the live manifest.
            val shared=import(Color.MAGENTA,again)
            assertEquals(leftMedia.sha256,shared.media.sha256)
            val doubled=again.attachFixedStagePhoto(FixedStageRevision.of(next),FixedStageSlot.COMPANION,shared)
                .get(5,TimeUnit.SECONDS)
            assertEquals(doubled.screenMedia,doubled.stageCompanion?.screenMedia)
            val cleared=again.editFixedStage(FixedStageRevision.of(doubled),FixedStageEdit.Screen(FixedStageSlot.COMPANION,null))
                .get(5,TimeUnit.SECONDS)
            assertNull(cleared.stageCompanion?.screenMedia)
            val orphan=import(Color.YELLOW,again)
            val orphanHash=orphan.media.sha256
            again.release(orphan)
            io.submit {}.get(5,TimeUnit.SECONDS)
            val sharedBytes=checkNotNull(reopened.resolve(leftMedia.sha256)).readBytes()
            val protectedV8=document.readBytes()
            val plan=reopened.previewCleanup(now=System.currentTimeMillis()+60_000L,graceMs=0)
            assertFalse(plan.blocked)
            assertTrue(plan.count>=1)
            assertTrue(reopened.applyCleanup(plan,now=System.currentTimeMillis()+60_000L,graceMs=0).removed>=1)
            assertNull(reopened.resolve(orphanHash))
            assertArrayEquals(sharedBytes,checkNotNull(reopened.resolve(leftMedia.sha256)).readBytes())
            assertArrayEquals(protectedV8,document.readBytes())
            val surviving=again.loadFixedStageSnapshot("paired").get(5,TimeUnit.SECONDS)
            val survivingPixels=previewMarkers(surviving)
            assertTrue("The retained shared blob still renders in its original slot",survivingPixels[0]>200)
            // Check an unavailable companion independently of the valid shared primary.
            val hydrated=import(Color.GREEN,again)
            again.attachFixedStagePhoto(FixedStageRevision.of(cleared),FixedStageSlot.COMPANION,hydrated)
                .get(5,TimeUnit.SECONDS)
            val good=document.readBytes()
            val blob=checkNotNull(reopened.resolve(greenMedia.sha256))
            assertTrue(blob.delete())
            assertTrue(runCatching { again.loadFixedStageSnapshot("paired").get(5,TimeUnit.SECONDS) }.isFailure)
            assertArrayEquals(good,document.readBytes())
            assertNotNull(reopened.resolve(leftMedia.sha256))
            assertArrayEquals(v7,single.readBytes())
        } finally {
            io.shutdownNow()
            root.deleteRecursively()
        }
    }

    @Test fun v9ThreeDeviceCopyRendersAndRetainsEveryIndependentScreen() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(context.cacheDir,"trio-stage-"+UUID.randomUUID()).also { assertTrue(it.mkdir()) }
        val io=ScheduledThreadPoolExecutor(1)
        val storage=ProjectStorage(root,ProjectJson)
        val store=ProjectStore({storage},{null},io,root)
        fun manifest(id:String)=File(root,"projects/$id/project.json")
        fun photo(color:Int):ProjectStore.ImportedPhoto {
            val image=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888)
            val bytes=try {
                image.eraseColor(color)
                ByteArrayOutputStream().use { out ->
                    assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,out))
                    out.toByteArray()
                }
            } finally { image.recycle() }
            return store.importPhotoStream { ByteArrayInputStream(bytes) }.get(15,TimeUnit.SECONDS)
        }
        fun attach(prior:ProjectDocument,slot:FixedStageSlot,color:Int):ProjectDocument =
            store.attachFixedStagePhoto(FixedStageRevision.of(prior),slot,photo(color)).get(15,TimeUnit.SECONDS)
        fun assertPixels(snapshot:FixedStageSnapshot,thirdColor:Int) {
            val count=previewMarkers(snapshot)
            assertTrue("Three real Window pixels and stable slot ownership: ${count.toList()}",
                count[0]>110 && count[5]>110 && count[8+thirdColor]>110)
            for(region in 0..2) {
                val expected=if(region<2) region else thirdColor
                for(color in 0..3) if(color!=expected)
                    assertTrue("Wrong slot color at region $region: ${count.toList()}",count[region*4+color]<28)
            }
        }
        try {
            val blank=store.createFixedStage("pair").get(10,TimeUnit.SECONDS)
            val left=attach(blank,FixedStageSlot.PRIMARY,Color.MAGENTA)
            val pair=attach(left,FixedStageSlot.COMPANION,Color.CYAN)
            val v8=manifest("pair").readBytes()
            val pairBackup=File(manifest("pair").parentFile,"project.json.bak").readBytes()
            assertEquals(8,JSONObject(v8.decodeToString()).getInt("schemaVersion"))
            assertTrue(runCatching { store.createThreeDeviceCopy(FixedStageRevision.of(left),"stale")
                .get(8,TimeUnit.SECONDS) }.isFailure)
            assertFalse(manifest("stale").parentFile?.exists()==true)
            assertTrue(runCatching { store.createThreeDeviceCopy(FixedStageRevision.of(pair),"pair")
                .get(8,TimeUnit.SECONDS) }.isFailure)

            val trio=store.createThreeDeviceCopy(FixedStageRevision.of(pair),"trio").get(10,TimeUnit.SECONDS)
            assertEquals(pair.screenMedia,trio.screenMedia)
            assertEquals(pair.stageCompanion,trio.stageCompanion)
            assertNull(trio.stageThird?.screenMedia)
            val full=attach(trio,FixedStageSlot.THIRD,Color.GREEN)
            val raw=manifest("trio").readBytes()
            assertEquals(9,JSONObject(raw.decodeToString()).getInt("schemaVersion"))
            assertEquals(full,ProjectJson.decode(raw))
            assertArrayEquals(raw,ProjectJson.encode(full))
            assertArrayEquals(v8,manifest("pair").readBytes())
            assertArrayEquals(pairBackup,File(manifest("pair").parentFile,"project.json.bak").readBytes())
            assertThrows(ProjectStorage.FutureSchema::class.java) {
                ProjectJson.decode(JSONObject(raw.decodeToString()).put("schemaVersion",ProjectJson.VERSION+1).toString().encodeToByteArray())
            }
            assertThrows(IllegalArgumentException::class.java) {
                val corrupted=JSONObject(raw.decodeToString()).apply { remove("stageThird") }.toString()
                ProjectJson.decode(corrupted.encodeToByteArray())
            }
            assertTrue(runCatching { storage.save(full.copy(revision=full.revision+1,stageThird=null),existingOnly=true) }.isFailure)
            assertArrayEquals(raw,manifest("trio").readBytes())
            val reopened=ProjectStore({ProjectStorage(root,ProjectJson)},{null},io,root)
            assertPixels(reopened.loadFixedStageSnapshot("trio").get(10,TimeUnit.SECONDS),2)
            val swapped=attach(full,FixedStageSlot.THIRD,Color.YELLOW)
            assertEquals(full.screenMedia,swapped.screenMedia)
            assertEquals(full.stageCompanion,swapped.stageCompanion)
            assertNotEquals(full.stageThird?.screenMedia,swapped.stageThird?.screenMedia)
            assertPixels(reopened.loadFixedStageSnapshot("trio").get(10,TimeUnit.SECONDS),3)
            val orphan=photo(Color.BLUE)
            val orphanId=orphan.media.sha256
            store.release(orphan)
            io.submit {}.get(10,TimeUnit.SECONDS)
            val stamps=(swapped.mediaHashes+full.mediaHashes).associateWith { checkNotNull(storage.resolve(it)).readBytes() }
            val cleanup=storage.previewCleanup(now=System.currentTimeMillis()+60_000L,graceMs=0)
            assertFalse(cleanup.blocked)
            assertTrue(storage.applyCleanup(cleanup,now=System.currentTimeMillis()+60_000L,graceMs=0).removed>=1)
            assertNull(storage.resolve(orphanId))
            for((key,bytes) in stamps) assertArrayEquals(bytes,checkNotNull(storage.resolve(key)).readBytes())
            assertArrayEquals(v8,manifest("pair").readBytes())

            // Direct creation is independently possible and cannot claim the already-used destination.
            val fresh=store.createFixedStage("fresh",threeDevices=true).get(10,TimeUnit.SECONDS)
            assertNotNull(fresh.stageThird)
            assertTrue(fresh.mediaHashes.isEmpty())
            assertTrue(runCatching { store.createThreeDeviceCopy(FixedStageRevision.of(pair),"fresh")
                .get(8,TimeUnit.SECONDS) }.isFailure)
            assertEquals(fresh,ProjectJson.decode(manifest("fresh").readBytes()))
        } finally {
            io.shutdownNow()
            root.deleteRecursively()
        }
    }

    /** No Canvas producer or fallback bitmap. The same immutable storage
     * snapshot is rendered onto a real SurfaceView and sampled by PixelCopy. */
    private fun previewMarkers(snapshot:FixedStageSnapshot):IntArray {
        val instrument=InstrumentationRegistry.getInstrumentation()
        val context=instrument.targetContext
        val intent=Intent(context,DiagnosticSurfaceActivity::class.java)
            .putExtra("native-stage-no-canvas",true)
        val done=CountDownLatch(1)
        val result=AtomicReference<IntArray>()
        val failure=AtomicReference<Throwable>()
        val handler=Handler(Looper.getMainLooper())
        var current:RenderSession?=null
        var callback:Choreographer.FrameCallback?=null
        var fatal=false
        ActivityScenario.launch<DiagnosticSurfaceActivity>(intent).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    val view=activity.diagnosticSurface
                    val decor=activity.window.decorView
                    val clock=Choreographer.getInstance()
                    val deadline=SystemClock.elapsedRealtime()+15_000L
                    var last="no surface callback"
                    var submissions=0
                    fun finishError(cause:Throwable) {
                        fatal=cause is NativeCleanupFailure
                        failure.set(cause)
                        done.countDown()
                    }
                    fun next() { callback?.let(clock::postFrameCallback) }
                    fun copy() {
                        val bitmap=Bitmap.createBitmap(320,256,Bitmap.Config.ARGB_8888)
                        try {
                            PixelCopy.request(view,bitmap,{ status ->
                                try {
                                    last="PixelCopy=$status frames=$submissions"
                                    if(status==PixelCopy.ERROR_SOURCE_NO_DATA &&
                                        SystemClock.elapsedRealtime()<deadline) {
                                        next() // Source has not published a buffer, not a pixel mismatch.
                                    } else if(status==PixelCopy.SUCCESS) {
                                        result.set(if(snapshot.thirdModel==null) markerCounts(bitmap) else trioCounts(bitmap))
                                        done.countDown()
                                    } else finishError(AssertionError("Stage PixelCopy=$status"))
                                } finally { bitmap.recycle() }
                            },handler)
                        } catch(cause:RuntimeException) {
                            bitmap.recycle()
                            finishError(cause)
                        }
                    }
                    callback=Choreographer.FrameCallback { frameTime ->
                        if(SystemClock.elapsedRealtime()>=deadline) {
                            finishError(AssertionError("No published stage preview frame within 15s: $last"))
                            return@FrameCallback
                        }
                        val width=view.width
                        val height=view.height
                        val surface=view.holder.surface
                        val owned=view.isAttachedToWindow && view.rootView===decor &&
                            view.windowToken!=null && view.windowToken==decor.windowToken
                        val shown=view.isShown && view.windowVisibility==android.view.View.VISIBLE
                        // A buffer readback is not an input-focus proof. Require
                        // this Activity's visible, live SurfaceView, never a
                        // foreground-root guess or a cached bitmap.
                        last="owned=$owned shown=$shown surface=${surface.isValid} size=${width}x$height frames=$submissions"
                        if(activity.isDestroyed || activity.isFinishing || !owned || !shown ||
                            !surface.isValid || width<=0 || height<=0) {
                            next()
                            return@FrameCallback
                        }
                        try {
                            val session=current ?: FixedStagePreview.open(context,snapshot).also {
                                current=it
                                it.attach(surface)
                            }
                            val rig=snapshot.placement.frontRig(width.toDouble()/height)
                            session.resize(width,height)
                            session.studioCamera(rig,width,height)
                            if(session.render(frameTime)) {
                                submissions++
                                copy()
                            } else {
                                last="Filament rejected this beginFrame; frames=$submissions"
                                next()
                            }
                        } catch(cause:RuntimeException) { finishError(cause) }
                    }
                    next()
                }
                assertTrue("published on-screen Filament stage",done.await(17,TimeUnit.SECONDS))
                failure.get()?.let { throw AssertionError("Native preview did not render",it) }
                return checkNotNull(result.get())
            } finally {
                scenario.onActivity {
                    callback?.let(Choreographer.getInstance()::removeFrameCallback)
                    callback=null
                    if(!fatal) current?.close()
                    current=null
                }
            }
        }
    }

    private fun markerCounts(bitmap:Bitmap):IntArray {
        val width=bitmap.width
        val height=bitmap.height
        val pixels=IntArray(width*height)
        bitmap.getPixels(pixels,0,width,0,0,width,height)
        val counts=IntArray(6)
        for(y in 0 until height) for(x in 0 until width) {
            val p=pixels[y*width+x]
            val r=Color.red(p)
            val g=Color.green(p)
            val b=Color.blue(p)
            val side=if(x<width/2) 0 else 3
            if(r>=105 && b>=105 && g+30<minOf(r,b)) counts[side]++
            if(g>=105 && b>=105 && r+30<minOf(g,b)) counts[side+1]++
            if(g>=105 && maxOf(r,b)+30<g) counts[side+2]++
        }
        return counts
    }
    private fun trioCounts(bitmap:Bitmap):IntArray {
        val width=bitmap.width
        val height=bitmap.height
        val columns=IntArray(12)
        for(y in 0 until height) for(x in 0 until width) {
            val px=bitmap.getPixel(x,y)
            val r=Color.red(px)
            val g=Color.green(px)
            val b=Color.blue(px)
            val region=if(y>=height/2) 2 else if(x<width/2) 0 else 1
            val k=when {
                r>=105 && b>=105 && g+30<minOf(r,b) -> 0
                g>=105 && b>=105 && r+30<minOf(g,b) -> 1
                g>=105 && maxOf(r,b)+30<g -> 2
                r>=105 && g>=105 && b+30<minOf(r,g) -> 3
                else -> continue
            }
            columns[region*4+k]++
        }
        return columns
    }
}
