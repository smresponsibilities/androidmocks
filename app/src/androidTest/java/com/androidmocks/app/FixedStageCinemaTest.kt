package com.androidmocks.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.StageCinemaEasing
import com.androidmocks.model.StageCinemaKeyframe
import com.androidmocks.model.StageCinemaMotionPreset
import com.androidmocks.model.StagePanoramaSlides
import com.androidmocks.model.StillSize
import com.androidmocks.model.StudioLighting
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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

class FixedStageCinemaTest {
    @Test fun nativePanoramaRetryKeepsTheFirstSlideAndReusesItsExactSeams() {
        val instrument=InstrumentationRegistry.getInstrumentation()
        val context=instrument.targetContext
        val root=File(context.cacheDir,"panorama-retry-"+UUID.randomUUID()).also { assertTrue(it.mkdir()) }
        val io=ScheduledThreadPoolExecutor(1)
        val storage=ProjectStorage(root,ProjectJson)
        val store=ProjectStore({storage},{null},io,root)
        val receipts=mutableListOf<GalleryStillIdentity>()
        try {
            val source=store.createFixedStage("panorama",threeDevices=true).get(10,TimeUnit.SECONDS)
            val revision=FixedStageRevision.of(source)
            val image=store.loadFixedStageSnapshot(source.projectId,revision).get(10,TimeUnit.SECONDS)
            val pickSession=FixedStagePreview.open(context,image)
            try {
                val rig=image.placement.frontRig(1.0)
                val picker=pickSession.stageScreenPicker(rig,1.0)
                val scale=rig.distanceMeters*kotlin.math.tan(Math.toRadians(rig.verticalFovDegrees/2))
                fun at(x:Float,y:Float)=picker.pick((0.5+x/scale*0.5).toFloat(),(0.5-y/scale*0.5).toFloat())
                assertEquals(FixedStageSlot.PRIMARY,at(-image.placement.offset,image.placement.upperY))
                assertEquals(FixedStageSlot.COMPANION,at(image.placement.offset,image.placement.upperY))
                assertEquals(FixedStageSlot.THIRD,at(0f,image.placement.thirdY))
                assertNull(picker.pick(0f,0f))
            } finally { pickSession.close() }
            // Each native 128px tile must reproduce its exact window of one small
            // reference framebuffer, including the columns beside both seams.
            val edge=128
            val tileSize=StillSize(edge,edge)
            fun nativeTile(index:Int?):ByteBuffer {
                val frame=AtomicReference<ByteBuffer>()
                val done=CountDownLatch(1)
                instrument.runOnMainSync {
                    val session=FixedStagePreview.open(context,image)
                    try {
                        val ready:(ByteBuffer)->Unit={ frame.set(it); done.countDown() }
                        if(index==null) FixedStagePreview.capture(session,image,StillSize(3*edge,edge),ready)
                        else FixedStagePreview.capturePanoramaTile(session,image,tileSize,index,3,ready)
                    } finally { session.close() }
                }
                assertTrue("Native panorama readback completed",done.await(15,TimeUnit.SECONDS))
                return checkNotNull(frame.get())
            }
            val wide=nativeTile(null)
            for(part in 0..2) {
                val narrow=nativeTile(part)
                var sum=0L
                var samples=0
                for(y in 4 until edge-4 step 4) for(x in listOf(0,1,16,64,112,126,127)) {
                    for(channel in 0..2) {
                        val a=wide.get((y*3*edge+part*edge+x)*4+channel).toInt() and 255
                        val b=narrow.get((y*edge+x)*4+channel).toInt() and 255
                        sum+=kotlin.math.abs(a-b)
                        samples++
                    }
                }
                assertTrue("Native panorama tile ${part+1} must match its reference window (delta=${sum.toDouble()/samples})",
                    sum.toDouble()/samples < 8.0)
            }
            if(Build.VERSION.SDK_INT<29) {
                // Verify native panel capture at minimum SDK without claiming Gallery.
                val captured=AtomicReference<ByteBuffer>()
                val done=CountDownLatch(1)
                instrument.runOnMainSync {
                    FixedStagePreview.render(context,image,StagePanoramaSlides.CAPTURE_SIZE) {
                        captured.set(it); done.countDown()
                    }
                }
                assertTrue(done.await(15,TimeUnit.SECONDS))
                val slides=StagePanoramaSlides.capture(checkNotNull(captured.get()))
                for(i in 0 until StagePanoramaSlides.COUNT)
                    assertEquals(StagePanoramaSlides.SLIDE_SIZE.byteCount,slides.slide(i).remaining())
                return
            }

            fun launch(batch:FixedStageStillBatch,interrupt:Boolean):FixedStageBatchProgress.State<GalleryStillIdentity> {
                val done=CountDownLatch(1)
                val result=AtomicReference<FixedStageBatchProgress.State<GalleryStillIdentity>>()
                lateinit var run:FixedStageGalleryRun
                run=FixedStageGalleryRun(context,batch,{image},
                    { index -> if(interrupt && index==2) run.cancel() },
                    { state,poisoned -> if(!poisoned) result.set(state); done.countDown() })
                run.start()
                assertTrue("The exact panorama batch completed",done.await(35,TimeUnit.SECONDS))
                return checkNotNull(result.get()).also { state -> receipts.addAll(state.verified.map { it.output }) }
            }
            fun read(item:GalleryStillIdentity)=checkNotNull(StillPng.readPublishedGallery(context.contentResolver,item))
            val panels=FixedStageStillFrame.slideChoices
            val cancelled=launch(FixedStageStillBatch(revision,panels),true)
            assertEquals(FixedStageBatchProgress.Stop.CANCELLED,cancelled.stopped)
            val first=cancelled.verified.single()
            assertEquals(panels.first(),first.frame)
            assertEquals(panels.drop(1),cancelled.retry)
            val before=read(first.output)
            val original=checkNotNull(cancelled.retainedSlides)
            val retried=launch(FixedStageStillBatch(revision,cancelled.retry,retainedSlides=original),false)
            assertNull(retried.stopped)
            assertNull(retried.retainedSlides)
            assertEquals(panels.drop(1),retried.verified.map { it.frame })
            assertEquals(3,receipts.map { it.uri }.toSet().size)
            assertArrayEquals(before,read(first.output))
            for(written in listOf(first)+retried.verified) {
                val png=read(written.output)
                val expected=StillPng.encode(written.frame.size,original.image.slide(checkNotNull(written.frame.slideIndex)))
                assertArrayEquals("Gallery bytes must match its exact panel from the original native canvas",expected,png)
            }
            // The portrait strip exercises the real tiled publication path at export resolution.
            val tiles=FixedStageStillFrame.tileChoices
            val tileCancelled=launch(FixedStageStillBatch(revision,tiles),true)
            assertEquals(FixedStageBatchProgress.Stop.CANCELLED,tileCancelled.stopped)
            assertEquals(tiles.drop(1),tileCancelled.retry)
            val tileReceipt=tileCancelled.verified.single().output
            val tileBefore=read(tileReceipt)
            val saved=(context.applicationContext as StudioApplication).galleryStillCheckpoint
            assertEquals(tileReceipt.uri.toString(),saved.forProject(revision.id)?.uri)
            val tileRetry=launch(FixedStageStillBatch(revision,tileCancelled.retry,
                retainedTiles=checkNotNull(tileCancelled.retainedTiles)),false)
            assertNull(tileRetry.stopped)
            assertEquals(tiles.drop(1),tileRetry.verified.map { it.frame })
            assertArrayEquals(tileBefore,read(tileReceipt))
            val allTiles=listOf(tileReceipt)+tileRetry.verified.map { it.output }
            assertEquals(3, allTiles.map { it.uri }.distinct().size)
            assertEquals(allTiles.last().uri.toString(),saved.forProject(revision.id)?.uri)
            for(tile in allTiles) {
                val opts=BitmapFactory.Options().also { it.inJustDecodeBounds=true }
                val bytes=read(tile)
                BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
                assertEquals(1080,opts.outWidth)
                assertEquals(1920,opts.outHeight)
            }

        } finally {
            receipts.forEach { context.contentResolver.delete(it.uri,null,null) }
            io.shutdownNow()
            root.deleteRecursively()
        }
    }

