package com.androidmocks.app

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.androidmocks.model.MotionEase
import com.androidmocks.model.MotionStoryboard
import com.androidmocks.model.StudioComposition
import com.androidmocks.model.StudioDevice
import com.androidmocks.model.TimelineLayout
import com.androidmocks.model.StudioLookPreset
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class StudioIntegrationTest {
    private fun launchProject(id:String="test-"+java.util.UUID.randomUUID()): ActivityScenario<MainActivity> {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val intent=android.content.Intent(context,MainActivity::class.java)
            .putExtra("studio_test_project",id)
        return ActivityScenario.launch(intent)
    }

    // Block the real serial project executor with a save callback from an isolated
    // throwaway fixture; no fixture delay, fake store or new app entry point is needed.
    private fun withProjectLoadBlocked(store: ProjectStore, action: () -> Unit) {
        val id="test-load-gate-"+java.util.UUID.randomUUID()
        val fixture=store.open(ProjectOpenRequest.DebugFixture(id)).get(10,TimeUnit.SECONDS)
        val entered=CountDownLatch(1)
        val release=CountDownLatch(1)
        val completed=AtomicBoolean(false)
        val held=AtomicBoolean(false)
        try {
            val edit=requireNotNull(fixture.editorSession.edit(fixture.document) {
                it.edit(screenFit=ScreenFit.COVER.name)
            })
            assertTrue(edit.revision>fixture.document.revision)
            store.enqueueSave(fixture.editorSession,edit) { result ->
                completed.set(result.isSuccess)
                entered.countDown()
                held.set(release.await(30,TimeUnit.SECONDS))
            }
            val flush=store.flush(id)
            try {
                assertTrue("Delayed project-open fixture did not enter the save lane",entered.await(10,TimeUnit.SECONDS))
                assertTrue("Delayed project-open fixture could not save",completed.get())
                action()
            } finally { release.countDown() }
            flush.get(15,TimeUnit.SECONDS).getOrThrow()
            assertTrue("Delayed project-open fixture timed out before testing the loading screen",held.get())
        } finally {
            release.countDown()
            store.delete(id).get(15,TimeUnit.SECONDS)
        }
    }

    private fun frame(scenario: ActivityScenario<MainActivity>, after: Long, expected:ProjectDocument?=null): Long {
        val end = SystemClock.elapsedRealtime() + 15000
        val observations=linkedMapOf<String,Int>()
        var last="no observation"
        fun observe(kind:String,detail:String) {
            observations[kind]=(observations[kind] ?: 0) + 1
            last=detail
        }
        while (SystemClock.elapsedRealtime() < end) {
            val latch = CountDownLatch(1)
            val valid = AtomicBoolean(false)
            var count = 0L
            scenario.onActivity { activity ->
                val view = activity.studioViewport
                val reason=when {
                    expected!=null && activity.activeDocument!=expected -> "different-document"
                    view==null -> "no-viewport"
                    view.screenPreparationPending -> "screen-preparing"
                    view.screenPreparationFailed -> "screen-failed"
                    !view.holder.surface.isValid -> "surface-invalid"
                    view.submittedFrameCount<=after -> "no-new-submission"
                    else -> null
                }
                if (reason!=null) {
                    observe(reason,"reason=$reason after=$after document=${activity.activeDocument?.projectId} state=${view?.presentationState()}")
                    latch.countDown()
                } else if (view!=null) {
                    count = view.submittedFrameCount
                    val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
                    PixelCopy.request(view, bitmap, { code ->
                        try {
                            if (code == PixelCopy.SUCCESS) {
                                val groups = IntArray(4)
                                val pixels = IntArray(256*256)
                                bitmap.getPixels(pixels,0,256,0,0,256,256)
                                for (p in pixels) {
                                    val r=Color.red(p); val g=Color.green(p); val b=Color.blue(p)
                                    when {
                                        r>60 && 100*r>135*g && 100*r>135*b -> groups[0]++
                                        g>60 && 100*g>135*r && 100*g>135*b -> groups[1]++
                                        b>60 && 100*b>135*r && 100*b>135*g -> groups[2]++
                                        minOf(r,g)>80 && 100*minOf(r,g)>145*b && 100*maxOf(r,g)<145*minOf(r,g) -> groups[3]++
                                    }
                                }
                                valid.set(groups.all { it > 30 })
                                if(!valid.get()) observe("marker-colors",
                                    "copy=$code groups=${groups.joinToString(",")} after=$after state=${view.presentationState()}")
                            } else observe("pixel-copy-$code","copy=$code after=$after state=${view.presentationState()}")
                        } finally { bitmap.recycle(); latch.countDown() }
                    }, Handler(Looper.getMainLooper()))
                }
            }
            assertTrue(latch.await(3, TimeUnit.SECONDS))
            if (valid.get()) return count
            SystemClock.sleep(100)
        }
        throw AssertionError("Studio frame was not accepted: $observations; last={$last}")
    }

    @Test fun stalledRendererRetryKeepsTheExactPausedProjectAndScreen() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store=ProjectStore.get(context)
        val photo=Bitmap.createBitmap(240,480,Bitmap.Config.ARGB_8888)
        val bytes=java.io.ByteArrayOutputStream().use { output ->
            try {
                val canvas=android.graphics.Canvas(photo)
                val paint=android.graphics.Paint()
                for((index,color) in listOf(Color.RED,Color.GREEN,Color.BLUE,Color.YELLOW).withIndex()) {
                    paint.color=color
                    val x=(index%2)*120f
                    val y=(index/2)*240f
                    canvas.drawRect(x,y,x+120f,y+240f,paint)
                }
                assertTrue(photo.compress(Bitmap.CompressFormat.PNG,100,output))
                output.toByteArray()
            } finally { photo.recycle() }
        }
        var id:String?=null
        try {
            launchProject().use { scenario ->
                val baselineFrame=frame(scenario,0)
                val imported=store.importPhotoStream { bytes.inputStream() }.get(10,TimeUnit.SECONDS)
                lateinit var expected:ProjectDocument
                lateinit var viewport:FixtureViewport
                lateinit var paused:com.androidmocks.model.CameraRig
                var at=0L
                scenario.onActivity { activity ->
                    id=checkNotNull(activity.activeDocument).projectId
                    activity.acceptImported(imported)
                    activity.appendMotionPreset(com.androidmocks.model.StudioMotionPreset.ORBIT_REVEAL)
                    expected=checkNotNull(activity.activeDocument)
                    val motion=checkNotNull(expected.scene.motion)
                    val first=motion.keyframes.first()
                    val last=motion.keyframes.last()
                    // A timestamp inside the opening hold is still the home
                    // view. Pause well inside the authored easing segment.
                    assertEquals(2,motion.keyframes.size)
                    assertTrue(first.transitionUs>3)
                    at=first.holdUs+first.transitionUs*2/3
                    assertTrue(at in (first.holdUs+1) until (first.holdUs+first.transitionUs))
                    paused=motion.evaluate(at)
                    assertNotEquals(expected.scene.studioRig,paused)
                    assertNotEquals(last.rig,paused)
                    viewport=checkNotNull(activity.studioViewport)
                }
                val authorFrame=frame(scenario,baselineFrame)
                val source=checkNotNull(id)
                store.flush(source).get(15,TimeUnit.SECONDS).getOrThrow()
                val manifest=java.io.File(context.filesDir,"studio/projects/$source/project.json")
                val saved=manifest.readBytes()

                fun stillMask(camera:com.androidmocks.model.CameraRig):BooleanArray {
                    val done=CountDownLatch(1)
                    val result=java.util.concurrent.atomic.AtomicReference<BooleanArray>()
                    scenario.onActivity {
                        assertSame(expected,it.activeDocument)
                        assertEquals(camera,viewport.displayedStudioRig)
                        assertTrue(viewport.captureStill(true,exact=com.androidmocks.model.StillSize(256,256),onFailure=done::countDown) { size,rgba ->
                            try { result.set(BooleanArray(size.width*size.height) { (rgba.get(it*4+3).toInt() and 255)>127 }) }
                            finally { done.countDown() }
                        })
                    }
                    assertTrue(done.await(15,TimeUnit.SECONDS))
                    return checkNotNull(result.get()).also { m ->
                        assertTrue(m.count { it }>100 && m.count { !it }>100)
                    }
                }

                val authorMask=stillMask(checkNotNull(expected.scene.studioRig))
                scenario.onActivity { it.scrubMotion(at) }
                frame(scenario,authorFrame)
                val realBefore=stillMask(paused)
                val separated=authorMask.indices.count { authorMask[it]!=realBefore[it] }
                assertTrue("The paused native still must be distinguishable from the authoring camera: $separated",
                    separated>80)

                var lastFrame=0L
                scenario.onActivity {
                    assertEquals(1,viewport.engineOpenCount)
                    lastFrame=viewport.submittedFrameCount
                    viewport.rejectNextRedrawUntilExhaustedForTest()
                }
                verifiedStudioAction(R.string.fixture_retry_renderer,StudioActionId.RETRY_RENDERER,tap=false)
                scenario.onActivity {
                    assertSame(expected,it.activeDocument)
                    assertEquals(lastFrame,viewport.submittedFrameCount)
                    assertEquals(1,viewport.engineOpenCount)
                    assertFalse("Failed surface must not capture even before the sheet checks its authority",
                        viewport.captureStill(true,256) { _,_-> error("A failed preview must not emit bytes") })
                }
                verifiedStudioAction(R.string.studio_export,StudioActionId.EXPORT)
                clickStudioText(R.string.fixture_error,performClick=false,visibleTextOnly=true,fresh=true)
                verifiedStudioWindow { it.assertDisabled(R.string.still_save_to_files,StudioActionId.SAVE_FILES) }
                dismissStudioExport(scenario,"failed native preview")
                scenario.onActivity {
                    assertEquals("Leaving Export must not restart the failed engine",1,viewport.engineOpenCount)
                    assertEquals(lastFrame,viewport.submittedFrameCount)
                }
                verifiedStudioAction(R.string.fixture_retry_renderer,StudioActionId.RETRY_RENDERER)
                frame(scenario,lastFrame)
                scenario.onActivity {
                    assertSame(viewport,it.studioViewport)
                    assertSame(expected,it.activeDocument)
                    assertEquals(paused,viewport.displayedStudioRig)
                    assertEquals("An explicit retry may open exactly one replacement engine",2,viewport.engineOpenCount)
                }
                val realAfter=stillMask(paused)
                assertTrue("The retried transparent still must keep the exact paused silhouette",
                    realBefore.indices.count { realBefore[it]!=realAfter[it] }<=8)
                assertArrayEquals(saved,manifest.readBytes())
                val owned=java.io.File(context.filesDir,"studio/media/${imported.media.sha256}.bin")
                assertArrayEquals(bytes,owned.readBytes())
                android.util.Log.i("AndroidMocksRendererRetry",
                    "enginesBefore=1 enginesAfter=2 exportBlocked=true exactPausedCamera=true exactScreenBytes=true separatedPixels=$separated")
            }
        } finally { id?.let { store.delete(it).get(15,TimeUnit.SECONDS) } }
    }

    @Test fun boundedPhotoDecodeFitAndLiveReplacement() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val jsonRoot=java.io.File(context.cacheDir,"project-json-"+java.util.UUID.randomUUID())
        try { checkProjectJson(jsonRoot) } finally { jsonRoot.deleteRecursively() }
        val file = java.io.File.createTempFile("synthetic-photo-", ".png", context.cacheDir)
        val original = Bitmap.createBitmap(240,480,Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(original)
        val paint = android.graphics.Paint()
        for ((index,color) in listOf(Color.RED,Color.GREEN,Color.BLUE,Color.YELLOW).withIndex()) {
            paint.color = color
            val x = (index%2)*120f
            val y = (index/2)*240f
            canvas.drawRect(x,y,x+120f,y+240f,paint)
        }
        try {
            file.outputStream().use { assertTrue(original.compress(Bitmap.CompressFormat.PNG,100,it)) }
            val decoded = PhotoImport.decode(file)
            try {
                assertEquals(240,decoded.width)
                assertEquals(480,decoded.height)
                val fitted = screenPixels(decoded,StudioDevice.PHONE,ScreenFit.COVER)
                assertEquals(1536,fitted.height)
                assertEquals(fitted.width*fitted.height*4,fitted.rgba.remaining())
                fun rgb(x:Int,y:Int):Int {
                    val offset=(y*fitted.width+x)*4
                    assertEquals(255,fitted.rgba.get(offset+3).toInt() and 255)
                    return Color.rgb(fitted.rgba.get(offset).toInt() and 255,
                        fitted.rgba.get(offset+1).toInt() and 255,fitted.rgba.get(offset+2).toInt() and 255)
                }
                assertEquals(Color.RED,rgb(fitted.width/4,fitted.height/4))
                assertEquals(Color.GREEN,rgb(fitted.width*3/4,fitted.height/4))
                assertEquals(Color.BLUE,rgb(fitted.width/4,fitted.height*3/4))
                assertEquals(Color.YELLOW,rgb(fitted.width*3/4,fitted.height*3/4))
                launchProject().use { scenario ->
                    var count = frame(scenario,0)
                    scenario.onActivity {
                        requireNotNull(it.studioViewport).showPhoto(requireNotNull(decoded.copy(Bitmap.Config.ARGB_8888,false)),ScreenFit.COVER)
                    }
                    count = frame(scenario,count)
                    // Import the actual synthetic PNG through the durable store, not a fake media reference.
                    val store=ProjectStore.get(context)
                    val imported=store.importPhotoStream { file.inputStream() }.get(15,TimeUnit.SECONDS)
                    lateinit var saved: ProjectDocument
                    scenario.onActivity { activity ->
                        activity.changeFit(ScreenFit.COVER)
                        activity.acceptImported(imported)
                        assertEquals(setOf(0xff0000,0x00ff00,0x0000ff,0xffff00),imported.palette.toSet())
                        activity.selectPaletteBackground(0xff0000)
                        assertEquals(0xff0000,activity.activeDocument?.scene?.customBackgroundRgb)
                        activity.undo()
                        assertNull(activity.activeDocument?.scene?.customBackgroundRgb)
                        activity.redo()
                        activity.saveNamedPose("Full phone")
                        assertNull(activity.activeDocument?.scene?.motion)
                        val bookmarked = requireNotNull(activity.activeDocument?.scene?.studioRig)
                        activity.selectComposition(com.androidmocks.model.StudioComposition.SIDE)
                        val side = activity.activeDocument?.scene?.studioRig
                        assertNotEquals(bookmarked,side)
                        activity.recallNamedPose("Full phone")
                        assertEquals(bookmarked,activity.activeDocument?.scene?.studioRig)
                        activity.undo()
                        assertEquals(side,activity.activeDocument?.scene?.studioRig)
                        activity.redo()
                        saved=requireNotNull(activity.activeDocument)
                        assertEquals(bookmarked,saved.scene.poses.entries.single().rig)
                        assertEquals(0xff0000,saved.scene.customBackgroundRgb)
                        assertEquals("COVER",saved.screenFit)
                    }
                    val beforeLook = saved
                    verifiedStudioAction(R.string.studio_lighting,studioInspectorTabTag(R.string.studio_lighting))
                    verifiedStudioAction(R.string.studio_look_paper,studioLookTag(StudioLookPreset.PAPER))
                    count = frame(scenario,count)
                    scenario.onActivity { activity ->
                        val paper = requireNotNull(activity.activeDocument)
                        assertEquals(StudioLookPreset.PAPER.applyTo(beforeLook.scene),paper.scene)
                        assertEquals(beforeLook.screenMedia,paper.screenMedia)
                        assertEquals(beforeLook.screenFit,paper.screenFit)
                        assertEquals(beforeLook.revision+1,paper.revision)
                        activity.selectLookPreset(StudioLookPreset.PAPER)
                        assertSame(paper,activity.activeDocument)
                        activity.undo()
                        assertEquals(beforeLook.scene,requireNotNull(activity.activeDocument).scene)
                        activity.redo()
                        val recipe=StillExportRecipe(com.androidmocks.model.StillAspect.STORY,2048,StillFormat.JPEG,false)
                        activity.changeStillExport(recipe)
                        val framed=requireNotNull(activity.activeDocument)
                        assertEquals(recipe,framed.stillExport)
                        // Output framing now belongs to the undoable Scene. Every
                        // other field and the original photo must still be identical.
                        assertEquals(paper.scene.copy(stillExport=recipe),framed.scene)
                        assertEquals(beforeLook.screenMedia,framed.screenMedia)
                        activity.undo()
                        assertEquals(paper.scene,activity.activeDocument?.scene)
                        assertEquals(beforeLook.screenMedia,activity.activeDocument?.screenMedia)
                        activity.redo()
                        saved=requireNotNull(activity.activeDocument)
                        assertEquals(framed.scene,saved.scene)
                        assertEquals(beforeLook.screenMedia,saved.screenMedia)
                        assertEquals(1,requireNotNull(activity.studioViewport).engineOpenCount)
                        assertEquals(0,requireNotNull(activity.studioViewport).modelReplacementCount)
                    }
                    store.flush(saved.projectId).get(15,TimeUnit.SECONDS).getOrThrow()
                    val activeBeforeCopies = store.selectedId().get(15,TimeUnit.SECONDS)
                    val layoutId = saved.projectId+"-layout"
                    val imageId = saved.projectId+"-image"
                    try {
                        val layoutCopy = store.fork(saved,layoutId,false).get(15,TimeUnit.SECONDS)
                        val imageCopy = store.fork(saved,imageId,true).get(15,TimeUnit.SECONDS)
                        assertEquals(saved.scene,layoutCopy.scene)
                        assertNull(layoutCopy.screenMedia)
                        assertEquals(saved.screenMedia,imageCopy.screenMedia)
                        assertEquals(0L,imageCopy.revision)
                        assertEquals(activeBeforeCopies,store.selectedId().get(15,TimeUnit.SECONDS))
                        assertEquals(saved,(store.load(saved.projectId).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                        scenario.onActivity { assertEquals(saved,it.activeDocument) }
                    } finally {
                        store.delete(layoutId).get(15,TimeUnit.SECONDS)
                        store.delete(imageId).get(15,TimeUnit.SECONDS)
                    }
                    // Force the loading branch to compose while the previous Activity is
                    // being recreated, then demand the real restored GLB, not just model state.
                    withProjectLoadBlocked(store) {
                        scenario.recreate()
                        clickStudioText(R.string.project_loading,performClick=false,visibleTextOnly=true)
                        scenario.onActivity {
                            assertNull(it.activeDocument)
                            assertNull(it.studioViewport)
                        }
                    }
                    count=frame(scenario,0)
                    scenario.onActivity {
                        assertEquals(saved,it.activeDocument)
                        it.changeStillExport(StillExportRecipe())
                    }
                    val restored=store.decodePhoto(requireNotNull(saved.screenMedia)).get(15,TimeUnit.SECONDS)
                    try {
                        assertEquals(decoded.width,restored.width)
                        assertEquals(decoded.height,restored.height)
                        assertEquals(Color.RED,restored.getPixel(60,120))
                        assertEquals(Color.GREEN,restored.getPixel(180,120))
                        assertEquals(Color.BLUE,restored.getPixel(60,360))
                        assertEquals(Color.YELLOW,restored.getPixel(180,360))
                    } finally { restored.recycle() }
                    scenario.onActivity { it.selectDevice(StudioDevice.TABLET) }
                    count = frame(scenario,count)
                    scenario.onActivity {
                        val viewport = requireNotNull(it.studioViewport)
                        assertEquals(1,viewport.modelReplacementCount)
                        viewport.changeScreenFit(ScreenFit.CONTAIN)
                        viewport.changeScreenFit(ScreenFit.COVER)
                        viewport.showPhoto(null,ScreenFit.CONTAIN)
                    }
                    frame(scenario,count)
                    scenario.onActivity {
                        val viewport = requireNotNull(it.studioViewport)
                        assertEquals(1,viewport.engineOpenCount)
                        assertEquals(1,viewport.modelReplacementCount)
                        assertFalse(viewport.screenPreparationPending)
                    }
                }
            } finally { decoded.recycle() }
            assertThrows(IllegalArgumentException::class.java) {
                PhotoImport.stage(java.io.ByteArrayInputStream(ByteArray(9)),file,8)
            }
            assertThrows(IllegalArgumentException::class.java) {
                PhotoImport.decode(file)
            }
        } finally { original.recycle(); file.delete() }
    }


    // Isolate the CPU conversion and Android PNG codec from GPU edge sampling.
    private fun verifyPngAlphaRamp() {
        val size = com.androidmocks.model.StillSize(256,2)
        val rgba = java.nio.ByteBuffer.allocate(size.byteCount)
        for (y in 0 until size.height) for (x in 0 until size.width) {
            val a = if (y == 0) x else 255-x
            rgba.put(a.toByte()); rgba.put((a/2).toByte()); rgba.put(0); rgba.put(a.toByte())
        }
        rgba.flip()
        val png = StillPng.encode(size,rgba)
        val decoded = requireNotNull(android.graphics.BitmapFactory.decodeByteArray(png,0,png.size))
        try {
            assertEquals(size.width,decoded.width)
            assertEquals(size.height,decoded.height)
            for (y in 0 until size.height) for (x in 0 until size.width) {
                val a = if (y == 0) x else 255-x
                val color = decoded.getPixel(x,y)
                assertEquals("PNG alpha ($x,$y)",a,Color.alpha(color))
                assertEquals("PNG premultiplied red ($x,$y)",a,(Color.red(color)*a+127)/255)
                assertTrue("PNG premultiplied green ($x,$y)",
                    kotlin.math.abs((Color.green(color)*a+127)/255-a/2)<=1)
                assertEquals("PNG blue ($x,$y)",0,Color.blue(color))
                if (a==0) assertEquals("PNG clear pixel",0,color)
            }
        } finally { decoded.recycle() }
    }


    private fun verifyOpaqueJpegCodec() {
        val size = com.androidmocks.model.StillSize(64,32)
        val rgba = java.nio.ByteBuffer.allocate(size.byteCount)
        for (y in 0 until size.height) for (x in 0 until size.width) {
            rgba.put(if (x < 32) 220.toByte() else 30.toByte())
            rgba.put(if (y < 16) 200.toByte() else 40.toByte())
            rgba.put(70.toByte()); rgba.put(255.toByte())
        }
        rgba.flip()
        val jpeg = StillPng.encode(size,rgba,StillFormat.JPEG)
        assertTrue(jpeg.size>4)
        assertEquals(255,jpeg[0].toInt() and 255)
        assertEquals(216,jpeg[1].toInt() and 255)
        assertEquals(255,jpeg[jpeg.lastIndex-1].toInt() and 255)
        assertEquals(217,jpeg.last().toInt() and 255)
        val image = requireNotNull(android.graphics.BitmapFactory.decodeByteArray(jpeg,0,jpeg.size))
        try {
            assertEquals(size.width,image.width); assertEquals(size.height,image.height)
            for (x in listOf(8,56)) for (y in listOf(4,28)) {
                val pixel = image.getPixel(x,y)
                assertEquals(255,Color.alpha(pixel))
                assertTrue(kotlin.math.abs(Color.red(pixel)-(if(x<32)220 else 30))<=12)
                assertTrue(kotlin.math.abs(Color.green(pixel)-(if(y<16)200 else 40))<=12)
                assertTrue(kotlin.math.abs(Color.blue(pixel)-70)<=12)
            }
        } finally { image.recycle() }
        // A single nonopaque pixel must fail rather than silently flatten.
        rgba.put(3,254.toByte())
        assertThrows(IllegalArgumentException::class.java) { StillPng.encode(size,rgba,StillFormat.JPEG) }
        assertEquals("image/jpeg",StillFormat.JPEG.mimeType)
        assertEquals("jpg",StillFormat.JPEG.extension)
    }

    @Test fun undoRemoveScreenRestoresExactImageWithoutRevertingTheSceneOrFollowingTheProjectSwitch() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store=ProjectStore.get(context)
        val otherId="screen-other-"+java.util.UUID.randomUUID()
        var originalId:String?=null
        val photo=Bitmap.createBitmap(120,240,Bitmap.Config.ARGB_8888)
        val bytes=java.io.ByteArrayOutputStream().use { stream ->
            try {
                val canvas=android.graphics.Canvas(photo)
                photo.eraseColor(Color.MAGENTA)
                canvas.drawRect(60f,0f,120f,240f,android.graphics.Paint().apply { color=Color.CYAN })
                assertTrue(photo.compress(Bitmap.CompressFormat.PNG,100,stream))
                stream.toByteArray()
            }
            finally { photo.recycle() }
        }
        try {
            launchProject().use { scenario ->
                frame(scenario,0)
                fun awaitDocument(match:(ProjectDocument)->Boolean):ProjectDocument {
                    val deadline=SystemClock.elapsedRealtime()+15_000L
                    do {
                        var matched:ProjectDocument?=null
                        scenario.onActivity { activity -> matched=activity.activeDocument?.takeIf(match) }
                        matched?.let { return it }
                        SystemClock.sleep(80)
                    } while(SystemClock.elapsedRealtime()<deadline)
                    throw AssertionError("Studio did not install the expected project and screen")
                }
                data class ScreenWitness(val size:com.androidmocks.model.StillSize,val mask:ByteArray) {
                    fun distance(other:ScreenWitness):Int {
                        assertEquals(size,other.size)
                        return mask.indices.count { mask[it]!=other.mask[it] }
                    }
                    fun populations():List<Int> = (1..2).map { marker -> mask.count { it.toInt()==marker } }
                }
                fun frameCount():Long {
                    var count=0L
                    scenario.onActivity { count=checkNotNull(it.studioViewport).submittedFrameCount }
                    return count
                }
                fun witnessAfter(priorFrame:Long):ScreenWitness {
                    val deadline=SystemClock.elapsedRealtime()+15_000L
                    do {
                        val received=CountDownLatch(1)
                        val result=java.util.concurrent.atomic.AtomicReference<ScreenWitness>()
                        var accepted=false
                        scenario.onActivity { activity ->
                            val viewport=activity.studioViewport
                            if(viewport!=null && !viewport.screenPreparationPending && !viewport.screenPreparationFailed &&
                                viewport.submittedFrameCount>priorFrame) {
                                accepted=viewport.captureStill(true,512) { size,rgba ->
                                    val mask=ByteArray(size.width*size.height)
                                    val row=IntArray(size.width)
                                    for(y in 0 until size.height) {
                                        com.androidmocks.model.StillPixels.rowToStraightArgb(rgba,size,y,row)
                                        for(x in row.indices) {
                                            val rgb=row[x]
                                            if(Color.alpha(rgb)<224) continue
                                            val r=Color.red(rgb); val g=Color.green(rgb); val b=Color.blue(rgb)
                                            mask[y*size.width+x]=when {
                                                minOf(r,b)>70 && minOf(r,b)*10>g*14 -> 1
                                                minOf(g,b)>70 && minOf(g,b)*10>r*14 -> 2
                                                else -> 0
                                            }.toByte()
                                        }
                                    }
                                    result.set(ScreenWitness(size,mask))
                                    received.countDown()
                                }
                            }
                        }
                        if(accepted && received.await(3,TimeUnit.SECONDS)) return checkNotNull(result.get())
                        SystemClock.sleep(100)
                    } while(SystemClock.elapsedRealtime()<deadline)
                    throw AssertionError("No native still after a new submitted frame (previous=$priorFrame)")
                }
                val empty=witnessAfter(0)
                val beforeImport=frameCount()
                val imported=store.importPhotoStream { bytes.inputStream() }.get(10,TimeUnit.SECONDS)
                scenario.onActivity { studio ->
                    originalId=checkNotNull(studio.activeDocument).projectId
                    studio.acceptImported(imported)
                }
                val id=checkNotNull(originalId)
                val original=awaitDocument { it.projectId==id && it.screenMedia==imported.media }
                val withImage=witnessAfter(beforeImport)
                val separation=withImage.distance(empty)
                assertTrue("The actual screen must contain both supplied colors, not the fixture: " +
                    "screen=${withImage.populations()} default=${empty.populations()} delta=$separation",
                    withImage.populations().all { it>=100 } && separation>=240)
                val beforeRemove=frameCount()
                verifiedStudioAction(R.string.photo_clear,StudioActionId.REMOVE_SCREEN_IMAGE)
                val removed=awaitDocument { it.projectId==id && it.screenMedia==null }
                assertEquals(original.revision+1,removed.revision)
                assertEquals(original.scene,removed.scene)
                val withoutImage=witnessAfter(beforeRemove)
                assertTrue("Removal must return to the baseline native screen, not keep the previous texture: " +
                    "baselineDelta=${withoutImage.distance(empty)} imageDelta=${withoutImage.distance(withImage)}",
                    withoutImage.distance(empty)<=maxOf(8,separation/10) && withoutImage.distance(withImage)>=separation*9/10)

                // An intervening scene edit must survive image recovery; the image button is not a scene rollback.
                scenario.onActivity { it.selectBackground(com.androidmocks.model.StudioBackground.IVORY) }
                val styled=awaitDocument { it.screenMedia==null && it.scene.background==com.androidmocks.model.StudioBackground.IVORY }
                store.flush(id).get(15,TimeUnit.SECONDS).getOrThrow()
                withProjectLoadBlocked(store) {
                    repeat(2) {
                        scenario.recreate()
                        scenario.onActivity {
                            assertNull("An interrupted load cannot expose an old image or Undo",it.activeDocument)
                            assertNull(it.studioViewport)
                        }
                    }
                }
                assertEquals(styled,awaitDocument { it.projectId==id && it.screenMedia==null })
                assertTrue("An image must not recover before explicit Undo",
                    witnessAfter(0).distance(empty)<=maxOf(8,separation/10))
                val beforeUndo=frameCount()
                verifiedStudioAction(R.string.photo_remove_undo,StudioActionId.UNDO_REMOVE_SCREEN_IMAGE)
                val restored=awaitDocument { it.projectId==id && it.screenMedia==imported.media }
                assertEquals(styled.revision+1,restored.revision)
                assertEquals(styled.scene,restored.scene)
                val restoredPixels=witnessAfter(beforeUndo)
                assertTrue("Undo must restore the original native screen mask under the new backdrop: " +
                    "restored=${restoredPixels.populations()} originalDelta=${restoredPixels.distance(withImage)}",
                    restoredPixels.populations().all { it>=100 } &&
                        restoredPixels.distance(withImage)<=maxOf(8,separation/10) &&
                        restoredPixels.distance(withoutImage)>=separation*9/10)
                android.util.Log.i("AndroidMocksScreenUndo","recreations=2 explicitUndo=true twoMarkers=true changedPixels=$separation " +
                    "removedBaselineDelta=${withoutImage.distance(empty)} restoredSourceDelta=${restoredPixels.distance(withImage)}")
                assertEquals(restored,(store.load(id).get(10,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                val decoded=store.decodePhoto(imported.media).get(10,TimeUnit.SECONDS)
                try {
                    assertEquals(Color.MAGENTA,decoded.getPixel(30,120))
                    assertEquals(Color.CYAN,decoded.getPixel(90,120))
                } finally { decoded.recycle() }
                verifiedStudioWindow { it.assertAbsent(StudioActionId.UNDO_REMOVE_SCREEN_IMAGE) }

                verifiedStudioAction(R.string.photo_clear,StudioActionId.REMOVE_SCREEN_IMAGE)
                awaitDocument { it.projectId==id && it.screenMedia==null }
                store.open(ProjectOpenRequest.Create(otherId)).get(10,TimeUnit.SECONDS)
                scenario.onActivity { it.openProject(ProjectOpenRequest.Existing(otherId)) }
                awaitDocument { it.projectId==otherId }
                verifiedStudioWindow {
                    it.awaitVisibleLabel(studioInspectorTabTag(R.string.studio_device),context.getString(R.string.studio_device),selectedTab=true)
                    it.assertAbsent(StudioActionId.UNDO_REMOVE_SCREEN_IMAGE)
                }
                scenario.onActivity { it.openProject(ProjectOpenRequest.Existing(id)) }
                awaitDocument { it.projectId==id && it.screenMedia==null }
                verifiedStudioWindow {
                    it.awaitVisibleLabel(studioInspectorTabTag(R.string.studio_device),context.getString(R.string.studio_device),selectedTab=true)
                    it.assertAbsent(StudioActionId.UNDO_REMOVE_SCREEN_IMAGE)
                }
            }
        } finally {
            store.delete(otherId).get(10,TimeUnit.SECONDS)
            originalId?.let { store.delete(it).get(10,TimeUnit.SECONDS) }
        }
    }

    @Suppress("DEPRECATION")
    @Test fun animatedScreenSelectionPreservesAuthoredSceneAndAllowsAnExplicitStaticRetry() {
        val instrument=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val context=instrument.targetContext
        val store=ProjectStore.get(context)
        val apng=android.util.Base64.decode(
            "iVBORw0KGgoAAAANSUhEUgAAABAAAAAgCAIAAACU62+bAAAACGFjVEwAAAACAAAAAPONk3AAAAAaZmNUTAAAAAAAAAAQAAAAIAAAAAAAAAAAAAEACgAAr+Fu9AAAAB5JREFUeJxjZPjPQBJgIk35qIZRDaMaRjWMahiaGgDiXAE/l33FKQAAABpmY1RMAAAAAQAAABAAAAAgAAAAAAAAAAAAAQAKAAA0koQgAAAAI2ZkQVQAAAACeJxjZGD4z0AKYCJJ9aiGUQ2jGkY1jGoYohoA4V0BP7YbTdYAAAAASUVORK5CYII=",0)
        val webp=android.util.Base64.decode(
            "UklGRoQAAABXRUJQVlA4WAoAAAACAAAADwAAHwAAQU5JTQYAAAAAAAAAAABBTk1GKAAAAAAAAAAAAA8AAB8AAGQAAAJWUDhMDwAAAC8PwAcAB9D/iP4HIqL/AQBBTk1GKAAAAAAAAAAAAA8AAB8AAGQAAABWUDhMDwAAAC8PwAcABxDR//4HIqL/AQA=",0)
        fun still(color:Int):ByteArray {
            val bitmap=Bitmap.createBitmap(16,32,Bitmap.Config.ARGB_8888)
            return java.io.ByteArrayOutputStream().use {
                try { bitmap.eraseColor(color); assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)); it.toByteArray() }
                finally { bitmap.recycle() }
            }
        }
        val retry=still(Color.BLUE)
        val cache=StillShareCache(context.cacheDir)
        val staged=mutableListOf<java.io.File>()
        fun localContent(bytes:ByteArray):android.net.Uri {
            val file=cache.stage(StillFormat.PNG,bytes,System.currentTimeMillis()).also(staged::add)
            return androidx.core.content.FileProvider.getUriForFile(context,context.packageName+".still-shares",file)
        }
        val contract=androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
        val request=androidx.activity.result.PickVisualMediaRequest(
            androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)
        val target=contract.createIntent(context,request)
        val choice=java.util.concurrent.atomic.AtomicReference<android.net.Uri?>()
        val starts=java.util.concurrent.atomic.AtomicInteger()
        val simulatedPicker=object:android.app.Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:android.content.Intent):android.app.Instrumentation.ActivityResult? {
                if(intent.action!=target.action || intent.type!=target.type || intent.component!=target.component) return null
                val uri=checkNotNull(choice.getAndSet(null))
                starts.incrementAndGet()
                // The real button and ActivityResult callback run. Only the OS
                // selection is supplied here; the app reads a sealed local fixture.
                return android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK,android.content.Intent().setData(uri))
            }
        }
        var project:String?=null
        instrument.addMonitor(simulatedPicker)
        try {
            val animated=localContent(apng)
            val blue=localContent(retry)
            launchProject().use { scenario ->
                frame(scenario,0)
                val original=store.importPhotoStream { still(Color.RED).inputStream() }.get(10,TimeUnit.SECONDS)
                lateinit var before:ProjectDocument
                scenario.onActivity { studio ->
                    project=checkNotNull(studio.activeDocument).projectId
                    studio.acceptImported(original)
                    studio.addMotionPose()
                    studio.selectComposition(StudioComposition.SIDE)
                    studio.addMotionPose()
                    before=checkNotNull(studio.activeDocument)
                }
                val id=checkNotNull(project)
                assertNotNull(before.scene.motion)
                assertEquals(original.media,before.screenMedia)
                val incorrectWebP=assertThrows(java.util.concurrent.ExecutionException::class.java) {
                    store.importPhotoStream { webp.inputStream() }.get(10,TimeUnit.SECONDS)
                }
                assertTrue(incorrectWebP.cause is AnimatedScreenImage)
                choice.set(animated)
                verifiedStudioAction(R.string.photo_replace,StudioActionId.PICK_SCREEN_IMAGE)
                verifiedStudioWindow {
                    it.awaitVisibleLabel(StudioActionId.SCREEN_IMAGE_ERROR,context.getString(R.string.photo_animated_rejected))
                }
                assertEquals(1,starts.get())
                scenario.onActivity { assertEquals(before,it.activeDocument) }
                assertEquals(before,(store.load(id).get(10,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                fun digest(bytes:ByteArray)=java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                    .joinToString("") { "%02x".format(it.toInt() and 255) }
                for(rejected in listOf(apng,webp)) {
                    assertFalse(java.io.File(context.filesDir,"studio/media/${digest(rejected)}.bin").exists())
                }
                choice.set(blue)
                verifiedStudioAction(R.string.photo_replace,StudioActionId.PICK_SCREEN_IMAGE)
                val expected=digest(retry)
                val deadline=SystemClock.elapsedRealtime()+15_000
                var result:ProjectDocument?=null
                do {
                    scenario.onActivity { result=it.activeDocument?.takeIf { doc -> doc.screenMedia?.sha256==expected } }
                    if(result!=null) break
                    SystemClock.sleep(80)
                } while(SystemClock.elapsedRealtime()<deadline)
                val after=checkNotNull(result) { "Static retry was not installed" }
                assertEquals(2,starts.get())
                assertEquals(before.revision+1,after.revision)
                assertEquals(before.scene,after.scene)
                assertEquals(before.motionIndex,after.motionIndex)
                assertEquals(after,(store.load(id).get(10,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                verifiedStudioWindow { it.assertAbsent(StudioActionId.SCREEN_IMAGE_ERROR) }
                val decoded=store.decodePhoto(checkNotNull(after.screenMedia)).get(10,TimeUnit.SECONDS)
                try { assertEquals(Color.BLUE,decoded.getPixel(8,16)) } finally { decoded.recycle() }
            }
        } finally {
            instrument.removeMonitor(simulatedPicker)
            staged.forEach(cache::discard)
            project?.let { store.delete(it).get(10,TimeUnit.SECONDS) }
        }
    }

    @Test fun transparentStillHasAlphaAndPreservesViewport() {
        verifyOpaqueJpegCodec()
        verifyPngAlphaRamp()
        launchProject().use { scenario ->
            val before = frame(scenario,0)
            val latch = CountDownLatch(1)
            val output = java.util.concurrent.atomic.AtomicReference<Pair<com.androidmocks.model.StillSize,ByteArray>>()
            scenario.onActivity { activity ->
                val viewport = requireNotNull(activity.studioViewport)
                assertTrue(viewport.captureStill(true,256) { size, rgba ->
                    try { output.set(size to StillPng.encode(size,rgba)) }
                    finally { latch.countDown() }
                })
            }
            assertTrue("Offscreen readback timed out",latch.await(20,TimeUnit.SECONDS))
            val (size,bytes) = requireNotNull(output.get())
            assertEquals(256,maxOf(size.width,size.height))
            val bitmap = requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size))
            try {
                assertEquals(size.width,bitmap.width)
                assertEquals(size.height,bitmap.height)
                val pixels = IntArray(size.width*size.height)
                bitmap.getPixels(pixels,0,size.width,0,0,size.width,size.height)
                assertTrue("Transparent background",pixels.count { Color.alpha(it) == 0 } > pixels.size/10)
                assertTrue("Opaque geometry",pixels.count { Color.alpha(it) == 255 } > 30)
                for (x in listOf(2,bitmap.width-3)) for (y in listOf(2,bitmap.height-3)) {
                    assertEquals("Clear corner ($x,$y)",0,Color.alpha(bitmap.getPixel(x,y)))
                }
            } finally { bitmap.recycle() }
            fun alphaBounds(data:ByteArray): DoubleArray {
                val image=requireNotNull(android.graphics.BitmapFactory.decodeByteArray(data,0,data.size))
                try {
                    val pixels=IntArray(image.width*image.height)
                    image.getPixels(pixels,0,image.width,0,0,image.width,image.height)
                    var x0=image.width;var y0=image.height;var x1=0;var y1=0
                    for(y in 0 until image.height) for(x in 0 until image.width) if(Color.alpha(pixels[y*image.width+x])>128) {
                        x0=minOf(x0,x);y0=minOf(y0,y);x1=maxOf(x1,x+1);y1=maxOf(y1,y+1)
                    }
                    assertTrue(x1>x0 && y1>y0)
                    return doubleArrayOf(x0.toDouble()/image.width,y0.toDouble()/image.height,x1.toDouble()/image.width,y1.toDouble()/image.height)
                } finally { image.recycle() }
            }
            val baselineBounds=alphaBounds(bytes)
            frame(scenario,before)
            lateinit var viewport: FixtureViewport
            var w=0;var h=0
            scenario.onActivity { viewport=requireNotNull(it.studioViewport); w=viewport.width;h=viewport.height }
            for(aspect in listOf(com.androidmocks.model.StillAspect.STORY,com.androidmocks.model.StillAspect.CLASSIC,
                com.androidmocks.model.StillAspect.SQUARE,com.androidmocks.model.StillAspect.LANDSCAPE)) {
                val exact=requireNotNull(aspect.size(256))
                val done=CountDownLatch(1)
                val result=java.util.concurrent.atomic.AtomicReference<ByteArray>()
                scenario.onActivity {
                    assertSame(viewport,it.studioViewport)
                    assertTrue("Capture $aspect",viewport.captureStill(true,256,exact) { actual,rgba ->
                        try { assertEquals(exact,actual); result.set(StillPng.encode(actual,rgba)) }
                        finally { done.countDown() }
                    })
                }
                assertTrue("Readback $aspect",done.await(20,TimeUnit.SECONDS))
                val data=requireNotNull(result.get())
                val image=requireNotNull(android.graphics.BitmapFactory.decodeByteArray(data,0,data.size))
                try {
                    assertEquals(exact.width,image.width);assertEquals(exact.height,image.height)
                    val pixels=IntArray(image.width*image.height)
                    image.getPixels(pixels,0,image.width,0,0,image.width,image.height)
                    assertTrue("Visible device $aspect",pixels.count{Color.alpha(it)>128}>30)
                    assertTrue("Clear background $aspect",pixels.count{Color.alpha(it)==0}>30)
                } finally { image.recycle() }
                val baseCrop=com.androidmocks.model.StillCrop.fit(w,h,size)
                val targetCrop=com.androidmocks.model.StillCrop.fit(w,h,exact)
                val expected=doubleArrayOf(
                    (baseCrop.left+baselineBounds[0]*baseCrop.width-targetCrop.left)/targetCrop.width,
                    (baseCrop.top+baselineBounds[1]*baseCrop.height-targetCrop.top)/targetCrop.height,
                    (baseCrop.left+baselineBounds[2]*baseCrop.width-targetCrop.left)/targetCrop.width,
                    (baseCrop.top+baselineBounds[3]*baseCrop.height-targetCrop.top)/targetCrop.height)
                val actual=alphaBounds(data)
                for(i in 0..3) assertEquals("Crop alpha edge $aspect/$i",expected[i].coerceIn(0.0,1.0),actual[i],.04)
                scenario.onActivity { assertSame(viewport,it.studioViewport);assertEquals(w,viewport.width);assertEquals(h,viewport.height) }
            }
            scenario.onActivity { assertEquals(1,requireNotNull(it.studioViewport).engineOpenCount) }
        }
    }

    @Test fun gradientExportHasColorVariationAndTransparentModeExcludesIt() {
        launchProject().use { scenario ->
            val before = frame(scenario,0)
            scenario.onActivity { it.selectBackground(com.androidmocks.model.StudioBackground.GRADIENT_AMBER) }
            frame(scenario,before)
            fun capture(transparent: Boolean): Bitmap {
                val latch = CountDownLatch(1)
                val output = java.util.concurrent.atomic.AtomicReference<ByteArray>()
                scenario.onActivity { activity ->
                    assertTrue(requireNotNull(activity.studioViewport).captureStill(transparent,256) { size,rgba ->
                        try { output.set(StillPng.encode(size,rgba)) }
                        finally { latch.countDown() }
                    })
                }
                assertTrue(latch.await(20,TimeUnit.SECONDS))
                val bytes = requireNotNull(output.get())
                return requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size))
            }
            val opaque = capture(false)
            try {
                val top = opaque.getPixel(2,2)
                val bottom = opaque.getPixel(2,opaque.height-3)
                assertEquals(255,Color.alpha(top))
                assertEquals(255,Color.alpha(bottom))
                assertTrue("Gradient should brighten toward the top",Color.red(top)>Color.red(bottom)+15)
            } finally { opaque.recycle() }
            val clear = capture(true)
            try {
                assertEquals(0,Color.alpha(clear.getPixel(2,2)))
                assertEquals(0,Color.alpha(clear.getPixel(2,clear.height-3)))
            } finally { clear.recycle() }
            scenario.onActivity { assertEquals(1,requireNotNull(it.studioViewport).engineOpenCount) }
        }
    }

    @Test fun contactShadowsKeepScreenAndTransparentExportAcrossDeviceReplacement() {
        launchProject().use { scenario ->
            var count = frame(scenario,0)
            scenario.onActivity { it.setContactShadows(true) }
            count = frame(scenario,count)
            scenario.onActivity { it.selectDevice(StudioDevice.TABLET) }
            count = frame(scenario,count)
            val latch = CountDownLatch(1)
            val result = java.util.concurrent.atomic.AtomicReference<ByteArray>()
            scenario.onActivity { activity ->
                assertTrue(requireNotNull(activity.studioViewport).captureStill(true,256) { size,rgba ->
                    try { result.set(StillPng.encode(size,rgba)) }
                    finally { latch.countDown() }
                })
            }
            assertTrue("Shadow-enabled PNG readback timed out",latch.await(20,TimeUnit.SECONDS))
            val bytes = requireNotNull(result.get())
            val bitmap = requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size))
            try {
                assertEquals(0,Color.alpha(bitmap.getPixel(2,2)))
                val pixels = IntArray(bitmap.width*bitmap.height)
                bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
                assertTrue(pixels.count { Color.alpha(it) == 255 } > 30)
            } finally { bitmap.recycle() }
            count = frame(scenario,count)
            scenario.onActivity { it.setContactShadows(false) }
            count = frame(scenario,count)
            scenario.onActivity { it.undo() }
            frame(scenario,count)
            scenario.onActivity { assertEquals(1,requireNotNull(it.studioViewport).engineOpenCount) }
        }
    }

    @Test fun timelineScrubUsesDisplayedPoseAndDoesNotPolluteUndo() {
        launchProject().use { scenario ->
            var count = frame(scenario,0)
            val home = StudioDevice.PHONE.homeRig()
            val hero = com.androidmocks.model.StudioComposition.HERO.rig(StudioDevice.PHONE)
            scenario.onActivity {
                it.addMotionPose()
                it.selectComposition(com.androidmocks.model.StudioComposition.HERO)
                it.addMotionPose()
                it.scrubMotion(0)
                assertEquals(home,requireNotNull(it.studioViewport).displayedStudioRig)
            }
            count = frame(scenario,count)
            lateinit var original: ProjectDocument
            scenario.onActivity { activity ->
                original = requireNotNull(activity.activeDocument)
                activity.scrubMotion(700_000)
                assertSame(original,activity.activeDocument)
            }
            verifiedStudioAction(R.string.studio_motion,studioInspectorTabTag(R.string.studio_motion))
            verifiedStudioAction(R.string.motion_next_frame,StudioActionId.NEXT_FRAME)
            val source = requireNotNull(original.scene.motion)
            val keyedRig = source.evaluate(733_333)
            scenario.onActivity {
                assertEquals(keyedRig,requireNotNull(it.studioViewport).displayedStudioRig)
                assertSame(original,it.activeDocument)
            }
            verifiedStudioAction(R.string.motion_insert_at_playhead,StudioActionId.INSERT_POSE)
            scenario.onActivity {
                val keyed = requireNotNull(it.activeDocument)
                assertEquals(original.revision+1,keyed.revision)
                assertEquals(1,keyed.motionIndex)
                assertEquals(keyedRig,keyed.scene.studioRig)
                assertEquals(listOf(0L,733_333L,1_500_000L),
                    com.androidmocks.model.TimelineLayout.starts(requireNotNull(keyed.scene.motion)))
                assertEquals(source.durationUs,keyed.scene.motion?.durationUs)
                it.undo()
                assertEquals(original.scene,it.activeDocument?.scene)
                it.redo()
                assertEquals(keyed.scene,it.activeDocument?.scene)
                it.undo()
                it.scrubMotion(2_000_000)
                assertEquals(hero,requireNotNull(it.studioViewport).displayedStudioRig)
                it.undo()
                it.scrubMotion(0)
                assertEquals(home,requireNotNull(it.studioViewport).displayedStudioRig)
                it.exitMotionPreview()
                assertEquals(hero,requireNotNull(it.studioViewport).displayedStudioRig)
                assertEquals(1,requireNotNull(it.studioViewport).engineOpenCount)
            }
            count=frame(scenario,count)
            val side=com.androidmocks.model.StudioComposition.SIDE.rig(StudioDevice.PHONE)
            lateinit var beforeDelete:ProjectDocument
            lateinit var afterDelete:ProjectDocument
            scenario.onActivity {
                repeat(it.activeDocument?.scene?.motion?.keyframes?.size ?: 0) { _ -> it.removeMotionPose() }
                it.selectComposition(com.androidmocks.model.StudioComposition.SIDE)
                it.addMotionPose()
                it.selectComposition(com.androidmocks.model.StudioComposition.HERO)
                it.addMotionPose()
                beforeDelete=checkNotNull(it.activeDocument)
                assertEquals(1,beforeDelete.motionIndex)
                it.scrubMotion(0L)
                it.removeMotionPose()
                assertEquals("Delete while reviewing must not change the timeline",beforeDelete,it.activeDocument)
                assertEquals(side,checkNotNull(it.studioViewport).displayedStudioRig)
                it.exitMotionPreview()
                assertEquals(hero,checkNotNull(it.studioViewport).displayedStudioRig)
                it.removeMotionPose()
                afterDelete=checkNotNull(it.activeDocument)
                assertEquals(0,afterDelete.motionIndex)
                assertEquals(side,afterDelete.scene.motion?.keyframes?.single()?.rig)
                assertEquals(side,checkNotNull(it.studioViewport).displayedStudioRig)
                it.replaceMotionPose()
                assertEquals("Replacing with what is visible cannot overwrite a survivor with the deleted view",
                    afterDelete,it.activeDocument)
            }
            count=frame(scenario,count)
            scenario.onActivity {
                it.undo()
                assertEquals(beforeDelete.scene,it.activeDocument?.scene)
                assertEquals(1,it.activeDocument?.motionIndex)
                assertEquals(hero,checkNotNull(it.studioViewport).displayedStudioRig)
            }
            count=frame(scenario,count)
            scenario.onActivity {
                it.redo()
                assertEquals(afterDelete.scene,it.activeDocument?.scene)
                assertEquals(0,it.activeDocument?.motionIndex)
                assertEquals(side,checkNotNull(it.studioViewport).displayedStudioRig)
            }
            frame(scenario,count)
        }
    }

    @Test fun draggingAndReversingMotionNeverArmAPoseDifferentFromTheRenderedCamera() {
        launchProject().use { scenario ->
            val initialFrame=frame(scenario,0)
            val home=StudioDevice.PHONE.homeRig()
            val hero=StudioComposition.HERO.rig(StudioDevice.PHONE)
            lateinit var before:ProjectDocument
            lateinit var dragged:ProjectDocument
            fun assertEditablePose(activity:MainActivity,index:Int,rig:com.androidmocks.model.CameraRig) {
                val visible=checkNotNull(activity.studioViewport).displayedStudioRig
                val doc=checkNotNull(activity.activeDocument)
                assertEquals(index,doc.motionIndex)
                assertEquals(rig,doc.scene.motion?.keyframes?.get(index)?.rig)
                assertEquals(rig,doc.scene.studioRig)
                assertEquals(rig,visible)
                activity.replaceMotionPose()
                assertEquals("Replacing an unedited view must not change the document",doc,activity.activeDocument)
            }
            scenario.onActivity { activity ->
                activity.addMotionPose()
                activity.selectComposition(StudioComposition.HERO)
                activity.addMotionPose()
                activity.selectMotionPose(0)
                before=checkNotNull(activity.activeDocument)
                assertEditablePose(activity,0,home)
                val start=TimelineLayout.starts(checkNotNull(before.scene.motion))[1]
                activity.moveMotionPose(1,start)
                assertEquals(before,activity.activeDocument) // no-op drag keeps the selection
                activity.moveMotionPose(1,start-100_000L)
                dragged=checkNotNull(activity.activeDocument)
                assertEquals(start-100_000L,TimelineLayout.starts(checkNotNull(dragged.scene.motion))[1])
                assertEditablePose(activity,1,hero)
            }
            val draggedFrame=frame(scenario,initialFrame)
            scenario.onActivity { activity ->
                activity.undo()
                assertEquals(before.scene,activity.activeDocument?.scene)
                assertEditablePose(activity,0,home)
                activity.redo()
                assertEquals(dragged.scene,activity.activeDocument?.scene)
                assertEditablePose(activity,1,hero)
                activity.editMotionStoryboard(MotionStoryboard.Command.REVERSE)
                val reversed=checkNotNull(activity.activeDocument).scene
                assertEditablePose(activity,0,hero)
                activity.undo() // Camera is unchanged, but its motion position is not.
                assertEquals(dragged.scene,activity.activeDocument?.scene)
                assertEditablePose(activity,1,hero)
                activity.redo()
                assertEquals(reversed,activity.activeDocument?.scene)
                assertEditablePose(activity,0,hero)
            }
            frame(scenario,draggedFrame)
        }
    }

    @Test fun duplicateSameAngleUndoKeepsTimingOnTheOriginalPose() {
        launchProject().use { scenario ->
            frame(scenario,0)
            scenario.onActivity { activity ->
                activity.addMotionPose()
                activity.updateMotionSegment(700_000L,200_000L,MotionEase.EASE_IN)
                activity.addMotionPose()
                activity.updateMotionSegment(1_800_000L,300_000L,MotionEase.EASE_OUT)
                activity.selectMotionPose(0)
                val original=checkNotNull(activity.activeDocument)
                val keys=checkNotNull(original.scene.motion).keyframes
                assertEquals(2,keys.size)
                assertEquals(keys[0].rig,keys[1].rig)
                assertEquals(0,original.motionIndex)

                activity.editMotionStoryboard(MotionStoryboard.Command.DUPLICATE)
                val duplicated=checkNotNull(activity.activeDocument)
                assertEquals(1,duplicated.motionIndex)
                assertEquals(listOf(700_000L,250_000L,1_800_000L),
                    duplicated.scene.motion?.keyframes?.map { it.holdUs })
                activity.undo()
                assertEquals(original.scene,activity.activeDocument?.scene)
                assertEquals(0,activity.activeDocument?.motionIndex)
                activity.redo()
                assertEquals(duplicated.scene,activity.activeDocument?.scene)
                assertEquals(1,activity.activeDocument?.motionIndex)
                activity.undo()
                activity.updateMotionSegment(990_000L,200_000L,MotionEase.EASE_IN)
                val edited=checkNotNull(activity.activeDocument)
                assertEquals(0,edited.motionIndex)
                assertEquals(listOf(keys[0].copy(holdUs=990_000L),keys[1]),edited.scene.motion?.keyframes)
                assertEquals(keys[0].rig,checkNotNull(activity.studioViewport).displayedStudioRig)
                activity.redo() // subsequent timing edit retired the old duplicate branch
                assertEquals(edited,activity.activeDocument)
            }
        }
    }

    @Test fun selectingMotionCameraRestoresTheExportedPoseAndEditTargetThroughUndoRedo() {
        launchProject().use { scenario ->
            frame(scenario,0)
            val home=StudioDevice.PHONE.homeRig()
            val side=StudioComposition.SIDE.rig(StudioDevice.PHONE)
            lateinit var before:ProjectDocument
            lateinit var selected:ProjectDocument
            fun mask():BooleanArray {
                var result:BooleanArray?=null
                val captured=java.util.concurrent.CountDownLatch(1)
                scenario.onActivity {
                    val view=checkNotNull(it.studioViewport)
                    assertTrue(view.captureStill(true,256) { size,rgba ->
                        result=BooleanArray(size.width*size.height) { pixel -> (rgba.get(pixel*4+3).toInt() and 255)>128 }
                        captured.countDown()
                    })
                }
                assertTrue("Real native still capture timed out",captured.await(15,java.util.concurrent.TimeUnit.SECONDS))
                return checkNotNull(result).also {
                    assertTrue("Expected visible device and transparency",it.count { opaque -> opaque }>30 && it.count { opaque -> !opaque }>30)
                }
            }
            fun difference(a:BooleanArray,b:BooleanArray):Int {
                assertEquals(a.size,b.size)
                return a.indices.count { a[it]!=b[it] }
            }
            scenario.onActivity {
                it.addMotionPose()
                it.updateMotionSegment(700_000L,0L,MotionEase.LINEAR)
                it.selectComposition(StudioComposition.SIDE)
                it.addMotionPose()
                it.updateMotionSegment(1_500_000L,0L,MotionEase.LINEAR)
                before=checkNotNull(it.activeDocument)
                assertEquals(1,before.motionIndex)
                assertEquals(side,checkNotNull(it.studioViewport).displayedStudioRig)
            }
            val sideMask=mask()
            scenario.onActivity {
                it.selectMotionPose(0)
                selected=checkNotNull(it.activeDocument)
                assertEquals(0,selected.motionIndex)
                assertEquals(before.scene.motion,selected.scene.motion)
                assertEquals(home,checkNotNull(it.studioViewport).displayedStudioRig)
            }
            val homeMask=mask()
            val separation=difference(homeMask,sideMask)
            assertTrue("The two captured poses need independently distinguishable geometry: $separation",separation>80)
            scenario.onActivity {
                it.undo()
                assertEquals(before.scene,it.activeDocument?.scene)
                assertEquals("Undo must not leave the other timing row armed",1,it.activeDocument?.motionIndex)
                assertEquals(side,checkNotNull(it.studioViewport).displayedStudioRig)
            }
            val undone=mask()
            assertTrue("Undo still must match the original camera",difference(undone,sideMask)<=separation/8)
            scenario.onActivity {
                it.redo()
                assertEquals(selected.scene,it.activeDocument?.scene)
                assertEquals(0,it.activeDocument?.motionIndex)
                assertEquals(home,checkNotNull(it.studioViewport).displayedStudioRig)
            }
            val redone=mask()
            assertTrue("Redo still must match the selected camera",difference(redone,homeMask)<=separation/8)
            scenario.onActivity {
                it.undo()
                val timeline=checkNotNull(before.scene.motion)
                it.updateMotionSegment(1_990_000L,0L,MotionEase.LINEAR)
                val edited=checkNotNull(it.activeDocument)
                assertEquals(1,edited.motionIndex)
                assertEquals(listOf(timeline.keyframes[0],timeline.keyframes[1].copy(holdUs=1_990_000L)),
                    edited.scene.motion?.keyframes)
                it.redo()
                assertEquals("A new timing edit retires the original redo branch",edited,it.activeDocument)
            }
        }
    }

    @Test fun delayedPoseControlsCannotRetimeOrDeleteAnotherRenderedRevision() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store=ProjectStore.get(context)
        launchProject().use { scenario ->
            frame(scenario,0)
            lateinit var finished:ProjectDocument
            scenario.onActivity { studio ->
                studio.applyMotionPoseAction(studio.captureMotionPoseScope(),MotionPoseUiAction.Add)
                studio.applyMotionPoseAction(studio.captureMotionPoseScope(),
                    MotionPoseUiAction.Timing(700_000L,0L,MotionEase.LINEAR))
                studio.applyMotionPoseAction(studio.captureMotionPoseScope(),MotionPoseUiAction.Add)
                studio.applyMotionPoseAction(studio.captureMotionPoseScope(),
                    MotionPoseUiAction.Timing(1_500_000L,0L,MotionEase.LINEAR))
                studio.applyMotionPoseAction(studio.captureMotionPoseScope(),MotionPoseUiAction.Select(0))
                val oldRow=checkNotNull(studio.captureMotionPoseScope())
                val before=checkNotNull(studio.activeDocument)
                val timeline=checkNotNull(before.scene.motion)
                assertEquals(timeline.keyframes[0].rig,timeline.keyframes[1].rig)
                assertEquals(0,before.motionIndex)
                studio.applyMotionPoseAction(oldRow,MotionPoseUiAction.Select(1))
                val nextRow=checkNotNull(studio.activeDocument)
                assertSame(timeline,nextRow.scene.motion)
                assertEquals(1,nextRow.motionIndex)

                val late=MotionPoseUiAction.Timing(990_000L,0L,MotionEase.LINEAR)
                studio.applyMotionPoseAction(oldRow,late)
                studio.applyMotionPoseAction(oldRow,MotionPoseUiAction.Remove)
                studio.applyMotionPoseAction(oldRow,MotionPoseUiAction.Move(1,500_000L))
                assertSame("Callbacks from the previous rendered row cannot author this project",nextRow,studio.activeDocument)

                val modern=checkNotNull(studio.captureMotionPoseScope())
                studio.scrubMotion(200_000)
                studio.scrubMotion(450_000)
                studio.applyMotionPoseAction(modern,MotionPoseUiAction.Insert(200_000))
                assertSame("A queued insertion cannot move to a different preview frame",nextRow,studio.activeDocument)
                studio.exitMotionPreview()
                studio.applyMotionPoseAction(modern,MotionPoseUiAction.Timing(1_990_000L,0L,MotionEase.LINEAR))
                val edited=checkNotNull(studio.activeDocument)
                assertEquals(listOf(timeline.keyframes[0],timeline.keyframes[1].copy(holdUs=1_990_000L)),
                    edited.scene.motion?.keyframes)
                studio.undo()
                val restored=checkNotNull(studio.activeDocument)
                assertSame(timeline,restored.scene.motion)
                assertEquals(1,restored.motionIndex)
                studio.applyMotionPoseAction(modern,MotionPoseUiAction.Remove)
                assertSame("Even a restored timeline must not revive callbacks from its prior revision",restored,studio.activeDocument)

                studio.applyMotionPoseAction(studio.captureMotionPoseScope(),
                    MotionPoseUiAction.Timing(2_200_000L,0L,MotionEase.LINEAR))
                finished=checkNotNull(studio.activeDocument)
                assertEquals(listOf(timeline.keyframes[0],timeline.keyframes[1].copy(holdUs=2_200_000L)),
                    finished.scene.motion?.keyframes)
                assertEquals(timeline.keyframes[1].rig,checkNotNull(studio.studioViewport).displayedStudioRig)
            }
            store.flush(finished.projectId).get(15,java.util.concurrent.TimeUnit.SECONDS).getOrThrow()
            val reloaded=store.load(finished.projectId).get(15,java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(finished,(reloaded as ProjectStorage.Loaded.Found).value)
        }
    }

    @Test fun switchingMockupKeepsTheSelectedMotionAngleThroughUndoAndRedo() {
        launchProject().use { scenario ->
            val openingFrame=frame(scenario,0)
            lateinit var initial:ProjectDocument
            lateinit var switched:ProjectDocument
            scenario.onActivity { activity ->
                activity.addMotionPose()
                activity.selectComposition(StudioComposition.SIDE)
                activity.addMotionPose()
                initial=checkNotNull(activity.activeDocument)
                assertEquals(1,initial.motionIndex)
                val expected=checkNotNull(initial.scene.motion).forDevice(StudioDevice.TABLET)
                activity.selectDevice(StudioDevice.TABLET)
                switched=checkNotNull(activity.activeDocument)
                val rig=expected.keyframes[1].rig
                assertNotEquals(StudioDevice.TABLET.homeRig(),rig)
                assertEquals(initial.revision+1,switched.revision)
                assertEquals(StudioDevice.TABLET,switched.scene.device)
                assertEquals(1,switched.motionIndex)
                assertEquals(expected,switched.scene.motion)
                assertEquals(rig,switched.scene.studioRig)
                assertEquals(rig,checkNotNull(activity.studioViewport).displayedStudioRig)
                activity.replaceMotionPose()
                assertEquals("Updating the untouched view after choosing a model must be a no-op",
                    switched,activity.activeDocument)
            }
            val tabletFrame=frame(scenario,openingFrame)
            scenario.onActivity { activity ->
                activity.undo()
                assertEquals(initial.scene,activity.activeDocument?.scene)
                assertEquals(1,activity.activeDocument?.motionIndex)
                assertEquals(initial.scene.studioRig,checkNotNull(activity.studioViewport).displayedStudioRig)
            }
            val restoredFrame=frame(scenario,tabletFrame)
            scenario.onActivity { activity ->
                activity.redo()
                assertEquals(switched.scene,activity.activeDocument?.scene)
                assertEquals(1,activity.activeDocument?.motionIndex)
                assertEquals(switched.scene.studioRig,checkNotNull(activity.studioViewport).displayedStudioRig)
            }
            frame(scenario,restoredFrame)
        }
    }

    @Test fun exactPausedMotionReviewSurvivesRecreationAndCannotFollowAnotherProject() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store=ProjectStore.get(context)
        val other="test-motion-reopen-"+java.util.UUID.randomUUID()
        var originalId:String?=null
        try {
            launchProject().use { scenario ->
                val started=frame(scenario,0)
                verifiedStudioAction(R.string.studio_motion,studioInspectorTabTag(R.string.studio_motion))
                lateinit var saved:ProjectDocument
                val reviewUs=733_333L
                val inUs=600_000L
                scenario.onActivity { activity ->
                    activity.appendMotionPreset(com.androidmocks.model.StudioMotionPreset.ORBIT_REVEAL)
                    saved=checkNotNull(activity.activeDocument)
                    originalId=saved.projectId
                    val timeline=checkNotNull(saved.scene.motion)
                    activity.setMotionReviewRange(timeline,inUs,1_000_000L)
                    activity.scrubMotion(reviewUs)
                    assertEquals(timeline.evaluate(reviewUs),checkNotNull(activity.studioViewport).displayedStudioRig)
                    assertSame(saved,activity.activeDocument)
                }
                frame(scenario,started)
                val originalTimeline=checkNotNull(saved.scene.motion)
                assertNotEquals(saved.scene.studioRig,originalTimeline.evaluate(reviewUs))
                store.flush(saved.projectId).get(15,TimeUnit.SECONDS).getOrThrow()

                withProjectLoadBlocked(store) {
                    // Keep both recreated activities in the real loading route.
                    // A second rotation cannot consume the first activity's ticket.
                    repeat(2) {
                        scenario.recreate()
                        scenario.onActivity { activity ->
                            assertNull(activity.activeDocument)
                            assertNull(activity.studioViewport)
                        }
                    }
                }
                val recreated=frame(scenario,0)
                scenario.onActivity { activity ->
                    val loaded=checkNotNull(activity.activeDocument)
                    assertEquals(saved,loaded)
                    assertNotSame(originalTimeline,loaded.scene.motion)
                    assertEquals(originalTimeline.evaluate(reviewUs),checkNotNull(activity.studioViewport).displayedStudioRig)
                }
                // Use real controls to prove playback stayed paused and the
                // rebound range belongs to the fresh editable timeline.
                verifiedStudioAction(R.string.motion_play,StudioActionId.PLAYBACK,tap=false)
                scenario.onActivity { activity ->
                    assertEquals(originalTimeline.evaluate(reviewUs),checkNotNull(activity.studioViewport).displayedStudioRig)
                }
                verifiedStudioAction(R.string.motion_review_jump_in,StudioActionId.JUMP_REVIEW_IN)
                frame(scenario,recreated)
                scenario.onActivity { activity ->
                    assertEquals(originalTimeline.evaluate(inUs),checkNotNull(activity.studioViewport).displayedStudioRig)
                    assertEquals(saved,activity.activeDocument)
                }
                assertEquals(saved,(store.load(saved.projectId).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)

                fun open(request:ProjectOpenRequest,id:String) {
                    scenario.onActivity { it.openProject(request) }
                    val deadline=SystemClock.elapsedRealtime()+15_000
                    var loaded=false
                    while(!loaded && SystemClock.elapsedRealtime()<deadline) {
                        scenario.onActivity { loaded=it.activeDocument?.projectId==id }
                        if(!loaded) SystemClock.sleep(50)
                    }
                    assertTrue("The selected project must actually open",loaded)
                    frame(scenario,0)
                    scenario.onActivity { activity ->
                        assertEquals(checkNotNull(activity.activeDocument).scene.studioRig,
                            checkNotNull(activity.studioViewport).displayedStudioRig)
                    }
                }
                open(ProjectOpenRequest.DebugFixture(other),other)
                open(ProjectOpenRequest.Existing(saved.projectId),saved.projectId)
                scenario.onActivity { assertEquals(saved,it.activeDocument) }
            }
        } finally {
            store.delete(other).get(15,TimeUnit.SECONDS)
            originalId?.let { store.delete(it).get(15,TimeUnit.SECONDS) }
        }
    }

    @Test fun visibleMotionEditSurvivesRecreateWhenAutosaveFailsAndRetriesItsExactBytes() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store=ProjectStore.get(context)
        var id:String?=null
        val copyId="recovery-"+java.util.UUID.randomUUID()
        val cancelledId="cancelled-"+java.util.UUID.randomUUID()
        var expectedCopy:ProjectDocument?=null
        var obstruction:java.io.File?=null
        try {
            launchProject().use { scenario ->
                frame(scenario,0)
                lateinit var original:ProjectDocument
                scenario.onActivity { original=checkNotNull(it.activeDocument); id=original.projectId }
                val home=java.io.File(context.filesDir,"studio/projects/${original.projectId}")
                val primary=java.io.File(home,"project.json")
                val originalBytes=primary.readBytes()
                val backup=java.io.File(home,"project.json.bak")
                assertTrue(backup.mkdir())
                val fault=java.io.File(backup,"synthetic-disk-failure").apply { writeText("must remain") }
                obstruction=backup
                verifiedStudioAction(R.string.studio_motion,studioInspectorTabTag(R.string.studio_motion))
                verifiedStudioAction(R.string.motion_add,StudioActionId.ADD_FIRST_POSE)
                lateinit var authored:ProjectDocument
                scenario.onActivity { authored=checkNotNull(it.activeDocument) }
                assertEquals(1,authored.scene.motion?.keyframes?.size)
                assertTrue(authored.revision>original.revision)
                assertTrue(store.flush(authored.projectId).get(15,TimeUnit.SECONDS).isFailure)
                clickStudioText(R.string.project_save_failed,performClick=false,visibleTextOnly=true)
                repeat(2) {
                    scenario.recreate()
                    frame(scenario,0)
                    scenario.onActivity { assertEquals(authored,it.activeDocument) }
                    clickStudioText(R.string.project_save_failed,performClick=false,visibleTextOnly=true)
                    assertEquals("must remain",fault.readText())
                    assertArrayEquals(originalBytes,primary.readBytes())
                }
                clickStudioText(R.string.studio_export)
                clickStudioText(R.string.still_unsaved_recovery,performClick=false,visibleTextOnly=true)
                dismissStudioExport(scenario,"unsaved recreation")
                fun recovery() = verifiedStudioAction(R.string.project_recovery_copy,StudioActionId.PROJECT_RECOVERY_COPY)
                recovery()
                var closedDialog:Int?=null
                verifiedStudioWindow { touch ->
                    val window=touch.focusProjectNameWithKeyboard()
                    touch.enterProjectName(cancelledId,window)
                    closedDialog=touch.tapProjectHeaderCancelAboveKeyboard(window).windowId
                }
                assertEquals(ProjectStorage.Loaded.Missing,store.load(cancelledId).get(15,TimeUnit.SECONDS))
                awaitResumedStudioFocus(scenario,closedDialog=checkNotNull(closedDialog))
                recovery()
                verifiedStudioWindow { touch ->
                    val window=touch.focusProjectNameWithKeyboard()
                    touch.enterProjectName(copyId,window)
                    touch.tapAboveKeyboard(R.string.project_create_copy,StudioActionId.CREATE_PROJECT,window)
                    try {
                        touch.awaitVisibleLabel(StudioActionId.PROJECT_COPY_SAVED,
                            context.getString(R.string.project_copy_saved,copyId),windowId=window,requireImeGone=true)
                    } catch(failure:AssertionError) {
                        // A completed file without a foreground receipt is distinct
                        // from a confirmation that never reached the durable write.
                        throw AssertionError("${failure.message}; copyOnDisk=${java.io.File(context.filesDir,"studio/projects/$copyId/project.json").isFile}",failure)
                    }
                }
                expectedCopy=authored.fork(copyId,false)
                assertEquals(expectedCopy,(store.load(copyId).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                assertArrayEquals(originalBytes,primary.readBytes())
                assertEquals("must remain",fault.readText())
                scenario.onActivity { assertEquals(authored,it.activeDocument) }
                verifiedStudioAction(android.R.string.cancel,StudioActionId.CLOSE_PROJECTS)
                assertTrue(fault.delete() && backup.delete())
                obstruction=null
                verifiedStudioAction(R.string.project_retry,StudioActionId.RETRY_PROJECT_SAVE)
                assertEquals(authored,(store.load(authored.projectId).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                assertArrayEquals(ProjectJson.encode(authored),primary.readBytes())
                assertArrayEquals(originalBytes,backup.readBytes())
                scenario.recreate()
                frame(scenario,0)
                scenario.onActivity { assertEquals(authored,it.activeDocument) }
            }
            launchProject(copyId).use { reopened ->
                frame(reopened,0)
                reopened.onActivity { assertEquals(checkNotNull(expectedCopy),it.activeDocument) }
            }
        } finally {
            obstruction?.deleteRecursively()
            id?.let { store.delete(it).get(15,TimeUnit.SECONDS) }
            store.delete(copyId).get(15,TimeUnit.SECONDS)
            store.delete(cancelledId).get(15,TimeUnit.SECONDS)
        }
    }

    @Test fun explicitRecoveryCopyOpensFromTheRealReceiptWithoutSavingTheBlockedSource() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store=ProjectStore.get(context)
        val sourceId="blocked-handoff-"+java.util.UUID.randomUUID()
        val copyId="working-copy-"+java.util.UUID.randomUUID()
        val root=java.io.File(context.filesDir,"studio/projects")
        val primary=java.io.File(root,"$sourceId/project.json")
        val backup=java.io.File(root,"$sourceId/project.json.bak")
        val copyFile=java.io.File(root,"$copyId/project.json")
        try {
            launchProject(sourceId).use { scenario ->
                frame(scenario,0)
                val originalBytes=primary.readBytes()
                assertTrue(backup.mkdir())
                val obstacle=java.io.File(backup,"keep").apply { writeText("original still blocked") }
                verifiedStudioAction(R.string.studio_motion,studioInspectorTabTag(R.string.studio_motion))
                verifiedStudioAction(R.string.motion_add,StudioActionId.ADD_FIRST_POSE)
                lateinit var draft:ProjectDocument
                scenario.onActivity { draft=checkNotNull(it.activeDocument) }
                assertEquals(1,draft.scene.motion?.keyframes?.size)
                assertTrue(store.flush(sourceId).get(15,TimeUnit.SECONDS).isFailure)
                verifiedStudioWindow { it.awaitRecoveryLabel(context.getString(R.string.project_recovery_copy)) }
                verifiedStudioAction(R.string.project_recovery_copy,StudioActionId.PROJECT_RECOVERY_COPY)
                verifiedStudioWindow { it.enterProjectName(copyId) }
                verifiedStudioAction(R.string.project_create_copy,StudioActionId.CREATE_PROJECT)
                verifiedStudioWindow { it.awaitVisibleLabel(StudioActionId.PROJECT_COPY_SAVED,
                    context.getString(R.string.project_copy_saved,copyId)) }
                val expected=draft.fork(copyId,false)
                val exact=ProjectJson.encode(expected)
                assertArrayEquals(exact,copyFile.readBytes())
                scenario.onActivity { assertEquals(draft,it.activeDocument) }

                verifiedStudioAction(android.R.string.cancel,StudioActionId.CLOSE_PROJECTS)
                awaitResumedStudioFocus(scenario)
                verifiedStudioWindow {
                    it.awaitRecoveryLabel(context.getString(R.string.project_review_saved_copy))
                    it.assertAbsent(StudioActionId.OPEN_SAVED_COPY)
                }
                scenario.recreate()
                awaitResumedStudioFocus(scenario)
                frame(scenario,0,expected=draft)
                scenario.onActivity { assertEquals(draft,it.activeDocument) }
                assertArrayEquals(exact,copyFile.readBytes())
                assertArrayEquals(originalBytes,primary.readBytes())
                verifiedStudioAction(R.string.project_review_saved_copy,StudioActionId.PROJECT_RECOVERY_COPY)
                verifiedStudioWindow {
                    it.awaitVisibleLabel(StudioActionId.PROJECT_COPY_SAVED,
                        context.getString(R.string.project_copy_saved,copyId))
                    it.assertAbsent(StudioActionId.PROJECT_NAME)
                }
                assertArrayEquals(exact,copyFile.readBytes())
                assertArrayEquals(originalBytes,primary.readBytes())

                // A changed destination must not open or change the original. Replacing
                // the exact test fixture again allows an explicit retry of the same receipt.
                copyFile.writeBytes(ProjectJson.encode(expected.edit(screenFit="COVER")))
                verifiedStudioWindow { touch ->
                    val receipt=touch.tapInWindow(R.string.project_copy_open,StudioActionId.OPEN_SAVED_COPY)
                    touch.awaitVisibleLabel(StudioActionId.PROJECT_OPEN_ERROR,
                        context.getString(R.string.project_open_copy_changed),windowId=receipt.windowId)
                }
                scenario.onActivity { assertEquals(draft,it.activeDocument) }
                assertArrayEquals(originalBytes,primary.readBytes())
                copyFile.writeBytes(exact)
                verifiedStudioAction(R.string.project_copy_open,StudioActionId.OPEN_SAVED_COPY)
                frame(scenario,0,expected=expected)
                scenario.onActivity {
                    assertEquals(expected,it.activeDocument)
                    assertEquals(expected.scene.studioRig,it.studioViewport?.displayedStudioRig)
                    assertEquals(0L,it.activeDocument?.revision)
                }
                assertArrayEquals(originalBytes,primary.readBytes())
                assertEquals("original still blocked",obstacle.readText())
                assertArrayEquals(exact,copyFile.readBytes())
                assertTrue(store.flush(sourceId).get(15,TimeUnit.SECONDS).isFailure)
            }
        } finally {
            backup.deleteRecursively()
            store.delete(sourceId).get(15,TimeUnit.SECONDS)
            store.delete(copyId).get(15,TimeUnit.SECONDS)
        }
    }

    @Test fun customMotionCurveSurvivesDurableSaveForkAndNativeRestore() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store=ProjectStore.get(context)
        val id="motion-curve-"+java.util.UUID.randomUUID()
        val copyId="motion-curve-copy-"+java.util.UUID.randomUUID()
        try {
            val start=store.open(ProjectOpenRequest.DebugFixture(id)).get(15,TimeUnit.SECONDS)
            val base=start.document
            val rig=requireNotNull(base.scene.studioRig)
            val curve=MotionEase(.16,1.0,.30,1.0)
            val motion=com.androidmocks.model.MotionTimeline(listOf(
                com.androidmocks.model.MotionKeyframe(rig,100_000L,500_000L,MotionEase.LINEAR),
                com.androidmocks.model.MotionKeyframe(rig.roll(80.0),100_000L)))
            val authored=base.edit(scene=base.scene.copy(motion=motion))
            store.enqueueSave(start.editorSession,authored)
            store.flush(id).get(15,TimeUnit.SECONDS).getOrThrow()
            launchProject(id).use { scenario ->
                frame(scenario,0,expected=authored)
                verifiedStudioAction(R.string.studio_motion,studioInspectorTabTag(R.string.studio_motion))
                verifiedStudioAction(R.string.motion_show_precision,StudioActionId.MOTION_TIMING_OPEN)
                verifiedStudioWindow { it.replaceEditableText(StudioActionId.MOTION_CURVE,".16 NaN .30 1") }
                verifiedStudioWindow { it.assertDisabled(R.string.motion_apply_timing,StudioActionId.MOTION_TIMING_APPLY) }
                scenario.onActivity { assertEquals(authored,it.activeDocument) }
                verifiedStudioAction(android.R.string.cancel,StudioActionId.MOTION_TIMING_CANCEL)
                awaitResumedStudioFocus(scenario)
                scenario.onActivity { assertEquals(authored,it.activeDocument) }
                verifiedStudioAction(R.string.motion_show_precision,StudioActionId.MOTION_TIMING_OPEN)
                verifiedStudioWindow { it.replaceEditableText(StudioActionId.MOTION_CURVE,".16 1 .30 1") }
                verifiedStudioAction(R.string.motion_apply_timing,StudioActionId.MOTION_TIMING_APPLY)
                val edited=authored.edit(scene=authored.scene.copy(motion=com.androidmocks.model.MotionTimeline(
                    listOf(motion.keyframes.first().copy(ease=curve),motion.keyframes.last()))))
                scenario.onActivity { assertEquals(edited,it.activeDocument) }
                assertEquals(edited,(store.load(id).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                val copy=store.fork(edited,copyId,false).get(15,TimeUnit.SECONDS)
                val fresh=(store.load(copyId).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value
                assertEquals(copy,fresh)
                val restored=requireNotNull(fresh.scene.motion)
                assertEquals(curve,restored.keyframes.first().ease)
                assertEquals(edited.scene.motion!!.evaluate(350_000L),restored.evaluate(350_000L))
                assertNotEquals(motion.evaluate(350_000L),restored.evaluate(350_000L))
            }
        } finally {
            store.delete(id).get(15,TimeUnit.SECONDS)
            store.delete(copyId).get(15,TimeUnit.SECONDS)
        }
    }

    @Test fun recoveryCopyConfirmedBeforeRotationStaysReviewableWhileItsWriteIsPending() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store=ProjectStore.get(context)
        val sourceId="rotating-copy-"+java.util.UUID.randomUUID()
        val copyId="queued-copy-"+java.util.UUID.randomUUID()
        val root=java.io.File(context.filesDir,"studio/projects")
        val primary=java.io.File(root,"$sourceId/project.json")
        val backup=java.io.File(root,"$sourceId/project.json.bak")
        val copyFile=java.io.File(root,"$copyId/project.json")
        val automation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
        val portrait=android.content.res.Configuration.ORIENTATION_PORTRAIT
        val landscape=android.content.res.Configuration.ORIENTATION_LANDSCAPE
        var released=false
        try {
            assertTrue("Freeze the original display orientation",
                automation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_0))
            launchProject(sourceId).use { scenario ->
                var bodyFailure:Throwable?=null
                try {
                    frame(scenario,0)
                    scenario.onActivity { assertEquals(portrait,it.resources.configuration.orientation) }
                    val originalBytes=primary.readBytes()
                    assertTrue(backup.mkdir())
                    val obstruction=java.io.File(backup,"keep").apply { writeText("original still blocked") }
                    verifiedStudioAction(R.string.studio_motion,studioInspectorTabTag(R.string.studio_motion))
                    verifiedStudioAction(R.string.motion_add,StudioActionId.ADD_FIRST_POSE)
                    lateinit var authored:ProjectDocument
                    scenario.onActivity { authored=checkNotNull(it.activeDocument) }
                    assertEquals(1,authored.scene.motion?.keyframes?.size)
                    assertTrue(store.flush(sourceId).get(15,TimeUnit.SECONDS).isFailure)
                    verifiedStudioWindow { it.awaitRecoveryLabel(context.getString(R.string.project_recovery_copy)) }
                    verifiedStudioAction(R.string.project_recovery_copy,StudioActionId.PROJECT_RECOVERY_COPY)
                    var copyWindow=-1
                    lateinit var previousActivity:MainActivity
                    verifiedStudioWindow { touch ->
                        copyWindow=touch.focusProjectNameWithKeyboard()
                        touch.enterProjectName(copyId,copyWindow)
                    }
                    withProjectLoadBlocked(store) {
                        verifiedStudioWindow { touch ->
                            touch.tapAboveKeyboard(R.string.project_create_copy,StudioActionId.CREATE_PROJECT,copyWindow)
                            touch.assertDisabled(R.string.project_create_copy,StudioActionId.CREATE_PROJECT,
                                windowId=copyWindow,requireImeGone=true)
                            touch.assertAbsent(StudioActionId.PROJECT_COPY_SAVED)
                        }
                        assertFalse("The test must rotate before the durable fork",copyFile.exists())
                        scenario.onActivity { previousActivity=it }
                        // This test is about physical display reconfiguration, not
                        // ActivityScenario's synthetic relaunch path. The preceding
                        // failed-autosave test still verifies explicit recreation.
                        assertTrue("Rotate the display with the real fork held",
                            automation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90))
                        val deadline=SystemClock.elapsedRealtime()+5_000L
                        var recreatedInLandscape=false
                        do {
                            scenario.onActivity {
                                if(it!==previousActivity && it.resources.configuration.orientation==landscape) {
                                    assertNull("The replacement must still be waiting for actual project storage",it.activeDocument)
                                    recreatedInLandscape=true
                                }
                            }
                            if(recreatedInLandscape) break
                            SystemClock.sleep(40L)
                        } while(SystemClock.elapsedRealtime()<deadline)
                        assertTrue("Rotation must create a different Studio activity in landscape while the fork is blocked",
                            recreatedInLandscape)
                        assertFalse("The held copy cannot be published before actual rotation",copyFile.exists())
                    }
                    // Attest the rebuilt scene and durable bytes independently of
                    // whether the new Activity has received real OS input focus.
                    frame(scenario,0,expected=authored)
                    val saved=authored.fork(copyId,false)
                    assertArrayEquals(ProjectJson.encode(saved),copyFile.readBytes())
                    assertArrayEquals(originalBytes,primary.readBytes())
                    awaitResumedStudioFocus(scenario,closedDialog=copyWindow,replacedActivity=previousActivity)
                    verifiedStudioWindow {
                        it.awaitRecoveryLabel(context.getString(R.string.project_review_saved_copy))
                        it.assertAbsent(StudioActionId.OPEN_SAVED_COPY)
                    }
                    verifiedStudioAction(R.string.project_review_saved_copy,StudioActionId.PROJECT_RECOVERY_COPY)
                    verifiedStudioWindow { it.awaitVisibleLabel(StudioActionId.PROJECT_COPY_SAVED,
                        context.getString(R.string.project_copy_saved,copyId)) }
                    verifiedStudioAction(R.string.project_copy_open,StudioActionId.OPEN_SAVED_COPY)
                    frame(scenario,0,expected=saved)
                    assertArrayEquals(originalBytes,primary.readBytes())
                    assertEquals("original still blocked",obstruction.readText())
                    assertArrayEquals(ProjectJson.encode(saved),copyFile.readBytes())
                } catch(failure:Throwable) {
                    bodyFailure=failure
                    throw failure
                } finally {
                    try {
                        // Settle the real display before closing the app window:
                        // both API 36 guests leaked a deferred rotation otherwise.
                        assertTrue("Restore the original portrait display",
                            automation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_0))
                        awaitUnobscuredStudioSurface(scenario,expectedRotation=android.view.Surface.ROTATION_0)
                        assertTrue("Release the display orientation lock",
                            automation.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE))
                        released=true
                        awaitUnobscuredStudioSurface(scenario,expectedRotation=android.view.Surface.ROTATION_0)
                    } catch(restoreFailure:Throwable) {
                        val failure=bodyFailure
                        if(failure==null) throw restoreFailure
                        failure.addSuppressed(restoreFailure)
                    }
                }
            }
        } finally {
            try {
                backup.deleteRecursively()
                store.delete(sourceId).get(15,TimeUnit.SECONDS)
                store.delete(copyId).get(15,TimeUnit.SECONDS)
            } finally {
                if(!released) assertTrue("Release the display orientation lock after failure",
                    automation.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE))
            }
        }
    }

    @Test fun freshStudioTaskRestoresTheExactPausedReviewAndReturnToEditClearsIt() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store=ProjectStore.get(context)
        val id="test-motion-cold-"+java.util.UUID.randomUUID()
        fun open()=ActivityScenario.launch<MainActivity>(android.content.Intent(context,MainActivity::class.java)
            .putExtra("studio_test_project",id))
        lateinit var saved:ProjectDocument
        lateinit var initialActivity:MainActivity
        val cursor=812_345L
        try {
            open().use { scenario ->
                frame(scenario,0)
                scenario.onActivity {
                    initialActivity=it
                    it.appendMotionPreset(com.androidmocks.model.StudioMotionPreset.ORBIT_REVEAL)
                    saved=checkNotNull(it.activeDocument)
                    it.scrubMotion(cursor)
                    assertEquals(checkNotNull(saved.scene.motion).evaluate(cursor),it.studioViewport?.displayedStudioRig)
                }
            }
            assertTrue(initialActivity.isDestroyed)
            val authored=checkNotNull(saved.scene.motion)
            val pose=authored.evaluate(cursor)
            assertNotEquals(saved.scene.studioRig,pose)
            assertEquals(saved,(store.load(id).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
            val manifest=java.io.File(context.filesDir,"studio/projects/$id/project.json")
            val exactBefore=manifest.readBytes()
            assertEquals(saved,ProjectJson.decode(exactBefore))
            open().use { scenario ->
                frame(scenario,0)
                scenario.onActivity {
                    assertNotSame(initialActivity,it)
                    assertEquals(saved,it.activeDocument)
                    assertNotSame(authored,it.activeDocument?.scene?.motion)
                    assertEquals(pose,it.studioViewport?.displayedStudioRig)
                }
                verifiedStudioAction(R.string.studio_motion,studioInspectorTabTag(R.string.studio_motion))
                verifiedStudioAction(R.string.motion_play,StudioActionId.PLAYBACK,tap=false)
                scenario.onActivity { activity ->
                    assertEquals(pose,activity.studioViewport?.displayedStudioRig)
                    activity.exitMotionPreview()
                    assertEquals(saved.scene.studioRig,activity.studioViewport?.displayedStudioRig)
                }
            }
            open().use { scenario ->
                frame(scenario,0)
                scenario.onActivity {
                    assertEquals(saved,it.activeDocument)
                    assertEquals(saved.scene.studioRig,it.studioViewport?.displayedStudioRig)
                }
            }
            assertArrayEquals(exactBefore,manifest.readBytes())
            assertFalse(java.io.File(manifest.parentFile,"motion-review-v1").exists())
        } finally { store.delete(id).get(15,TimeUnit.SECONDS) }
    }

    @Test fun motionTrimCancelUndoAndRedoKeepTheReviewedStillAndOriginalInPoint() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store=ProjectStore.get(context)
        var id:String?=null
        val copyId="clip-"+java.util.UUID.randomUUID().toString()
        try {
            launchProject().use { scenario ->
                // A global UiAutomation freeze before launch did not own this
                // Activity's window: native API 36 observed 0 -> 1 while the
                // editor started and never exposed its compact Motion tab.
                scenario.onActivity {
                    it.requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
                frame(scenario,0)
                awaitUnobscuredStudioSurface(scenario)
                val inUs=230_011L
                val outUs=1_080_049L
                val reviewedUs=810_023L
                val trimUs=reviewedUs-inUs
                lateinit var original:ProjectDocument
                lateinit var timing:com.androidmocks.model.MotionTimeline
                fun viewportRig() : com.androidmocks.model.CameraRig {
                    lateinit var rig:com.androidmocks.model.CameraRig
                    scenario.onActivity { rig=checkNotNull(it.studioViewport?.displayedStudioRig) }
                    return rig
                }
                data class PoseMask(val size:com.androidmocks.model.StillSize,val pixels:BooleanArray)
                var baselineSurface:com.androidmocks.model.StillSize?=null
                fun mask():PoseMask {
                    val settled=awaitUnobscuredStudioSurface(scenario,baselineSurface)
                    if(baselineSurface==null) baselineSurface=settled
                    val expectedStill=com.androidmocks.model.StillSize.fromViewport(settled.width,settled.height,256)
                    val result=java.util.concurrent.atomic.AtomicReference<PoseMask>()
                    val signal=CountDownLatch(1)
                    scenario.onActivity { activity ->
                        assertEquals("The still oracle must keep portrait framing",
                            android.content.res.Configuration.ORIENTATION_PORTRAIT,activity.resources.configuration.orientation)
                        val view=checkNotNull(activity.studioViewport)
                        assertEquals("The actual native surface must remain at the attested geometry",
                            settled,unobscuredStudioSurface(activity))
                        assertTrue(view.captureStill(true,256) { size,rgba ->
                            result.set(PoseMask(size,BooleanArray(size.width*size.height) { pixel ->
                                (rgba.get(pixel*4+3).toInt() and 255)>128
                            }))
                            signal.countDown()
                        })
                    }
                    assertTrue("Filament still readback",signal.await(15,TimeUnit.SECONDS))
                    return checkNotNull(result.get()).also { mask ->
                        assertEquals("Read back the actual captured native buffer",expectedStill,mask.size)
                        val opaque=mask.pixels.count { it }
                        assertTrue(opaque>30 && mask.pixels.size-opaque>30)
                    }
                }
                fun difference(left:PoseMask,right:PoseMask):Int {
                    assertEquals("Compare the same viewport-derived still dimensions exactly",left.size,right.size)
                    return left.pixels.indices.count { left.pixels[it]!=right.pixels[it] }
                }
                scenario.onActivity { studio ->
                    id=checkNotNull(studio.activeDocument).projectId
                    studio.addMotionPose()
                    studio.selectComposition(StudioComposition.SIDE)
                    studio.addMotionPose()
                    studio.selectMotionPose(0)
                    studio.updateMotionSegment(100_000L,1_200_000L,MotionEase.LINEAR)
                    studio.selectMotionPose(1)
                    studio.updateMotionSegment(900_000L,0L,MotionEase.LINEAR)
                    original=checkNotNull(studio.activeDocument)
                    timing=checkNotNull(original.scene.motion)
                }
                verifiedStudioAction(R.string.studio_motion,studioInspectorTabTag(R.string.studio_motion))
                verifiedStudioWindow { it.awaitVisibleLabel(StudioActionId.DISPLAYED_PLAYHEAD,
                    context.getString(R.string.motion_time,com.androidmocks.model.MotionSeconds.format(0),
                        com.androidmocks.model.MotionSeconds.format(timing.durationUs))) }
                // Real compact touches prove Range, Trim and Save copy are not hidden in the scroll body.
                verifiedStudioAction(R.string.motion_review_range_action,StudioActionId.EDIT_REVIEW_RANGE)
                verifiedStudioWindow { it.awaitVisibleLabel("motion_review_range_title",
                    context.getString(R.string.motion_review_set_range)) }
                verifiedStudioAction(android.R.string.cancel,StudioActionId.CANCEL_REVIEW_RANGE)
                scenario.onActivity { studio ->
                    assertSame(original,studio.activeDocument)
                    studio.setMotionReviewRange(timing,inUs,outUs)
                    studio.scrubMotion(reviewedUs)
                }
                assertEquals(timing.evaluate(reviewedUs),viewportRig())
                val originalMask=mask()
                // The copy has its own confirmation. Cancel writes nothing, and a successful
                // copy preserves this original while giving the new project the exact in camera.
                verifiedStudioAction(R.string.motion_review_copy_action,StudioActionId.OPEN_COPY_RANGE)
                clickStudioText(R.string.motion_copy_review,performClick=false,visibleTextOnly=true,fresh=true)
                verifiedStudioWindow { touch ->
                    val window=touch.focusProjectNameWithKeyboard()
                    touch.enterProjectName("invalid copy name")
                    touch.assertDisabledAboveKeyboard(R.string.project_create_copy,StudioActionId.CREATE_PROJECT,window)
                    touch.enterProjectName(copyId)
                    touch.tapProjectHeaderCancelAboveKeyboard(window)
                }
                assertEquals(ProjectStorage.Loaded.Missing,store.load(copyId).get(15,TimeUnit.SECONDS))
                verifiedStudioWindow { it.awaitVisibleLabel(StudioActionId.DISPLAYED_PLAYHEAD,
                    context.getString(R.string.motion_time,com.androidmocks.model.MotionSeconds.format(reviewedUs),
                        com.androidmocks.model.MotionSeconds.format(timing.durationUs))) }
                scenario.onActivity { assertSame(original,it.activeDocument) }
                verifiedStudioAction(R.string.motion_review_copy_action,StudioActionId.OPEN_COPY_RANGE)
                verifiedStudioWindow { touch ->
                    val reopenedWindow=touch.focusProjectNameWithKeyboard()
                    touch.enterProjectName(copyId)
                    touch.tapAboveKeyboard(R.string.project_create_copy,StudioActionId.CREATE_PROJECT,reopenedWindow)
                    touch.awaitVisibleLabel(StudioActionId.PROJECT_COPY_SAVED,
                        context.getString(R.string.project_copy_saved,copyId),windowId=reopenedWindow)
                }
                val copied=(store.load(copyId).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value
                assertEquals(timing.evaluate(inUs),copied.scene.studioRig)
                assertEquals(0L,copied.revision)
                assertEquals(0,copied.motionIndex)
                assertEquals(outUs-inUs,copied.scene.motion?.durationUs)
                assertEquals(original,(store.load(original.projectId).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                verifiedStudioAction(android.R.string.cancel,StudioActionId.CLOSE_PROJECTS)
                scenario.onActivity { assertSame(original,it.activeDocument) }
                assertEquals(timing.evaluate(reviewedUs),viewportRig())
                verifiedStudioAction(R.string.motion_review_trim_action,StudioActionId.OPEN_TRIM)
                verifiedStudioAction(android.R.string.cancel,StudioActionId.CANCEL_TRIM)
                scenario.onActivity { assertSame("Cancel must not create a revision",original,it.activeDocument) }
                assertEquals(timing.evaluate(reviewedUs),viewportRig())

                verifiedStudioAction(R.string.motion_review_trim_action,StudioActionId.OPEN_TRIM)
                verifiedStudioAction(R.string.motion_trim_apply,StudioActionId.CONFIRM_TRIM)
                lateinit var trimmed:ProjectDocument
                scenario.onActivity { trimmed=checkNotNull(it.activeDocument) }
                val clip=checkNotNull(trimmed.scene.motion)
                assertEquals(original.revision+1,trimmed.revision)
                assertEquals(outUs-inUs,clip.durationUs)
                assertEquals(0,trimmed.motionIndex)
                assertEquals(original.scene.copy(motion=clip),trimmed.scene)
                assertEquals(clip.evaluate(trimUs),viewportRig())
                val trimmedMask=mask()

                store.flush(trimmed.projectId).get(15,TimeUnit.SECONDS).getOrThrow()
                scenario.recreate()
                frame(scenario,0)
                scenario.onActivity { assertEquals(trimmed,it.activeDocument) }
                assertEquals(clip.evaluate(trimUs),viewportRig())
                verifiedStudioAction(R.string.studio_undo,StudioActionId.UNDO_SCENE)
                lateinit var undone:ProjectDocument
                scenario.onActivity { studio ->
                    undone=checkNotNull(studio.activeDocument)
                    assertEquals(trimmed.revision+1,undone.revision)
                    assertEquals(original.scene,undone.scene)
                    assertEquals(1,undone.motionIndex)
                }
                assertEquals(timing.evaluate(reviewedUs),viewportRig())
                verifiedStudioAction(R.string.studio_lighting,studioInspectorTabTag(R.string.studio_lighting))
                verifiedStudioAction(R.string.studio_motion,studioInspectorTabTag(R.string.studio_motion))
                verifiedStudioAction(R.string.motion_review_jump_in,StudioActionId.JUMP_REVIEW_IN)
                assertEquals("Undo must restore the actual custom In action, not only the clip length",
                    timing.evaluate(inUs),viewportRig())
                val inMask=mask()
                val distinct=difference(originalMask,inMask)
                assertTrue("The reviewed still and in-point must be distinguishable: $distinct",distinct>80)
                assertTrue("Trim still must match the reviewed pose",difference(trimmedMask,originalMask)<=distinct/8)
                store.flush(undone.projectId).get(15,TimeUnit.SECONDS).getOrThrow()
                scenario.recreate()
                frame(scenario,0)
                scenario.onActivity { assertEquals(undone,it.activeDocument) }
                assertEquals("The recreated original must still be paused at its chosen In",timing.evaluate(inUs),viewportRig())
                verifiedStudioAction(R.string.studio_redo,StudioActionId.REDO_SCENE)
                lateinit var redone:ProjectDocument
                scenario.onActivity {
                    redone=checkNotNull(it.activeDocument)
                    assertEquals(undone.revision+1,redone.revision)
                    assertEquals(trimmed.scene,redone.scene)
                    assertEquals(0,redone.motionIndex)
                }
                assertEquals(clip.evaluate(trimUs),viewportRig())
                assertTrue("Redo must render the same trimmed preview, even after Jump to In",
                    difference(mask(),originalMask)<=distinct/8)
                assertEquals(redone,(store.load(redone.projectId).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value)
                scenario.onActivity { it.openProject(ProjectOpenRequest.Existing(copyId)) }
                // The old project's surface stays visible while disk/media loads; a valid
                // render from that surface is not proof the new copy has actually opened.
                frame(scenario,0,expected=copied)
                scenario.onActivity {
                    val reopened=checkNotNull(it.activeDocument)
                    assertEquals(copied,reopened)
                    it.undo()
                    it.redo()
                    assertSame("A copy must not inherit source undo or redo",reopened,it.activeDocument)
                }
                assertEquals(timing.evaluate(inUs),viewportRig())
                assertTrue("Reopening the copy must render the exact in-point, not the original edit camera",
                    difference(mask(),inMask)<=distinct/8)
            }
        } finally {
            store.delete(copyId).get(15,TimeUnit.SECONDS)
            id?.let { store.delete(it).get(15,TimeUnit.SECONDS) }
        }
    }

    @Test fun pausedMotionLookEditsAndHistoryKeepTheExactExportedPose() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store=ProjectStore.get(context)
        var id:String?=null
        try {
            launchProject().use { scenario ->
                frame(scenario,0)
                lateinit var original:ProjectDocument
                val reviewUs=300_003L
                scenario.onActivity { studio ->
                    id=checkNotNull(studio.activeDocument).projectId
                    studio.addMotionPose()
                    studio.selectComposition(StudioComposition.SIDE)
                    studio.addMotionPose()
                    studio.selectMotionPose(0)
                    studio.updateMotionSegment(100_000L,1_000_000L,MotionEase.LINEAR)
                    studio.selectMotionPose(1)
                    studio.updateMotionSegment(1_500_000L,0L,MotionEase.LINEAR)
                    original=checkNotNull(studio.activeDocument)
                }
                val timeline=checkNotNull(original.scene.motion)
                val sampled=timeline.evaluate(reviewUs)
                assertNotEquals(original.scene.studioRig,sampled)
                fun mask():BooleanArray {
                    val result=java.util.concurrent.atomic.AtomicReference<BooleanArray>()
                    val captured=CountDownLatch(1)
                    scenario.onActivity {
                        val view=checkNotNull(it.studioViewport)
                        assertTrue(view.captureStill(true,256) { size,rgba ->
                            result.set(BooleanArray(size.width*size.height) { pixel -> (rgba.get(pixel*4+3).toInt() and 255)>128 })
                            captured.countDown()
                        })
                    }
                    assertTrue("Real Filament still readback",captured.await(15,TimeUnit.SECONDS))
                    return checkNotNull(result.get()).also { pixels ->
                        val opaque=pixels.count { it }
                        assertTrue("Geometry and transparent margin must both be present",opaque>30 && pixels.size-opaque>30)
                    }
                }
                fun delta(left:BooleanArray,right:BooleanArray):Int {
                    assertEquals(left.size,right.size)
                    return left.indices.count { left[it]!=right[it] }
                }
                val editMask=mask()
                scenario.onActivity { it.scrubMotion(reviewUs) }
                val reviewedMask=mask()
                val separation=delta(editMask,reviewedMask)
                assertTrue("Pick a review with visibly different silhouette from the editable camera",separation>80)

                verifiedStudioAction(R.string.studio_lighting,studioInspectorTabTag(R.string.studio_lighting))
                verifiedStudioAction(R.string.studio_look_paper,studioLookTag(StudioLookPreset.PAPER))
                lateinit var saved:ProjectDocument
                scenario.onActivity { studio ->
                    val paper=checkNotNull(studio.activeDocument)
                    assertEquals(StudioLookPreset.PAPER,StudioLookPreset.forScene(paper.scene))
                    assertSame(timeline,paper.scene.motion)
                    assertEquals(original.scene.studioRig,paper.scene.studioRig)
                    assertEquals(original.motionIndex,paper.motionIndex)
                    assertEquals(sampled,studio.studioViewport?.displayedStudioRig)
                    studio.undo()
                    assertEquals(original.scene,studio.activeDocument?.scene)
                    assertEquals(sampled,studio.studioViewport?.displayedStudioRig)
                    studio.redo()
                    saved=checkNotNull(studio.activeDocument)
                    assertEquals(paper.scene,saved.scene)
                    assertEquals(sampled,studio.studioViewport?.displayedStudioRig)
                }
                val finalMask=mask()
                assertTrue("Still capture must not use the old editable camera after Look + Undo/Redo",
                    delta(finalMask,reviewedMask)<=separation/8 && delta(finalMask,editMask)>separation*3/4)
                assertTrue(saved.stillExport.transparent)
                verifiedStudioAction(R.string.studio_background,studioInspectorTabTag(R.string.studio_background))
                verifiedStudioAction(R.string.studio_charcoal,studioBackdropTag(com.androidmocks.model.StudioBackground.CHARCOAL))
                lateinit var opaque:ProjectDocument
                scenario.onActivity { studio ->
                    opaque=checkNotNull(studio.activeDocument)
                    assertEquals("One tap must apply the backdrop and opacity in one project revision",saved.revision+1,opaque.revision)
                    assertEquals(com.androidmocks.model.StudioBackground.CHARCOAL,opaque.scene.background)
                    assertEquals(saved.stillExport.copy(transparent=false),opaque.stillExport)
                    assertSame(timeline,opaque.scene.motion)
                    assertEquals(sampled,studio.studioViewport?.displayedStudioRig)
                    studio.undo()
                    assertEquals("One Undo must restore the previous backdrop AND transparent output",saved.scene,studio.activeDocument?.scene)
                    assertEquals(sampled,studio.studioViewport?.displayedStudioRig)
                }
                val transparentAgain=mask()
                assertTrue("Undo must restore a transparent still at the reviewed pose",
                    delta(transparentAgain,reviewedMask)<=separation/8)
                scenario.onActivity { studio ->
                    studio.redo()
                    assertEquals(opaque.scene,studio.activeDocument?.scene)
                    assertEquals(sampled,studio.studioViewport?.displayedStudioRig)
                    opaque=checkNotNull(studio.activeDocument)
                    // Explicitly selecting a camera must exit review even when it is already the editable camera.
                    studio.selectComposition(StudioComposition.SIDE)
                    assertEquals(original.scene.studioRig,studio.studioViewport?.displayedStudioRig)
                    assertEquals(opaque,studio.activeDocument)
                }
                val reopened=store.load(opaque.projectId).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found
                assertEquals(opaque,reopened.value)
            }
        } finally { id?.let { store.delete(it).get(15,TimeUnit.SECONDS) } }
    }

    @Test fun screenCropAndStillFramingUndoTogetherWithoutLosingThePausedPose() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store=ProjectStore.get(context)
        var project:String?=null
        try {
            launchProject().use { scenario ->
                frame(scenario,0)
                scenario.onActivity { project=checkNotNull(it.activeDocument).projectId }
                val bitmap=Bitmap.createBitmap(160,800,Bitmap.Config.ARGB_8888)
                val encoded=try {
                    val canvas=android.graphics.Canvas(bitmap)
                    val paint=android.graphics.Paint()
                    for((index,color) in listOf(Color.RED,Color.GREEN,Color.BLUE).withIndex()) {
                        paint.color=color
                        canvas.drawRect(0f,index*800f/3,160f,(index+1)*800f/3,paint)
                    }
                    java.io.ByteArrayOutputStream().use { out ->
                        check(bitmap.compress(Bitmap.CompressFormat.PNG,100,out))
                        out.toByteArray()
                    }
                } finally { bitmap.recycle() }
                val photo=store.importPhotoStream { encoded.inputStream() }.get(15,TimeUnit.SECONDS)
                var adopted=false
                lateinit var motion:com.androidmocks.model.MotionTimeline
                val time=733_333L
                try {
                    scenario.onActivity {
                        adopted=true
                        it.acceptImported(photo)
                        it.appendMotionPreset(com.androidmocks.model.StudioMotionPreset.ORBIT_REVEAL)
                        motion=checkNotNull(it.activeDocument?.scene?.motion)
                        it.scrubMotion(time)
                        it.changeFit(ScreenFit.COVER_START)
                        assertEquals(motion.evaluate(time),it.studioViewport?.displayedStudioRig)
                    }
                } finally { if(!adopted) store.release(photo) }
                val original=photo.media
                val default=StillExportRecipe()
                val recipe=StillExportRecipe(com.androidmocks.model.StillAspect.SQUARE,1080,StillFormat.PNG,true)
                fun stillColors():Pair<Int,Int> {
                    val deadline=SystemClock.elapsedRealtime()+15_000
                    var ready=false
                    do {
                        scenario.onActivity { a ->
                            val view=checkNotNull(a.studioViewport)
                            ready=!view.screenPreparationPending && !view.screenPreparationFailed
                        }
                        if(!ready) SystemClock.sleep(20)
                    } while(!ready && SystemClock.elapsedRealtime()<deadline)
                    assertTrue("The latest original-screen texture must be ready",ready)
                    val result=java.util.concurrent.atomic.AtomicReference<Pair<Int,Int>>()
                    val done=CountDownLatch(1)
                    scenario.onActivity { a ->
                        val view=checkNotNull(a.studioViewport)
                        assertTrue(view.captureStill(true,320) { size,rgba ->
                            val row=IntArray(size.width)
                            var red=0
                            var blue=0
                            for(y in 0 until size.height) {
                                com.androidmocks.model.StillPixels.rowToStraightArgb(rgba,size,y,row)
                                for(pixel in row) {
                                    val r=Color.red(pixel); val g=Color.green(pixel); val b=Color.blue(pixel)
                                    if(r>=160 && r>=g+70 && r>=b+70) red++
                                    if(b>=160 && b>=g+70 && b>=r+70) blue++
                                }
                            }
                            result.set(red to blue)
                            done.countDown()
                        })
                    }
                    assertTrue("Filament still readback",done.await(12,TimeUnit.SECONDS))
                    return checkNotNull(result.get())
                }
                scenario.onActivity {
                    it.changeStillExport(recipe)
                    it.changeFit(ScreenFit.COVER_END)
                    assertEquals(recipe,it.activeDocument?.stillExport)
                    assertEquals(ScreenFit.COVER_END.name,it.activeDocument?.screenFit)
                    assertEquals(motion.evaluate(time),it.studioViewport?.displayedStudioRig)
                }
                val end=stillColors()
                scenario.onActivity {
                    it.undo()
                    assertEquals(ScreenFit.COVER_START.name,it.activeDocument?.screenFit)
                    assertEquals(recipe,it.activeDocument?.stillExport)
                    assertEquals(motion.evaluate(time),it.studioViewport?.displayedStudioRig)
                }
                val start=stillColors()
                assertTrue("The chosen original edge must change exported pixels: $start vs $end",
                    start.first>start.second+50 && end.second>end.first+50)
                lateinit var saved:ProjectDocument
                scenario.onActivity {
                    it.undo()
                    assertEquals(default,it.activeDocument?.stillExport)
                    assertEquals(ScreenFit.COVER_START.name,it.activeDocument?.screenFit)
                    it.redo(); it.redo()
                    saved=checkNotNull(it.activeDocument)
                    assertEquals(recipe,saved.stillExport)
                    assertEquals(ScreenFit.COVER_END.name,saved.screenFit)
                    assertEquals(original,saved.screenMedia)
                    assertEquals(motion,saved.scene.motion)
                    assertEquals(motion.evaluate(time),it.studioViewport?.displayedStudioRig)
                }
                val committed=store.load(saved.projectId).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found
                assertEquals(saved,committed.value)
            }
        } finally { project?.let { store.delete(it).get(15,TimeUnit.SECONDS) } }
    }

    @Test fun opticalFocusKeepsTransparentReadbackAndRetainedEngine() {
        launchProject().use { scenario ->
            val before = frame(scenario,0)
            scenario.onActivity {
                it.selectComposition(com.androidmocks.model.StudioComposition.HERO)
                it.selectFocus(com.androidmocks.model.StudioFocus.PORTRAIT)
            }
            fun capture(transparent: Boolean, format: StillFormat = StillFormat.PNG): Bitmap {
                val latch = CountDownLatch(1)
                val result = java.util.concurrent.atomic.AtomicReference<ByteArray>()
                scenario.onActivity { activity ->
                    assertTrue(requireNotNull(activity.studioViewport).captureStill(transparent,256) { size,rgba ->
                        try { result.set(StillPng.encode(size,rgba,format)) }
                        finally { latch.countDown() }
                    })
                }
                assertTrue("Optical $format readback timed out",latch.await(20,TimeUnit.SECONDS))
                val bytes=requireNotNull(result.get())
                if(format==StillFormat.JPEG) {
                    assertTrue(bytes.size>4)
                    assertEquals(255,bytes[0].toInt() and 255)
                    assertEquals(216,bytes[1].toInt() and 255)
                    val folder=java.io.File(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"studio-visual").apply { mkdirs() }
                    java.io.File(folder,"phone-opaque-focus.jpg").writeBytes(bytes)
                }
                return requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size))
            }
            val sharp=capture(true)
            try {
                for(x in listOf(2,sharp.width-3)) for(y in listOf(2,sharp.height-3))
                    assertEquals("Transparent corner",0,Color.alpha(sharp.getPixel(x,y)))
                val pixels=IntArray(sharp.width*sharp.height)
                sharp.getPixels(pixels,0,sharp.width,0,0,sharp.width,sharp.height)
                assertTrue(pixels.count { Color.alpha(it)>128 } > 30)
            } finally { sharp.recycle() }
            val opaque=capture(false)
            val opaqueWidth=opaque.width
            val opaqueHeight=opaque.height
            try {
                for(x in listOf(2,opaque.width-3)) for(y in listOf(2,opaque.height-3))
                    assertEquals("Opaque corner",255,Color.alpha(opaque.getPixel(x,y)))
                val pixels=IntArray(opaque.width*opaque.height)
                opaque.getPixels(pixels,0,opaque.width,0,0,opaque.width,opaque.height)
                assertTrue("Opaque output must contain visible variation",pixels.toSet().size>30)
            } finally { opaque.recycle() }
            val jpeg=capture(false,StillFormat.JPEG)
            try {
                assertEquals(opaqueWidth,jpeg.width)
                assertEquals(opaqueHeight,jpeg.height)
                val pixels=IntArray(jpeg.width*jpeg.height)
                jpeg.getPixels(pixels,0,jpeg.width,0,0,jpeg.width,jpeg.height)
                assertTrue("JPEG must be opaque",pixels.all { Color.alpha(it)==255 })
                assertTrue("JPEG must retain visible geometry",pixels.toSet().size>30)
            } finally { jpeg.recycle() }
            scenario.onActivity {
                it.selectFocus(com.androidmocks.model.StudioFocus.OFF)
                it.resetCamera()
            }
            frame(scenario,before)
            scenario.onActivity { assertEquals(1,requireNotNull(it.studioViewport).engineOpenCount) }
        }
    }

    private fun captureStudioEvidence(name: String) {
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        val bitmap=requireNotNull(instrumentation.uiAutomation.takeScreenshot()) { "Studio screenshot unavailable" }
        try {
            val folder=java.io.File(instrumentation.targetContext.cacheDir,"studio-visual").apply { mkdirs() }
            java.io.File(folder,name).outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        } finally { bitmap.recycle() }
    }

    /** PixelCopy proves a producer frame, not that SurfaceFlinger has presented it
     * in the rotated window. Retain the first compositor screenshot, then require
     * two consecutive visible marker frames inside the actual viewport bounds.
     */
    private fun captureLandscapeEvidence(scenario: ActivityScenario<MainActivity>) {
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val folder=java.io.File(instrumentation.targetContext.cacheDir,"studio-visual").apply { mkdirs() }
        val start=SystemClock.elapsedRealtime()
        val deadline=start+8_000L
        var attempt=0
        var consecutive=0
        val trace=java.io.File(folder,"landscape-presentation.txt")
        while(SystemClock.elapsedRealtime()<deadline) {
            instrumentation.waitForIdleSync()
            val bounds=studioBounds(scenario)
            val bitmap=instrumentation.uiAutomation.takeScreenshot()
            attempt++
            if(bitmap==null) {
                trace.appendText("elapsed=${SystemClock.elapsedRealtime()-start} attempt=$attempt screenshot=null\n")
                consecutive=0
                SystemClock.sleep(150)
                continue
            }
            try {
                fun save(name: String) {
                    java.io.File(folder,name).outputStream().use {
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
                    }
                }
                if(!java.io.File(folder,"landscape-first.png").exists()) save("landscape-first.png")
                val x=bounds[0]; val y=bounds[1]; val width=bounds[2]; val height=bounds[3]
                val groups=IntArray(4)
                val inside=bitmap.width>bitmap.height && x>=0 && y>=0 && width>0 && height>0 &&
                    x.toLong()+width<=bitmap.width && y.toLong()+height<=bitmap.height
                if(inside) {
                    val sample=Bitmap.createBitmap(bitmap,x,y,width,height)
                    try {
                        val scaled=Bitmap.createScaledBitmap(sample,256,256,false)
                        try {
                            val pixels=IntArray(256*256)
                            scaled.getPixels(pixels,0,256,0,0,256,256)
                            for(p in pixels) {
                                val r=Color.red(p); val g=Color.green(p); val b=Color.blue(p)
                                when {
                                    r>60 && 100*r>135*g && 100*r>135*b -> groups[0]++
                                    g>60 && 100*g>135*r && 100*g>135*b -> groups[1]++
                                    b>60 && 100*b>135*r && 100*b>135*g -> groups[2]++
                                    minOf(r,g)>80 && 100*minOf(r,g)>145*b && 100*maxOf(r,g)<145*minOf(r,g) -> groups[3]++
                                }
                            }
                        } finally { if(scaled!==sample) scaled.recycle() }
                    } finally { if(sample!==bitmap) sample.recycle() }
                }
                val visible=inside && groups.all { it>30 }
                consecutive=if(visible) consecutive+1 else 0
                trace.appendText("elapsed=${SystemClock.elapsedRealtime()-start} attempt=$attempt bounds=$bounds groups=${groups.toList()} consecutive=$consecutive\n")
                if(consecutive>=2) {
                    save("tablet-landscape.png")
                    return
                }
                if(!visible && !java.io.File(folder,"landscape-first-invalid.png").exists())
                    save("landscape-first-invalid.png")
            } finally { bitmap.recycle() }
            SystemClock.sleep(150)
        }
        throw AssertionError("Landscape compositor did not present two visible fixture frames within 8s: ${trace.readText()}")
    }

    private fun captureTurntable(scenario: ActivityScenario<MainActivity>, name: String) {
        val output=java.util.concurrent.atomic.AtomicReference<ByteArray>()
        val latch=CountDownLatch(1)
        scenario.onActivity { activity ->
            assertTrue(requireNotNull(activity.studioViewport).captureStill(true,768) { size,rgba ->
                try { output.set(StillPng.encode(size,rgba)) }
                finally { latch.countDown() }
            })
        }
        assertTrue("Turntable readback timed out",latch.await(20,TimeUnit.SECONDS))
        val bytes=requireNotNull(output.get())
        val image=requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size))
        try {
            val pixels=IntArray(image.width*image.height)
            image.getPixels(pixels,0,image.width,0,0,image.width,image.height)
            assertTrue(pixels.count { Color.alpha(it)==255 }>100)
            assertTrue(pixels.count { Color.alpha(it)==0 }>100)
            assertTrue(pixels.toSet().size>30)
        } finally { image.recycle() }
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        java.io.File(java.io.File(context.cacheDir,"studio-visual").apply { mkdirs() },name).writeBytes(bytes)
    }

    private fun verifiedStudioAction(id:Int,tag:String,tap:Boolean=true) =
        verifiedStudioWindow { action ->
            if(tap) {
                action.tap(id,tag)
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            } else action.assertActionable(id,tag)
        }

    /** A restored surface is not input ownership. For the two recovery
     * boundaries, observe the owned Activity and its native window together. */
    private fun awaitResumedStudioFocus(scenario:ActivityScenario<MainActivity>,
        closedDialog:Int?=null,replacedActivity:MainActivity?=null) {
        val strict=closedDialog!=null || replacedActivity!=null
        verifiedStudioWindow { touch ->
            val deadline=SystemClock.elapsedRealtime()+5_000L
            var viewWitness="not sampled"
            do {
                var ready=false
                scenario.onActivity { activity ->
                    val isReplacement=replacedActivity==null || activity!==replacedActivity
                    val decor=activity.window.decorView
                    val attached=decor.isAttachedToWindow
                    val shown=decor.isShown
                    val focused=activity.hasWindowFocus()
                    ready=!activity.isDestroyed && !activity.isFinishing && isReplacement && focused &&
                        (!strict || attached && shown)
                    viewWitness="replacement=$isReplacement attached=$attached shown=$shown focus=$focused"
                }
                if(ready && (!strict || touch.studioEditorWindowReady(closedDialog))) return@verifiedStudioWindow
                SystemClock.sleep(40L)
            } while(SystemClock.elapsedRealtime()<deadline)
            val boundary=if(replacedActivity!=null) "recreate" else if(closedDialog!=null) "cancel" else "handoff"
            fail("Studio input handoff did not complete: boundary=$boundary state=${scenario.state} " +
                "activity{$viewWitness} ${touch.recoveryWindowWitness(closedDialog)}")
        }
    }

    private fun unobscuredStudioSurface(activity:MainActivity):com.androidmocks.model.StillSize? {
        val decor=activity.window.decorView
        val view=activity.studioViewport ?: return null
        val bounds=view.holder.surfaceFrame
        val visible=android.graphics.Rect()
        if(!activity.hasWindowFocus() || !decor.isAttachedToWindow || decor.height<=decor.width ||
            activity.resources.configuration.orientation!=android.content.res.Configuration.ORIENTATION_PORTRAIT ||
            view.rootView!==decor || !view.isAttachedToWindow || !view.isShown || !view.holder.surface.isValid ||
            !view.surfaceBound || view.screenPreparationPending || view.screenPreparationFailed ||
            view.redrawPending || view.submittedFrameCount<=0L || !view.getGlobalVisibleRect(visible) ||
            bounds.width()<=0 || bounds.height()<=0 || bounds.width()!=view.width || bounds.height()!=view.height ||
            visible.width()!=view.width || visible.height()!=view.height) return null
        return com.androidmocks.model.StillSize(bounds.width(),bounds.height())
    }

    /** The mask oracle compares the same real viewport, not two cropped or
     * rescaled screenshots. Wait for the actual renderer, window and IME. */
    private fun awaitUnobscuredStudioSurface(scenario:ActivityScenario<MainActivity>,
        expected:com.androidmocks.model.StillSize?=null,expectedRotation:Int?=null):com.androidmocks.model.StillSize {
        var settled:com.androidmocks.model.StillSize?=null
        var previous:com.androidmocks.model.StillSize?=null
        var last="no attached SurfaceView"
        verifiedStudioWindow { touch ->
            val deadline=SystemClock.elapsedRealtime()+10_000L
            do {
                var size:com.androidmocks.model.StillSize?=null
                scenario.onActivity { activity ->
                    val rotation=activity.window.decorView.display?.rotation
                    size=unobscuredStudioSurface(activity).takeIf { expectedRotation==null || rotation==expectedRotation }
                    val decor=activity.window.decorView
                    last="window=${decor.width}x${decor.height} focus=${activity.hasWindowFocus()} rotation=$rotation " +
                        (activity.studioViewport?.presentationState() ?: "no viewport")
                }
                val owned=if(size!=null) touch.studioEditorWindowReady(null) else false
                if(owned && size==previous && (expected==null || size==expected)) {
                    settled=size
                    return@verifiedStudioWindow
                }
                previous=size.takeIf { owned }
                SystemClock.sleep(40L)
            } while(SystemClock.elapsedRealtime()<deadline)
            fail("No settled foreground portrait SurfaceView; expected=$expected last={$last}")
        }
        return checkNotNull(settled)
    }

    private fun verifiedStudioWindow(block:(VerifiedStudioTouch)->Unit) {
        val instrument=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val ui=instrument.uiAutomation
        val service=requireNotNull(ui.serviceInfo)
        val oldFlags=service.flags
        service.flags=oldFlags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
            android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        ui.serviceInfo=service
        try {
            block(VerifiedStudioTouch(ui,instrument.targetContext))
        } finally {
            service.flags=oldFlags
            ui.serviceInfo=service
        }
    }

    /** Real accessibility actions against Compose virtual nodes, not direct calls to editor state.
     * Android's provider text-search shortcut need not enumerate all virtual descendants.
     * Walk the current application window explicitly, keeping touch size and action assertions.
     */
    private fun clickStudioText(labelId: Int, performClick: Boolean=true, visibleTextOnly: Boolean=false,
        scrollInspector: Boolean=false,fresh:Boolean=false) {
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val automation=instrumentation.uiAutomation
        val label=instrumentation.targetContext.getString(labelId)
        val tabIds=listOf(R.string.studio_device,R.string.studio_camera,R.string.studio_lighting,
            R.string.studio_background,R.string.studio_motion)
        val tabLabels=tabIds.map(instrumentation.targetContext::getString)
        val targetTab=tabIds.indexOf(labelId)
        var scrolls=0
        var inspectorScrolls=0
        var inspectorForward=true
        var revealAttempts=0
        var lastScrollAt=0L
        val packageName=instrumentation.targetContext.packageName
        val service=requireNotNull(automation.serviceInfo)
        val previousFlags=service.flags
        service.flags=previousFlags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        if(fresh) service.flags=service.flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        automation.serviceInfo=service
        val seen=linkedSetOf<String>()
        try {
            val deadline=SystemClock.elapsedRealtime()+(if(scrollInspector) 14_000L else 8_000L)
            var refreshedAt=Long.MIN_VALUE
            while(SystemClock.elapsedRealtime()<deadline) {
                val now=SystemClock.elapsedRealtime()
                if(fresh && android.os.Build.VERSION.SDK_INT>=33 &&
                    (refreshedAt==Long.MIN_VALUE || now-refreshedAt>=400L)) {
                    automation.clearCache()
                    refreshedAt=now
                }
                val active=automation.rootInActiveWindow
                val root=active?.takeIf { it.packageName?.toString()==packageName }
                    ?: automation.windows.sortedByDescending { it.isActive || it.isFocused }
                        .asSequence().mapNotNull { it.root }
                        .firstOrNull { it.packageName?.toString()==packageName }
                val queue=java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
                root?.let(queue::add)
                var visited=0
                var strip:android.view.accessibility.AccessibilityNodeInfo?=null
                var inspector:android.view.accessibility.AccessibilityNodeInfo?=null
                var requestedReveal=false
                val visibleTabs=mutableSetOf<Int>()
                while(queue.isNotEmpty() && visited++<512) {
                    val node=queue.removeFirst()
                    val name=node.text?.toString()
                    val description=node.contentDescription?.toString()
                    if (node.viewIdResourceName==STUDIO_INSPECTOR_TAB_STRIP && node.isVisibleToUser) strip=node
                    if (node.viewIdResourceName==STUDIO_INSPECTOR_CONTENT && node.isVisibleToUser) inspector=node
                    if (targetTab>=0 && node.isVisibleToUser) {
                        val index=tabLabels.indexOf(description ?: name)
                        if(index>=0) visibleTabs.add(index)
                    }
                    if(seen.size<40 && (name!=null || description!=null)) {
                        seen.add("${name ?: ""}/${description ?: ""} visible=${node.isVisibleToUser} clickable=${node.isClickable}")
                    }
                    if(name==label || description==label) {
                        if (visibleTextOnly && node.isVisibleToUser) return
                        var item:android.view.accessibility.AccessibilityNodeInfo?=node
                        repeat(4) {
                            val candidate=item ?: return@repeat
                            if(candidate.isClickable && candidate.isEnabled && candidate.isVisibleToUser) {
                                val bounds=android.graphics.Rect()
                                candidate.getBoundsInScreen(bounds)
                                val density=instrumentation.targetContext.resources.displayMetrics.density
                                // Modal and scroll transitions can expose only a few pixels
                                // of an otherwise valid target. Never click or pass a clipped
                                // target: re-query after requesting that it be fully visible.
                                val minimum=(48*density).toInt()-1
                                if(bounds.height()<minimum || bounds.width()<minimum) {
                                    if(seen.size<40) seen.add("$label clipped: ${bounds.width()}x${bounds.height()} px; required $minimum")
                                    if(performClick && !requestedReveal && revealAttempts<2) {
                                        revealAttempts++
                                        requestedReveal=candidate.performAction(
                                            android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                                    }
                                    return@repeat
                                }
                                assertTrue("$label touch target: ${bounds.width()}x${bounds.height()} px",bounds.height()>=minimum && bounds.width()>=minimum)
                                if(!performClick) return
                                if(candidate.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)) {
                                    instrumentation.waitForIdleSync()
                                    return
                                }
                            } else if(performClick && !requestedReveal && revealAttempts<2) {
                                revealAttempts++
                                requestedReveal=candidate.performAction(
                                    android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                            }
                            item=candidate.parent
                        }
                    }
                    for(index in 0 until node.childCount) node.getChild(index)?.let(queue::add)
                }
                // Off-screen Compose children may be absent from the accessibility tree.
                // Scroll the live, identified tab strip, never a different inspector list.
                if (performClick && targetTab>=0 && scrolls<5 && visibleTabs.isNotEmpty() &&
                    SystemClock.elapsedRealtime()-lastScrollAt>=200) {
                    val forward=targetTab>=visibleTabs.max()
                    val backward=targetTab<=visibleTabs.min()
                    val node=strip
                    if (node!=null && (forward || backward)) {
                        val relative=if(forward) android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                            else android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                        val rtl=instrumentation.targetContext.resources.configuration.layoutDirection==android.view.View.LAYOUT_DIRECTION_RTL
                        val physical=if(forward!=rtl) android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id
                            else android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id
                        val actions=node.actionList.map { it.id }
                        val action=when { relative in actions -> relative; physical in actions -> physical; else -> 0 }
                        if(action!=0 && node.performAction(action)) {
                            scrolls++
                            lastScrollAt=SystemClock.elapsedRealtime()
                            instrumentation.waitForIdleSync()
                        }
                    }
                }
                // A whole accessibility page can jump over the clamped view of
                // a 48dp control, particularly at 320dp. Search using overlapping
                // short vertical strokes inside the named app inspector instead.
                if(requestedReveal) {
                    lastScrollAt=SystemClock.elapsedRealtime()
                    instrumentation.waitForIdleSync()
                }
                if (performClick && scrollInspector && !requestedReveal && inspectorScrolls<14 &&
                    SystemClock.elapsedRealtime()-lastScrollAt>=220) {
                    val node=inspector
                    val actions=node?.actionList?.map { it.id }.orEmpty()
                    val canForward=android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD in actions ||
                        android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id in actions
                    val canBackward=android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD in actions ||
                        android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id in actions
                    if(inspectorForward && !canForward && canBackward) inspectorForward=false
                    if(!inspectorForward && !canBackward && canForward) inspectorForward=true
                    if(node!=null && (if(inspectorForward) canForward else canBackward)) {
                        val bounds=android.graphics.Rect().also(node::getBoundsInScreen)
                        val density=instrumentation.targetContext.resources.displayMetrics.density
                        if(shortInspectorStroke(automation,bounds,density,inspectorForward)) {
                            inspectorScrolls++
                            lastScrollAt=SystemClock.elapsedRealtime()
                            instrumentation.waitForIdleSync()
                        }
                    }
                }
                SystemClock.sleep(100)
            }
            throw AssertionError("Accessible editor action unavailable: $label; tabStripScrolls=$scrolls; inspectorScrolls=$inspectorScrolls; nodes=$seen")
        } finally {
            service.flags=previousFlags
            automation.serviceInfo=service
        }
    }

    private fun shortInspectorStroke(automation:android.app.UiAutomation,bounds:android.graphics.Rect,
        density:Float,forward:Boolean):Boolean {
        if(bounds.width()<48*density || bounds.height()<52*density) return false
        val x=bounds.right-7*density // In the vertical inspector's side padding, not on a slider.
        val low=bounds.top+bounds.height()*.34f
        val high=bounds.top+bounds.height()*.72f
        val from=if(forward) high else low
        val to=if(forward) low else high
        val started=SystemClock.uptimeMillis()
        fun motion(action:Int,y:Float):Boolean {
            val event=android.view.MotionEvent.obtain(started,SystemClock.uptimeMillis(),action,x,y,0).apply {
                source=android.view.InputDevice.SOURCE_TOUCHSCREEN
            }
            return try { automation.injectInputEvent(event,true) } finally { event.recycle() }
        }
        if(!motion(android.view.MotionEvent.ACTION_DOWN,from)) return false
        var ended=false
        try {
            for(i in 1..8) {
                SystemClock.sleep(26)
                if(!motion(android.view.MotionEvent.ACTION_MOVE,from+(to-from)*i/8f)) return false
            }
            // End at rest rather than coasting past the next viewport.
            SystemClock.sleep(115)
            ended=motion(android.view.MotionEvent.ACTION_UP,to)
            return ended
        } finally {
            if(!ended) motion(android.view.MotionEvent.ACTION_CANCEL,to)
        }
    }

    /** Observe the real Back transition through interactive windows, not only the
     * active accessibility root (API 26 loses that root after the dialog closes).
     * Require a focused editor and no sheet across visible application windows.
     */
    private fun dismissStudioExport(scenario: ActivityScenario<MainActivity>, attempt: String) {
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val automation=instrumentation.uiAutomation
        val sheetLabel=instrumentation.targetContext.getString(R.string.still_export_title)
        val poseLabel=instrumentation.targetContext.getString(R.string.studio_camera)
        val packageName=instrumentation.targetContext.packageName
        val service=requireNotNull(automation.serviceInfo)
        val previousFlags=service.flags
        val trace=StringBuilder()
        service.flags=previousFlags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo=service
        try {
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            val started=SystemClock.elapsedRealtime()
            val deadline=started+8_000L
            var stableSince=0L
            while(SystemClock.elapsedRealtime()<deadline) {
                instrumentation.waitForIdleSync()
                val active=automation.rootInActiveWindow
                val windows=automation.windows
                val roots=linkedMapOf<Int,Pair<android.view.accessibility.AccessibilityNodeInfo,Boolean>>()
                for(window in windows) {
                    val root=window.root ?: continue
                    if(root.packageName?.toString()==packageName)
                        roots[root.windowId]=root to (window.isActive || window.isFocused)
                }
                if(active!=null && active.packageName?.toString()==packageName && !roots.containsKey(active.windowId))
                    roots[active.windowId]=active to true
                var sheet=false
                var pose=false
                var complete=true
                for((root,foreground) in roots.values) {
                    val queue=java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
                    queue.add(root)
                    var visited=0
                    while(queue.isNotEmpty() && visited++<512) {
                        val node=queue.removeFirst()
                        val text=node.text?.toString()
                        val desc=node.contentDescription?.toString()
                        if(text==sheetLabel || desc==sheetLabel) sheet=true
                        if(foreground && (text==poseLabel || desc==poseLabel) && node.isVisibleToUser) pose=true
                        for(index in 0 until node.childCount) node.getChild(index)?.let(queue::add)
                    }
                    if(queue.isNotEmpty()) complete=false
                }
                var activityFocused=false
                scenario.onActivity { activity -> activityFocused=activity.hasWindowFocus() && !activity.isFinishing && !activity.isDestroyed }
                val now=SystemClock.elapsedRealtime()
                trace.appendLine("elapsed=${now-started} active=${active?.packageName}/${active?.windowId} windows=${windows.map { "${it.id}:${it.isActive}:${it.isFocused}" }} roots=${roots.keys} sheet=$sheet pose=$pose complete=$complete focus=$activityFocused")
                if(pose && !sheet && complete && activityFocused) {
                    if(stableSince==0L) stableSince=now
                    if(now-stableSince>=250L) return
                } else stableSince=0L
                SystemClock.sleep(100)
            }
            runCatching {
                val folder=java.io.File(instrumentation.targetContext.cacheDir,"studio-visual").apply { mkdirs() }
                java.io.File(folder,"dismiss-$attempt.txt").writeText(trace.toString())
                captureStudioEvidence("dismiss-$attempt.png")
            }.onFailure { android.util.Log.w("StudioIntegrationTest","Dismissal evidence unavailable",it) }
            throw AssertionError("Export sheet did not finish dismissing to the editor: $attempt\n$trace")
        } finally {
            service.flags=previousFlags
            automation.serviceInfo=service
        }
    }

    private fun studioBounds(scenario:ActivityScenario<MainActivity>): List<Int> {
        var result=emptyList<Int>()
        scenario.onActivity { activity ->
            val view=requireNotNull(activity.studioViewport)
            val location=IntArray(2);view.getLocationOnScreen(location)
            result=listOf(location[0],location[1],view.width,view.height)
        }
        return result
    }

    @Test fun launchSwitchZoomUndoWithoutRecreatingEngine() {
        launchProject().use { scenario ->
            var count = frame(scenario,0)
            val arguments=androidx.test.platform.app.InstrumentationRegistry.getArguments()
            if(arguments.getString("studio_font200")=="true") scenario.onActivity {
                assertTrue("Expected 200% font scale",it.resources.configuration.fontScale>=1.99f)
            }
            val font200=arguments.getString("studio_font200")=="true"
            if(font200) {
                // Initial large-text controls must be available without scrolling or opening a picker.
                clickStudioText(R.string.photo_import,performClick=false)
                clickStudioText(R.string.studio_actions,performClick=false)
                clickStudioText(R.string.studio_export,performClick=false)
            }
            captureStudioEvidence("phone-editor.png")
            val initialBounds=studioBounds(scenario)
            clickStudioText(R.string.studio_camera)
            assertEquals("Tab must not resize canvas",initialBounds,studioBounds(scenario))
            if(font200) {
                clickStudioText(R.string.studio_actions)
                clickStudioText(R.string.still_match)
            } else clickStudioText(R.string.studio_export)
            clickStudioText(R.string.still_settings_show)
            clickStudioText(R.string.ratio_square)
            dismissStudioExport(scenario,"square")
            assertEquals("Aspect must not resize canvas",initialBounds,studioBounds(scenario))
            captureStudioEvidence("crop-square.png")
            clickStudioText(R.string.studio_export)
            clickStudioText(R.string.still_settings_show)
            clickStudioText(R.string.still_match)
            dismissStudioExport(scenario,"match")
            clickStudioText(R.string.studio_device)
            assertEquals("Returning to device must not resize canvas",initialBounds,studioBounds(scenario))
            captureTurntable(scenario,"phone-front.png")
            scenario.onActivity { it.selectComposition(com.androidmocks.model.StudioComposition.HERO) }
            count=frame(scenario,count)
            captureTurntable(scenario,"phone-hero.png")
            scenario.onActivity { it.selectGlare(com.androidmocks.model.StudioGlare.SUBTLE) }
            captureTurntable(scenario,"phone-glare-subtle.png")
            scenario.onActivity { it.selectGlare(com.androidmocks.model.StudioGlare.CRISP) }
            captureTurntable(scenario,"phone-glare-crisp.png")
            scenario.onActivity {
                assertEquals(com.androidmocks.model.StudioGlare.CRISP,it.activeDocument?.scene?.glare)
                it.undo()
                assertEquals(com.androidmocks.model.StudioGlare.SUBTLE,it.activeDocument?.scene?.glare)
                it.redo()
                assertEquals(com.androidmocks.model.StudioGlare.CRISP,it.activeDocument?.scene?.glare)
                it.selectGlare(com.androidmocks.model.StudioGlare.OFF)
            }
            scenario.onActivity {
                val scene=com.androidmocks.model.Scene()
                requireNotNull(it.studioViewport).showStudioScene(scene.copy(studioRig=StudioDevice.PHONE.homeRig().orbit(180.0,0.0)))
            }
            captureTurntable(scenario,"phone-rear.png")
            scenario.onActivity {
                val scene=com.androidmocks.model.Scene(lighting=com.androidmocks.model.StudioLighting.REAR)
                requireNotNull(it.studioViewport).showStudioScene(scene.copy(studioRig=StudioDevice.PHONE.homeRig().orbit(180.0,0.0)))
            }
            captureTurntable(scenario,"phone-rear-studio.png")
            scenario.onActivity { it.resetCamera() }
            count=frame(scenario,count)
            lateinit var viewport: FixtureViewport
            scenario.onActivity { viewport = requireNotNull(it.studioViewport) }
            var replacements=0
            scenario.onActivity { replacements=viewport.modelReplacementCount }
            for(finish in com.androidmocks.model.StudioFinish.entries.drop(1)) {
                scenario.onActivity { it.selectFinish(finish) }
                count=frame(scenario,count)
                scenario.onActivity {
                    assertEquals(finish,it.activeDocument?.scene?.finish)
                    assertSame(viewport,it.studioViewport)
                    assertEquals(replacements,viewport.modelReplacementCount)
                    assertEquals(1,viewport.engineOpenCount)
                }
            }
            scenario.onActivity { it.selectFinish(com.androidmocks.model.StudioFinish.TITANIUM) }
            count=frame(scenario,count)
            for (device in listOf(StudioDevice.TABLET, StudioDevice.SLAB, StudioDevice.PHONE)) {
                scenario.onActivity { it.selectDevice(device) }
                count = frame(scenario,count)
                scenario.onActivity {
                    assertSame(viewport,it.studioViewport)
                    assertEquals(1,viewport.engineOpenCount)
                }
                if (device==StudioDevice.TABLET) captureStudioEvidence("tablet-editor.png")
            }
            scenario.onActivity { it.zoom(0.85) }
            count = frame(scenario,count)
            scenario.onActivity { it.undo() }
            count = frame(scenario,count)
            scenario.onActivity { it.redo() }
            frame(scenario,count)
            scenario.onActivity { assertEquals(1,viewport.engineOpenCount) }
            scenario.onActivity { it.selectDevice(StudioDevice.TABLET) }
            scenario.onActivity { it.requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            val deadline=SystemClock.elapsedRealtime()+20_000L
            var landscape=false
            while(!landscape && SystemClock.elapsedRealtime()<deadline) {
                runCatching { scenario.onActivity { activity ->
                    landscape=activity.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
                        activity.resources.configuration.screenWidthDp>=600 && activity.studioViewport?.holder?.surface?.isValid==true
                } }
                if(!landscape) SystemClock.sleep(150)
            }
            assertTrue("Adaptive landscape inspector unavailable",landscape)
            frame(scenario,0)
            captureLandscapeEvidence(scenario)
        }
    }
}