    @Test fun reviewsAndReopensAnEditedCinemaKeyframeWithoutChangingTheSourceStage() {
        val instrument=InstrumentationRegistry.getInstrumentation()
        val context=instrument.targetContext
        val store=(context.applicationContext as StudioApplication).projectStore
        val suffix=UUID.randomUUID().toString().take(10)
        val sourceId="source-$suffix"
        val cinemaId="cinema-$suffix"
        val projects=File(context.filesDir,"studio/projects")
        fun manifest(id:String)=File(projects,"$id/project.json")
        fun load(id:String)=(store.load(id).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value
        val actions=FixedStageEditorUiTest.OwnedStageActions(instrument.uiAutomation,context.packageName)
        fun click(id:Int)=actions.click(context.getString(id))
        store.createFixedStage(sourceId,threeDevices=true).get(10,TimeUnit.SECONDS)
        val original=manifest(sourceId).readBytes()
        try {
            ActivityScenario.launch(FixedStageActivity::class.java).use { activity ->
                actions.click(sourceId)
                click(R.string.stage_cinema_copy)
                actions.enterText(cinemaId)
                click(R.string.stage_cinema_copy_save)
                actions.waitFor("a saved Cinema copy") { manifest(cinemaId).isFile }
                assertNotNull(load(cinemaId).stageThird)
                assertNotNull(load(cinemaId).stageCinema)
                actions.scrollToTop()
                click(R.string.stage_cinema_edit_end)
                click(R.string.light_warm)
                click(R.string.stage_cinema_blur_full)
                click(R.string.stage_cinema_save_keyframe)
                actions.waitFor("the edited actual Cinema end keyframe") {
                    load(cinemaId).stageCinema?.end==StageCinemaKeyframe(StudioLighting.WARM,100)
                }
                val authored=load(cinemaId)
                assertEquals(StageCinemaKeyframe(StudioLighting.NEUTRAL,0),authored.stageCinema?.start)
                assertEquals(0,authored.scene.durationUs)
                assertNull(authored.scene.motion)
                assertArrayEquals(original,manifest(sourceId).readBytes())
                val current=FixedStageRevision.of(authored)
                actions.waitFor("the saved Cinema revision presented in the focused editor") {
                    var presented=false
                    activity.onActivity {
                        presented=it.hasWindowFocus() && it.currentPreviewDraw()?.frame?.revision==current
                    }
                    presented
                }
                // Saving returns to the preview without a test-side scroll of
                // the dismissing picker. Only the real visible control can fire.
                actions.click(context.getString(R.string.stage_cinema_seek,50),allowScroll=false)
                var presentationDetail="not sampled"
                actions.waitFor("the real committed preview of the chosen Cinema moment",detail={presentationDetail}) {
                    var matches=false
                    activity.onActivity {
                        val draw=it.currentPreviewDraw()
                        val bounds=draw?.boundsInWindow
                        val owner=it.window.decorView
                        val focused=it.hasWindowFocus()
                        val exact=draw?.frame?.revision==current
                        val selected=draw?.frame?.cinemaPercent==50
                        val contained=bounds!=null && !bounds.isEmpty &&
                            bounds.left>=0 && bounds.top>=0 && bounds.right<=owner.width && bounds.bottom<=owner.height
                        matches=focused && exact && selected && contained
                        if(!matches) presentationDetail="exactRevision=$exact selectedMoment=$selected " +
                            "contained=$contained; ${it.describeCinemaPresentation()}"
                    }
                    matches
                }
                click(R.string.stage_back_projects)
                actions.click(cinemaId)
                actions.waitForVisible(context.getString(R.string.stage_cinema_seek,0))
                assertEquals(authored,load(cinemaId))
                assertArrayEquals(original,manifest(sourceId).readBytes())

                // Exercise the actual visible tempo controls rather than the
                // native offscreen optics probe used in the separate test.
                val track=checkNotNull(authored.stageCinema)
                val cutTrack=track.withPreset(StageCinemaMotionPreset.HARD_CUT)
                click(R.string.stage_cinema_hard_cut)
                actions.waitFor("the saved Hard cut tempo") { load(cinemaId).stageCinema==cutTrack }
                val cut=load(cinemaId)
                assertEquals(authored.scene,cut.scene)
                assertEquals(authored.copy(revision=cut.revision,stageCinema=cutTrack),cut)
                assertEquals(11,JSONObject(manifest(cinemaId).readText()).getInt("schemaVersion"))

                val endLabel=context.getString(R.string.stage_cinema_after_cut)
                actions.click(endLabel,allowScroll=false)
                val end=copyOwnedCinemaMoment(activity,actions,FixedStageRevision.of(cut),100)
                try {
                    val startLabel=context.getString(R.string.stage_cinema_before_cut)
                    actions.waitForVisible(startLabel,backward=true)
                    actions.click(startLabel,allowScroll=false)
                    val start=copyOwnedCinemaMoment(activity,actions,FixedStageRevision.of(cut),0,end.generation)
                    try {
                        assertTrue("The focused window must show different pixels on the two sides of the cut",
                            cinemaPixelDelta(start.bitmap,end.bitmap)>4_000L)
                        val back=context.getString(R.string.stage_back_projects)
                        actions.waitForVisible(back,backward=true)
                        actions.click(back,allowScroll=false)
                        actions.click(cinemaId)
                        actions.waitForVisible(startLabel)
                        assertEquals(cut,load(cinemaId))

                        val softTrack=track.withPreset(StageCinemaMotionPreset.SOFT_BLEND)
                        click(R.string.stage_cinema_soft_blend)
                        actions.waitFor("the saved Soft blend tempo") { load(cinemaId).stageCinema==softTrack }
                        val soft=load(cinemaId)
                        assertEquals(cut.copy(revision=soft.revision,stageCinema=softTrack),soft)
                        assertEquals(10,JSONObject(manifest(cinemaId).readText()).getInt("schemaVersion"))
                        actions.click(context.getString(R.string.stage_cinema_seek,50),allowScroll=false)
                        val middle=copyOwnedCinemaMoment(activity,actions,FixedStageRevision.of(soft),50,start.generation)
                        try {
                            assertTrue("Soft blend must show a distinct midpoint, not either cut side",
                                cinemaPixelDelta(middle.bitmap,start.bitmap)>1_600L &&
                                    cinemaPixelDelta(middle.bitmap,end.bitmap)>1_600L)
                        } finally { middle.bitmap.recycle() }
                    } finally { start.bitmap.recycle() }
                } finally { end.bitmap.recycle() }

                // Reopen the real keyframe dialog and drag within the owned visible canvas.
                val beforeLight=load(cinemaId)
                actions.click(context.getString(R.string.stage_cinema_seek,100),allowScroll=false)
                val beforeGesture=copyOwnedCinemaMoment(activity,actions,FixedStageRevision.of(beforeLight),100)
                try {
                    actions.scrollToTop()
                    click(R.string.stage_cinema_edit_end)
                    val padLabel=context.getString(R.string.stage_light_direction_pad)
                    actions.waitForVisible(padLabel)
                    val pad=checkNotNull(actions.label(padLabel))
                    val rect=Rect().also(pad::getBoundsInScreen)
                    assertTrue("A complete pad must be visible, not a clipped hit area",
                        rect.width()>20 && abs(rect.width()-rect.height())<=2)
                    val down=SystemClock.uptimeMillis()
                    fun inject(action:Int,fraction:Float) {
                        val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,
                            rect.left+rect.width()*fraction,rect.top+rect.height()*0.60f,0)
                        try {
                            event.source=InputDevice.SOURCE_TOUCHSCREEN
                            assertTrue(instrument.uiAutomation.injectInputEvent(event,true))
                        } finally { event.recycle() }
                    }
                    inject(MotionEvent.ACTION_DOWN,0.25f)
                    for(step in 1..10) {
                        SystemClock.sleep(16)
                        inject(MotionEvent.ACTION_MOVE,0.25f+0.057f*step)
                    }
                    inject(MotionEvent.ACTION_UP,0.82f)
                    click(R.string.stage_cinema_save_keyframe)
                    actions.waitFor("direction saved from the visible gesture") {
                        load(cinemaId).stageCinema?.end?.direction!=null
                    }
                    val changed=load(cinemaId)
                    val direction=checkNotNull(changed.stageCinema?.end?.direction)
                    assertTrue(direction.azimuthDeg in 10f..25f && direction.elevationDeg in 20f..30f)
                    assertEquals(12,JSONObject(manifest(cinemaId).readText()).getInt("schemaVersion"))
                    actions.click(context.getString(R.string.stage_cinema_seek,100),allowScroll=false)
                    val afterGesture=copyOwnedCinemaMoment(activity,actions,
                        FixedStageRevision.of(changed),100,beforeGesture.generation)
                    try {
                        assertTrue("The same camera and timeline moment must show real light-direction shading",
                            cinemaPixelDelta(beforeGesture.bitmap,afterGesture.bitmap)>4_000L)
                    } finally { afterGesture.bitmap.recycle() }
                    val back=context.getString(R.string.stage_back_projects)
                    actions.waitForVisible(back,backward=true)
                    actions.click(back,allowScroll=false)
                    actions.click(cinemaId)
                    actions.waitForVisible(context.getString(R.string.stage_cinema_seek,0))
                    assertEquals(changed,load(cinemaId))
                    verifyCinemaScreenTaps(activity,actions,store,cinemaId,::load)
                } finally { beforeGesture.bitmap.recycle() }
                assertArrayEquals(original,manifest(sourceId).readBytes())
            }
        } finally {
            for(id in listOf(cinemaId,sourceId)) if(manifest(id).exists()) store.delete(id).get(15,TimeUnit.SECONDS)
        }
    }

    // Use the real Android input and OpenDocument launch; only the external app's
    // document selection is replaced with controlled synthetic PNGs.
    private fun verifyCinemaScreenTaps(
        activity:ActivityScenario<FixedStageActivity>,
        actions:FixedStageEditorUiTest.OwnedStageActions,
        store:ProjectStore,
        id:String,
        load:(String)->ProjectDocument,
    ) {
        val instrument=InstrumentationRegistry.getInstrumentation()
        val context=instrument.targetContext
        val mime=arrayOf("image/png","image/jpeg","image/webp")
        val expected=androidx.activity.result.contract.ActivityResultContracts.OpenDocument().createIntent(context,mime)
        val result=AtomicReference<android.app.Instrumentation.ActivityResult?>()
        val count=AtomicInteger()
        val monitor=object:android.app.Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:android.content.Intent):android.app.Instrumentation.ActivityResult? {
                if(intent.action!=expected.action || intent.type!=expected.type ||
                    intent.getStringArrayExtra(android.content.Intent.EXTRA_MIME_TYPES)?.contentEquals(mime)!=true) return null
                count.incrementAndGet()
                return checkNotNull(result.getAndSet(null)) { "Unexpected picker launch from the preview" }
            }
        }
        val files=mutableListOf<File>()
        var tapReceipt="no physical tap"
        fun tapAt(x:Float,y:Float) {
            val revision=FixedStageRevision.of(load(id))
            val point=AtomicReference<Pair<Float,Float>>()
            val imageLabel=context.getString(R.string.stage_preview_description)
            actions.waitFor("exact 100% Cinema frame, revealed and ready for physical touch",detail={tapReceipt}) {
                val visible=Rect()
                actions.label(imageLabel)?.getBoundsInScreen(visible)
                activity.onActivity { owner ->
                    val draw=owner.currentPreviewDraw()
                    val frame=draw?.frame
                    tapReceipt="pickerReady=false layout=${owner.describeCinemaPresentation()} visible=$visible uv=($x,$y)"
                    if(owner.hasWindowFocus() && draw!=null && frame!=null && frame.cinemaPercent==100 &&
                        frame.revision==revision && owner.previewAcceptsTouch(frame)) {
                        val decor=owner.window.decorView
                        val screen=IntArray(2); val window=IntArray(2)
                        decor.getLocationOnScreen(screen)
                        decor.getLocationInWindow(window)
                        val r=Rect(draw.boundsInWindow).apply { offset(screen[0]-window[0],screen[1]-window[1]) }
                        val scale=minOf(r.width().toFloat()/frame.bitmap.width,r.height().toFloat()/frame.bitmap.height)
                        val w=frame.bitmap.width*scale
                        val h=frame.bitmap.height*scale
                        val left=r.left+(r.width()-w)/2f; val top=r.top+(r.height()-h)/2f
                        val px=left+x*w; val py=top+y*h
                        tapReceipt="pickerReady=true tap=($px,$py) uv=($x,$y) drawn=($left,$top,$w,$h) "+
                            "visible=$visible generation=${frame.generation} percent=${frame.cinemaPercent}"
                        // Check the target itself, not just the decor: Cinema's fixed header
                        // can clip the scrollable image. Never squeeze the ray into that clip.
                        if(!visible.isEmpty && visible.contains(px.toInt(),py.toInt())) point.set(px to py)
                    }
                }
                point.get()!=null
            }
            val (px,py)=checkNotNull(point.get())
            val down=SystemClock.uptimeMillis()
            for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
                val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,
                    px,py,0)
                try {
                    event.source=InputDevice.SOURCE_TOUCHSCREEN
                    assertTrue(instrument.uiAutomation.injectInputEvent(event,true))
                } finally { event.recycle() }
                SystemClock.sleep(50)
            }
            instrument.waitForIdleSync()
        }
        fun media(doc:ProjectDocument)=listOf(doc.screenMedia?.sha256,
            doc.stageCompanion?.screenMedia?.sha256,doc.stageThird?.screenMedia?.sha256)
        instrument.addMonitor(monitor)
        try {
            val seek=context.getString(R.string.stage_cinema_seek,100)
            actions.click(seek,allowScroll=false)
            val initial=load(id)
            tapAt(0.03f,0.03f)
            assertEquals("Empty margin must not open a picker",0,count.get())
            assertEquals(initial,load(id))
            val snapshot=store.loadFixedStageSnapshot(id,FixedStageRevision.of(initial)).get(10,TimeUnit.SECONDS)
            val size=FixedStagePreview.frameSize(initial.stillExport.aspect)
            val aspect=size.width.toDouble()/size.height
            val rig=snapshot.placement.frontRig(aspect)
            val halfHeight=rig.distanceMeters*kotlin.math.tan(Math.toRadians(rig.verticalFovDegrees/2))
            val p=snapshot.placement
            val centers=listOf(-p.offset to p.upperY,p.offset to p.upperY,0f to p.thirdY)
            for((slot,center) in centers.withIndex()) {
                val before=media(load(id))
                val image=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888)
                val bytes=try {
                    image.eraseColor(listOf(Color.MAGENTA,Color.CYAN,Color.GREEN)[slot])
                    ByteArrayOutputStream().use { output ->
                        assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,output))
                        output.toByteArray()
                    }
                } finally { image.recycle() }
                val file=StillShareCache(context.cacheDir)
                    .stage(StillFormat.PNG,bytes,System.currentTimeMillis()).also(files::add)
                val uri=androidx.core.content.FileProvider.getUriForFile(context,"${context.packageName}.still-shares",file)
                val digest=java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                    .joinToString("") { "%02x".format(it) }
                check(result.compareAndSet(null,android.app.Instrumentation.ActivityResult(
                    android.app.Activity.RESULT_OK,android.content.Intent().setData(uri)
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))))
                tapAt((0.5+center.first/(aspect*halfHeight)*0.5).toFloat(),
                    (0.5-center.second/halfHeight*0.5).toFloat())
                actions.waitFor("screen ${slot+1} touch routes its actual picker result only to that slot",detail={
                    val current=load(id)
                    val observed=media(current)
                    "target=$center $tapReceipt expectedSlot=${slot+1} pickerLaunches=${count.get()} "+
                        "resultPending=${result.get()!=null} revision=${FixedStageRevision.of(current)} "+
                        "changedSlots=${before.indices.filter { before[it]!=observed[it] }.map { it+1 }} "+
                        "digestMatches=${observed[slot]==digest}"
                }) {
                    media(load(id))==before.toMutableList().apply { this[slot]=digest }
                }
                assertEquals(slot+1,count.get())
                assertNull(result.get())
                actions.waitFor("the chosen Cinema moment can be revealed again") {
                    actions.label(seek)?.isEnabled==true
                }
                actions.click(seek,allowScroll=false)
            }
        } finally {
            instrument.removeMonitor(monitor)
            files.forEach(File::delete)
        }
    }

    private data class WindowCinemaMoment(val generation:Long,val bitmap:Bitmap)

    private fun copyOwnedCinemaMoment(
        scenario:ActivityScenario<FixedStageActivity>,
        actions:FixedStageEditorUiTest.OwnedStageActions,
        revision:FixedStageRevision,
        percent:Int,
        newerThan:Long = 0L,
    ):WindowCinemaMoment {
        fun owns(owner:FixedStageActivity,draw:FixedStageDraw?):Boolean {
            if(draw==null || !owner.hasWindowFocus() || draw.frame.revision!=revision ||
                draw.frame.cinemaPercent!=percent || draw.frame.generation<=newerThan) return false
            val r=draw.boundsInWindow
            return !r.isEmpty && r.left>=0 && r.top>=0 &&
                r.right<=owner.window.decorView.width && r.bottom<=owner.window.decorView.height
        }
        val witnessed=AtomicReference<FixedStageDraw>()
        var detail="not sampled"
        actions.waitFor("owned Cinema draw before Window PixelCopy at $percent%",detail={detail}) {
            scenario.onActivity { owner ->
                val draw=owner.currentPreviewDraw()
                if(owns(owner,draw)) witnessed.set(draw)
                else detail=owner.describeCinemaPresentation()
            }
            witnessed.get()!=null
        }
        val exact=checkNotNull(witnessed.get())
        val bounds=Rect(exact.boundsInWindow)
        val output=Bitmap.createBitmap(bounds.width(),bounds.height(),Bitmap.Config.ARGB_8888)
        val done=CountDownLatch(1)
        val result=AtomicInteger(-1)
        try {
            scenario.onActivity { owner ->
                assertTrue(owns(owner,owner.currentPreviewDraw()))
                assertSame("The verified draw must still own the submitted copy crop",exact,owner.currentPreviewDraw())
                PixelCopy.request(owner.window,bounds,output,{ value -> result.set(value); done.countDown() },
                    Handler(Looper.getMainLooper()))
            }
            assertTrue("Cinema Window PixelCopy did not complete",done.await(12,TimeUnit.SECONDS))
            assertEquals(PixelCopy.SUCCESS,result.get())
            scenario.onActivity { owner ->
                assertTrue(owns(owner,owner.currentPreviewDraw()))
                assertSame("No later placement or draw may impersonate the captured pixels",exact,owner.currentPreviewDraw())
            }
            return WindowCinemaMoment(exact.frame.generation,output)
        } catch(failure:Throwable) {
            output.recycle()
            throw failure
        }
    }

    private fun cinemaPixelDelta(first:Bitmap,second:Bitmap):Long {
        assertEquals("Same on-screen preview width",first.width,second.width)
        assertEquals("Same on-screen preview height",first.height,second.height)
        var delta=0L
        val rowA=IntArray(first.width)
        val rowB=IntArray(second.width)
        for(y in 0 until first.height) {
            first.getPixels(rowA,0,rowA.size,0,y,rowA.size,1)
            second.getPixels(rowB,0,rowB.size,0,y,rowB.size,1)
            for(x in rowA.indices) {
                val a=rowA[x]
                val b=rowB[x]
                delta+=abs(Color.red(a)-Color.red(b))+abs(Color.green(a)-Color.green(b))+
                    abs(Color.blue(a)-Color.blue(b))
            }
        }
        return delta
    }

    @Test fun samplesRealFilamentLightAndLensBlurAndExportsTheSameSelectedMoment() {
        val instrument=InstrumentationRegistry.getInstrumentation()
        val context=instrument.targetContext
        val root=File(context.cacheDir,"fixed-cinema-"+UUID.randomUUID()).also { assertTrue(it.mkdir()) }
        val io=ScheduledThreadPoolExecutor(1)
        val storage=ProjectStorage(root,ProjectJson)
        val store=ProjectStore({storage},{null},io,root)
        val probes=mutableListOf<Bitmap>()
        var gallery:GalleryStillIdentity?=null
        val size=StillSize(640,640)
        fun render(image:FixedStageSnapshot,at:Int):Bitmap {
            val done=CountDownLatch(1)
            val rgba=AtomicReference<ByteBuffer>()
            instrument.runOnMainSync {
                FixedStagePreview.render(context,image,size,at) { bytes -> rgba.set(bytes); done.countDown() }
            }
            assertTrue("Native Cinema buffer readback",done.await(15,TimeUnit.SECONDS))
            val png=StillPng.encode(size,checkNotNull(rgba.get()))
            return checkNotNull(BitmapFactory.decodeByteArray(png,0,png.size)).also(probes::add)
        }
        fun energy(b:Bitmap):Long {
            var contrasts=0L
            for(y in 0 until b.height) for(x in 1 until b.width) {
                val q=b.getPixel(x-1,y)
                val p=b.getPixel(x,y)
                contrasts+=abs(Color.red(p)-Color.red(q))+abs(Color.green(p)-Color.green(q))+abs(Color.blue(p)-Color.blue(q))
            }
            return contrasts
        }
        fun delta(a:Bitmap,b:Bitmap):Long {
            assertEquals(a.width,b.width)
            assertEquals(a.height,b.height)
            var delta=0L
            for(y in 0 until a.height) for(x in 0 until a.width) {
                val p=a.getPixel(x,y)
                val q=b.getPixel(x,y)
                delta+=abs(Color.red(p)-Color.red(q))+abs(Color.green(p)-Color.green(q))+abs(Color.blue(p)-Color.blue(q))
            }
            return delta
        }
        try {
            val blank=store.createFixedStage("stock",threeDevices=true).get(10,TimeUnit.SECONDS)
            val stripes=Bitmap.createBitmap(128,128,Bitmap.Config.ARGB_8888)
            val packed=try {
                for(y in 0 until 128) for(x in 0 until 128)
                    stripes.setPixel(x,y,if(x/8%2==0) Color.WHITE else Color.BLACK)
                ByteArrayOutputStream().use {
                    assertTrue(stripes.compress(Bitmap.CompressFormat.PNG,100,it))
                    it.toByteArray()
                }
            } finally { stripes.recycle() }
            val import=store.importPhotoStream { ByteArrayInputStream(packed) }.get(15,TimeUnit.SECONDS)
            val source=store.attachFixedStagePhoto(FixedStageRevision.of(blank),FixedStageSlot.PRIMARY,import)
                .get(10,TimeUnit.SECONDS)
            val original=File(root,"projects/stock/project.json").readBytes()
            val copied=store.createCinemaCopy(FixedStageRevision.of(source),"cinema").get(10,TimeUnit.SECONDS)
            val track=checkNotNull(copied.stageCinema)
            fun save(from:ProjectDocument,next:com.androidmocks.model.StageCinemaTrack)=
                store.editFixedStage(FixedStageRevision.of(from),FixedStageEdit.Cinema(next)).get(10,TimeUnit.SECONDS)
            val authored=save(copied,track.copy(end=StageCinemaKeyframe(StudioLighting.WARM,0),
                durationMs=4_000,easing=StageCinemaEasing.EASE_IN))
            val light=store.loadFixedStageSnapshot("cinema").get(10,TimeUnit.SECONDS)
            val a=render(light,0)
            val m=render(light,50)
            val b=render(light,100)
            assertTrue("Both native light samples and the eased middle change rendered pixels",
                delta(a,m)>1_600L && delta(m,b)>1_600L && delta(a,b)>3_200L)

            val optical=save(authored,track.copy(end=StageCinemaKeyframe(StudioLighting.NEUTRAL,100)))
            val exact=store.loadFixedStageSnapshot("cinema",FixedStageRevision.of(optical)).get(10,TimeUnit.SECONDS)
            val sharp=render(exact,0)
            val soft=render(exact,100)
            assertTrue("A real lens pass must soften the test bars without a lighting change: ${energy(sharp)} vs ${energy(soft)}",
                delta(sharp,soft)>4_000L && energy(soft)<energy(sharp)*.97)
            val stored=File(root,"projects/cinema/project.json")
            val bytes=stored.readBytes()
            val encoded=JSONObject(bytes.decodeToString())
            assertEquals(10,encoded.getInt("schemaVersion"))
            assertEquals(optical,ProjectJson.decode(bytes))
            assertArrayEquals(original,File(root,"projects/stock/project.json").readBytes())
            val malformed=JSONObject(bytes.decodeToString())
            malformed.getJSONObject("stageCinema").put("durationMs",0)
            assertThrows(IllegalArgumentException::class.java) { ProjectJson.decode(malformed.toString().encodeToByteArray()) }
            assertTrue(runCatching { storage.save(optical.copy(revision=optical.revision+1,stageCinema=null),existingOnly=true) }.isFailure)
            assertArrayEquals(bytes,stored.readBytes())

            val cutTrack=checkNotNull(optical.stageCinema).withPreset(StageCinemaMotionPreset.HARD_CUT)
            val cut=save(optical,cutTrack)
            val revision=FixedStageRevision.of(cut)
            val cutSnap=store.loadFixedStageSnapshot("cinema",revision).get(10,TimeUnit.SECONDS)
            val cutBytes=stored.readBytes()
            val cutManifest=JSONObject(cutBytes.decodeToString())
            assertEquals(11,cutManifest.getInt("schemaVersion"))
            assertEquals(cut,ProjectJson.decode(cutBytes))
            assertEquals(cutTrack,cutSnap.document.stageCinema)
            assertEquals(optical.scene,cutSnap.document.scene)
            assertArrayEquals(original,File(root,"projects/stock/project.json").readBytes())
            fun rejectsCutManifest(edit:(JSONObject)->Unit) {
                val invalid=JSONObject(cutBytes.decodeToString())
                edit(invalid)
                assertThrows(IllegalArgumentException::class.java) {
                    ProjectJson.decode(invalid.toString().encodeToByteArray())
                }
                assertArrayEquals(cutBytes,stored.readBytes())
            }
            rejectsCutManifest { it.put("schemaVersion",10) }
            rejectsCutManifest { it.getJSONObject("stageCinema").put("durationMs",2_000) }
            rejectsCutManifest { it.getJSONObject("stageCinema").put("easing","SMOOTH") }
            val justBefore=render(cutSnap,49)
            val justAfter=render(cutSnap,50)
            assertTrue("A native hard cut always selects its exact endpoint, not a blended frame",
                delta(justBefore,sharp)<delta(justBefore,soft) && delta(justAfter,soft)<delta(justAfter,sharp))
            assertTrue("Pixel receipts on opposite sides of the native cut are distinct",delta(justBefore,justAfter)>4_000L)

            if(Build.VERSION.SDK_INT>=29) {
                val batch=FixedStageStillBatch(revision,listOf(FixedStageStillFrame.SQUARE),cinemaPercent=50)
                val done=CountDownLatch(1)
                val result=AtomicReference<FixedStageBatchProgress.State<GalleryStillIdentity>>()
                val run=FixedStageGalleryRun(context,batch,{cutSnap},{}) { state,poisoned ->
                    if(!poisoned) result.set(state)
                    done.countDown()
                }
                run.start()
                assertTrue("The real Cinema Gallery batch finished",done.await(25,TimeUnit.SECONDS))
                val state=checkNotNull(result.get())
                assertNull(state.stopped)
                val image=state.verified.single().output.also { gallery=it }
                val png=checkNotNull(StillPng.readPublishedGallery(context.contentResolver,image))
                val output=checkNotNull(BitmapFactory.decodeByteArray(png,0,png.size)).also(probes::add)
                assertEquals(1024,output.width)
                val scaled=Bitmap.createScaledBitmap(output,size.width,size.height,true)
                try {
                    assertTrue("The published PNG should match the reviewed after-cut frame more closely than the before-cut frame",
                        delta(scaled,justAfter)<delta(scaled,justBefore))
                } finally { if(scaled!==output) scaled.recycle() }
            }
            val left=com.androidmocks.model.SceneLightDirection(-60f,60f)
            val right=com.androidmocks.model.SceneLightDirection(70f,20f)
            val directed=cutTrack.copy(start=cutTrack.start.copy(direction=left),end=cutTrack.end.copy(direction=right))
            val edited=save(cut,directed)
            val reopened=store.loadFixedStageSnapshot("cinema",FixedStageRevision.of(edited)).get(10,TimeUnit.SECONDS)
            assertEquals(directed,reopened.document.stageCinema)
            assertEquals(12,JSONObject(stored.readText()).getInt("schemaVersion"))
            assertEquals(edited,ProjectJson.decode(stored.readBytes()))
            assertTrue("Native key-light direction must change the rendered frame",
                delta(render(reopened,0),justBefore)>4_000L)

        } finally {
            gallery?.let { context.contentResolver.delete(it.uri,null,null) }
            probes.forEach(Bitmap::recycle)
            io.shutdownNow()
            root.deleteRecursively()
        }
    }
}
