package com.androidmocks.app

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.accessibility.AccessibilityNodeInfo
import android.accessibilityservice.AccessibilityServiceInfo
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test

/** Real app entry, accessibility actions, private content URIs and Window PixelCopy.
 * Only the system picker's result is stubbed, with app-owned synthetic images. */
class FixedStageEditorUiTest {
    @Test fun projectsRouteTwoIndependentScreensThroughRotationAndReopen() {
        val instrument=InstrumentationRegistry.getInstrumentation()
        val context=instrument.targetContext
        val automation=instrument.uiAutomation
        val service=requireNotNull(automation.serviceInfo)
        val previousFlags=service.flags
        service.flags=previousFlags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo=service
        val app=context.applicationContext as StudioApplication
        val store=app.projectStore
        val suffix=UUID.randomUUID().toString().take(10)
        val singleId="ui-single-$suffix"
        val stageId="ui-stage-$suffix"
        val templateId="ui-look-$suffix"
        val root=File(context.filesDir,"studio/projects")
        fun manifest(id:String) = File(root,"$id/project.json")
        fun loadStage()=(store.load(stageId).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value
        val cache=StillShareCache(context.cacheDir)
        val files=mutableListOf<File>()
        data class InputPhoto(val uri:Uri,val digest:String)
        fun photo(color:Int):InputPhoto {
            val sample=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888)
            val bytes=try {
                sample.eraseColor(color)
                ByteArrayOutputStream().use {
                    assertTrue(sample.compress(Bitmap.CompressFormat.PNG,100,it))
                    it.toByteArray()
                }
            } finally { sample.recycle() }
            val file=cache.stage(StillFormat.PNG,bytes,System.currentTimeMillis()).also(files::add)
            return InputPhoto(FileProvider.getUriForFile(context,"${context.packageName}.still-shares",file),
                MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
        }

        val mime=arrayOf("image/png","image/jpeg","image/webp")
        val expectedPicker=ActivityResultContracts.OpenDocument().createIntent(context,mime)
        data class Choice(val result:Instrumentation.ActivityResult)
        val choice=AtomicReference<Choice?>()
        val starts=AtomicInteger()
        val monitor=object:Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                if(intent.action!=expectedPicker.action || intent.type!=expectedPicker.type ||
                    !(intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.contentEquals(mime) ?: false)) return null
                starts.incrementAndGet()
                return checkNotNull(choice.getAndSet(null)) { "Unexpected stage picker launch" }.result
            }
        }
        val openedGallery=AtomicReference<Intent?>()
        val galleryMonitor=object:Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                if(intent.action!=Intent.ACTION_VIEW || intent.type!="image/png") return null
                openedGallery.set(Intent(intent))
                // The handset's third-party viewer is not under test.
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null)
            }
        }
        val active=AtomicReference<FixedStageActivity?>()
        val resumed=object:Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity:Activity) { if(activity is FixedStageActivity) active.set(activity) }
            override fun onActivityCreated(activity:Activity,saved:Bundle?) {}
            override fun onActivityStarted(activity:Activity) {}
            override fun onActivityPaused(activity:Activity) {}
            override fun onActivityStopped(activity:Activity) {}
            override fun onActivitySaveInstanceState(activity:Activity,state:Bundle) {}
            override fun onActivityDestroyed(activity:Activity) { if(activity is FixedStageActivity) active.compareAndSet(activity,null) }
        }

        val actions=OwnedStageActions(automation,context.packageName)
        fun click(id:Int) = actions.click(context.getString(id))
        fun gallerySelection(vararg formats:Int) = actions.waitForVisible(context.getString(
            R.string.stage_gallery_selection,formats.joinToString { context.getString(it) }))
        fun select(id:Int,input:InputPhoto?) {
            val result=if(input==null) Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null)
                else Instrumentation.ActivityResult(Activity.RESULT_OK,Intent().setData(input.uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            assertTrue(choice.compareAndSet(null,Choice(result)))
            click(id)
            actions.waitFor("the actual picker callback") { choice.get()==null }
        }
        data class StageFrame(val pixels:IntArray,val width:Int,val height:Int,val viewWidth:Int,val viewHeight:Int) {
            fun changed(other:StageFrame,outer:Boolean):Int {
                assertEquals(width,other.width)
                assertEquals(height,other.height)
                var sum=0
                for(y in 0 until height) for(x in 0 until width) {
                    val edge=x<width/8 || x>=width*7/8
                    if(edge!=outer) continue
                    val index=y*width+x
                    val a=pixels[index]
                    val b=other.pixels[index]
                    val delta=kotlin.math.abs(Color.red(a)-Color.red(b))+
                        kotlin.math.abs(Color.green(a)-Color.green(b))+
                        kotlin.math.abs(Color.blue(a)-Color.blue(b))
                    if(delta>=18) sum++
                }
                return sum
            }
        }
        data class Markers(val primary:Int,val companion:Int,val wrongLeft:Int,val wrongRight:Int,
            val previousRight:Int) {
            fun assertCorrect(source:String) {
                assertTrue("$source slot markers: $this",
                    primary>=96 && companion>=96 && wrongLeft<24 && wrongRight<24)
            }
        }
        fun markers(bitmap:Bitmap,wanted:Int):Markers {
            var primary=0
            var companion=0
            var wrongLeft=0
            var wrongRight=0
            var previousRight=0
            for(y in 0 until bitmap.height) for(x in 0 until bitmap.width) {
                val pixel=bitmap.getPixel(x,y)
                val r=Color.red(pixel)
                val g=Color.green(pixel)
                val b=Color.blue(pixel)
                val magenta=r>=105 && b>=105 && g+30<minOf(r,b)
                val cyan=g>=105 && b>=105 && r+30<minOf(g,b)
                val green=g>=105 && maxOf(r,b)+30<g
                val other=if(wanted==Color.GREEN) green else cyan
                if(x<bitmap.width/2) {
                    if(magenta) primary++
                    if(other) wrongLeft++
                } else {
                    if(other) companion++
                    if(magenta) wrongRight++
                    if(if(wanted==Color.GREEN) cyan else green) previousRight++
                }
            }
            return Markers(primary,companion,wrongLeft,wrongRight,previousRight)
        }
        var lastPresented:Pair<FixedStageActivity,Long>?=null
        fun preview(wanted:Int,ratio:Double?=null,scrollToPreview:Boolean=true):StageFrame {
            val label=context.getString(R.string.stage_preview_description)
            val owner=checkNotNull(active.get()) { "No resumed stage Activity" }
            val revision=FixedStageRevision.of(loadStage())
            val idleAction=context.getString(R.string.stage_back_projects)
            val receipt=AtomicReference<FixedStageDraw?>()
            var proof="waiting-for-image"
            var acceptedReveals=0
            var nextReveal=0L
            actions.waitFor("a committed preview for the exact saved stage revision and its real visible bounds",
                detail={ "$proof backwardScrolls=$acceptedReveals" }) {
                val image=actions.label(label)
                val idle=actions.label(idleAction)?.isEnabled==true
                val screen=image?.let { Rect().also(it::getBoundsInScreen) }
                var needsReveal=false
                instrument.runOnMainSync {
                    val shown=owner.currentPreviewDraw()
                    when {
                        active.get()!==owner || !owner.hasWindowFocus() -> proof="owned-window-not-focused"
                        shown==null -> proof="draw-not-committed imageVisible=${image!=null} editorIdle=$idle"
                        shown.frame.revision!=revision -> proof="different-saved-revision"
                        screen==null || !idle -> {
                            proof="committed-draw-awaiting-visible-image imageVisible=${screen!=null} backVisibleEnabled=$idle"
                            needsReveal=true
                        }
                        else -> {
                            val decor=owner.window.decorView
                            val screenOrigin=IntArray(2)
                            decor.getLocationOnScreen(screenOrigin)
                            val native=Rect(shown.boundsInWindow).apply { offset(screenOrigin[0],screenOrigin[1]) }
                            val visible=Rect()
                            val fullyVisible=decor.getGlobalVisibleRect(visible) && visible.contains(native)
                            val boundsMatch=native==screen
                            val largeEnough=native.width()>=100 && native.height()>=72
                            proof="drawn-window fullyVisible=$fullyVisible boundsMatch=$boundsMatch sizeOK=$largeEnough"
                            if(fullyVisible && boundsMatch && largeEnough) receipt.set(shown)
                            else if(!fullyVisible) needsReveal=true
                        }
                    }
                }
                val now=SystemClock.elapsedRealtime()
                if(scrollToPreview && needsReveal && acceptedReveals<5 && now>=nextReveal) {
                    // Observe the newly committed focused editor before scrolling.
                    // Persisted storage alone can race the Compose re-layout.
                    if(actions.scrollBackward()) acceptedReveals++
                    nextReveal=now+500L
                }
                receipt.get()!=null
            }
            val shown=checkNotNull(receipt.get())
            lastPresented?.let { (previous,generation) ->
                if(previous===owner) assertTrue("A previous Stage render generation was reused",
                    shown.frame.generation>generation)
            }
            lastPresented=owner to shown.frame.generation
            if(Build.VERSION.SDK_INT>=29) assertTrue("API 29+ must witness an actual queued Window frame",shown.queued)
            val crop=shown.boundsInWindow
            if(ratio!=null) assertEquals("Rendered stage preview aspect",ratio,crop.width().toDouble()/crop.height(),0.06)

            // Independently verify what actually came back from the editor's offscreen Filament
            // readback. The Window capture below must still prove the same slot colors on-screen.
            val raw=Bitmap.createScaledBitmap(shown.frame.bitmap,256,160,true)
            val sourceMarkers=try { markers(raw,wanted) } finally { if(raw!==shown.frame.bitmap) raw.recycle() }
            sourceMarkers.assertCorrect("Offscreen render generation ${shown.frame.generation}")
            val bitmap=Bitmap.createBitmap(256,160,Bitmap.Config.ARGB_8888)
            val delivered=CountDownLatch(1)
            val status=AtomicInteger(-1)
            try {
                instrument.runOnMainSync {
                    check(active.get()===owner && owner.hasWindowFocus() && owner.currentPreviewDraw()===shown) {
                        "Stage draw changed before PixelCopy"
                    }
                    require(crop.left>=0 && crop.top>=0 &&
                        crop.right<=owner.window.decorView.width && crop.bottom<=owner.window.decorView.height)
                    PixelCopy.request(owner.window,Rect(crop),bitmap,{ value -> status.set(value); delivered.countDown() },
                        Handler(Looper.getMainLooper()))
                }
                assertTrue("Window PixelCopy did not return",delivered.await(12,TimeUnit.SECONDS))
                assertEquals(PixelCopy.SUCCESS,status.get())
                markers(bitmap,wanted).assertCorrect("Window PixelCopy generation ${shown.frame.generation}; crop=$crop source=$sourceMarkers")
                val pixels=IntArray(bitmap.width*bitmap.height)
                bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
                return StageFrame(pixels,bitmap.width,bitmap.height,crop.width(),crop.height())
            } finally { bitmap.recycle() }
        }

        app.registerActivityLifecycleCallbacks(resumed)
        instrument.addMonitor(monitor)
        instrument.addMonitor(galleryMonitor)
        val launch=Intent(context,MainActivity::class.java).putExtra("studio_test_project",singleId)
        var rotated=false
        data class GalleryRow(val uri:Uri,val name:String,val pending:Boolean)
        @Suppress("DEPRECATION") // MediaStore.setIncludePending is the Android 10 fallback.
        fun galleryRows():Set<GalleryRow> {
            if(Build.VERSION.SDK_INT<29) return emptySet()
            val resolver=context.contentResolver
            val collection=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val id=MediaStore.Images.Media._ID
            val name=MediaStore.Images.Media.DISPLAY_NAME
            val pending=MediaStore.Images.Media.IS_PENDING
            val columns=arrayOf(id,name,pending)
            val selection="$name LIKE ?"
            val args=arrayOf("AndroidMocks-Stage-%")
            val cursor=if(Build.VERSION.SDK_INT>=30) {
                val params=Bundle().apply {
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING,MediaStore.MATCH_INCLUDE)
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION,selection)
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,args)
                }
                resolver.query(collection,columns,params,null)
            } else resolver.query(MediaStore.setIncludePending(collection),columns,selection,args,null)
            return checkNotNull(cursor).use { rows ->
                buildSet {
                    while(rows.moveToNext()) add(GalleryRow(ContentUris.withAppendedId(collection,rows.getLong(0)),
                        rows.getString(1),rows.getInt(2)!=0))
                }
            }
        }
        fun galleryBytes(row:GalleryRow):ByteArray =
            checkNotNull(context.contentResolver.openInputStream(row.uri)).use { it.readBytes() }
        val beforeGallery=galleryRows()
        try {
            val begin=store.createFixedStage(templateId).get(15,TimeUnit.SECONDS)
            val template=store.editFixedStage(FixedStageRevision.of(begin),
                FixedStageEdit.Appearance(FixedStageAppearance(com.androidmocks.model.StudioLighting.EDGE,
                    com.androidmocks.model.StudioBackground.GRADIENT_AMBER,null,
                    com.androidmocks.model.StillAspect.LANDSCAPE))).get(15,TimeUnit.SECONDS)
            val magenta=photo(Color.MAGENTA)
            val cyan=photo(Color.CYAN)
            val green=photo(Color.GREEN)
            ActivityScenario.launch<MainActivity>(launch).use {
                click(R.string.project_list)
                val singleBefore=manifest(singleId).readBytes()
                click(R.string.stage_library)
                actions.waitFor("stage library Activity") { active.get()?.hasWindowFocus()==true }
                actions.enterText(stageId)
                click(R.string.stage_create)
                actions.waitFor("durable v8 named project") { manifest(stageId).isFile }

                val blank=manifest(stageId).readBytes()
                actions.waitFor("both pickers above the Stage preview without scrolling") {
                    val primary=actions.label(context.getString(R.string.stage_pick_primary))
                    val companion=actions.label(context.getString(R.string.stage_pick_companion))
                    val preview=actions.label(context.getString(R.string.stage_preview_description))
                    primary?.isVisibleToUser==true && companion?.isVisibleToUser==true && preview?.isVisibleToUser==true &&
                        listOf(primary,companion).all { node ->
                            Rect().also(node::getBoundsInScreen).bottom<=Rect().also(preview::getBoundsInScreen).top
                        }
                }
                select(R.string.stage_pick_primary,null)
                actions.waitFor("the primary picker action to be available again") {
                    actions.label(context.getString(R.string.stage_pick_primary))?.isEnabled==true
                }
                assertArrayEquals(blank,manifest(stageId).readBytes())
                select(R.string.stage_pick_primary,magenta)
                actions.waitFor("primary durable upload") { loadStage().screenMedia?.sha256==magenta.digest }
                assertNull(loadStage().stageCompanion?.screenMedia)
                select(R.string.stage_pick_companion,cyan)
                actions.waitFor("independent companion upload") { loadStage().stageCompanion?.screenMedia?.sha256==cyan.digest }
                assertEquals(magenta.digest,loadStage().screenMedia?.sha256)
                preview(Color.CYAN)

                select(R.string.stage_pick_companion,green)
                actions.waitFor("companion-only replacement") { loadStage().stageCompanion?.screenMedia?.sha256==green.digest }
                assertEquals(magenta.digest,loadStage().screenMedia?.sha256)
                val beforePixels=preview(Color.GREEN)
                val beforeLook=loadStage()
                click(R.string.light_warm)
                actions.waitFor("warm Stage light persisted") {
                    loadStage().scene.lighting==com.androidmocks.model.StudioLighting.WARM
                }
                val litPixels=preview(Color.GREEN)
                assertEquals("Lighting updates within the same measured Stage width",beforePixels.viewWidth,litPixels.viewWidth)
                assertEquals("Lighting updates within the same measured Stage height",beforePixels.viewHeight,litPixels.viewHeight)
                assertTrue("A different lighting preset must change actual Studio pixels",
                    beforePixels.changed(litPixels,outer=false)>=48)
                actions.click(context.getString(R.string.gradient_slate),revealExactTarget=true)
                actions.waitFor("Stage gradient persisted") {
                    loadStage().scene.background==com.androidmocks.model.StudioBackground.GRADIENT_SLATE
                }
                val backdropPixels=preview(Color.GREEN)
                assertTrue("The selected backdrop must change real edge pixels",
                    litPixels.changed(backdropPixels,outer=true)>=128)
                click(R.string.ratio_landscape)
                actions.waitFor("Stage landscape frame persisted") {
                    loadStage().stillExport.aspect==com.androidmocks.model.StillAspect.LANDSCAPE
                }
                val withLook=loadStage()
                assertEquals(beforeLook.screenMedia,withLook.screenMedia)
                assertEquals(beforeLook.stageCompanion,withLook.stageCompanion)
                assertEquals(beforeLook.scene.camera,withLook.scene.camera)
                val saved=manifest(stageId).readBytes()
                preview(Color.GREEN,16.0/9.0)

                val portrait=checkNotNull(active.get())
                assertTrue("rotate the emulator display",
                    automation.setRotation(UiAutomation.ROTATION_FREEZE_90))
                rotated=true
                actions.waitFor("a new focused landscape stage Activity") {
                    active.get()?.let { next -> next!==portrait && next.hasWindowFocus() &&
                        next.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE }==true
                }
                assertArrayEquals(saved,manifest(stageId).readBytes())
                val landscape=checkNotNull(active.get())
                assertTrue("restore portrait display",automation.setRotation(UiAutomation.ROTATION_FREEZE_0))
                actions.waitFor("a new focused portrait stage Activity") {
                    active.get()?.let { next -> next!==landscape && next.hasWindowFocus() &&
                        next.resources.configuration.orientation==Configuration.ORIENTATION_PORTRAIT }==true
                }
                preview(Color.GREEN,16.0/9.0)
                click(R.string.stage_back_projects)
                actions.click(stageId)
                preview(Color.GREEN,16.0/9.0)

                assertEquals("The real controls must launch exactly four picker requests",4,starts.get())
                assertArrayEquals(saved,manifest(stageId).readBytes())
                actions.scrollToTop()
                click(R.string.stage_look_reuse)
                actions.waitForVisible(templateId)
                val revisedTemplate=store.editFixedStage(FixedStageRevision.of(template),
                    FixedStageEdit.Light(com.androidmocks.model.StudioLighting.NEUTRAL)).get(15,TimeUnit.SECONDS)
                val templateBytes=manifest(templateId).readBytes()
                actions.click(templateId)
                actions.waitForVisible(context.getString(R.string.stage_look_unavailable))
                assertArrayEquals("A stale template must not change the destination",saved,manifest(stageId).readBytes())
                assertNull("A rejected chooser must not offer its stale choices again",actions.label(templateId))
                click(R.string.stage_look_reload)
                actions.click(templateId)
                actions.waitFor("saved appearance copied to the selected project only") {
                    FixedStageAppearance.of(loadStage())==FixedStageAppearance.of(revisedTemplate)
                }
                val copied=loadStage()
                assertEquals(withLook.screenMedia,copied.screenMedia)
                assertEquals(withLook.stageCompanion,copied.stageCompanion)
                assertEquals(withLook.scene.camera,copied.scene.camera)
                assertArrayEquals(templateBytes,manifest(templateId).readBytes())
                // The chooser may still have OS focus immediately after the store
                // commits. Do not try to scroll that transient window. The app
                // must return to its visible preview unassisted, then prove pixels.
                preview(Color.GREEN,16.0/9.0,scrollToPreview=false)
                val copiedBytes=manifest(stageId).readBytes()
                if(Build.VERSION.SDK_INT>=29) {
                    gallerySelection(R.string.stage_png_square,R.string.stage_png_story,R.string.stage_png_landscape)
                    click(R.string.stage_gallery_save)
                    actions.waitFor("three published Gallery files") {
                        (galleryRows()-beforeGallery).count { !it.pending }==3
                    }
                    actions.waitForVisible(context.getString(R.string.stage_gallery_saved,3))
                    val rows=galleryRows()-beforeGallery
                    assertEquals("Only the three visible PNGs may remain",3,rows.size)
                    val firstContents=rows.associateWith(::galleryBytes)
                    for(choice in FixedStageStillFrame.defaultSelection) {
                        val row=rows.single { it.name.endsWith("-${choice.name.lowercase(java.util.Locale.ROOT)}.png") }
                        assertFalse("Published image is still pending",row.pending)
                        val png=firstContents.getValue(row)
                        val bitmap=checkNotNull(BitmapFactory.decodeByteArray(png,0,png.size))
                        try {
                            assertEquals(choice.size.width,bitmap.width)
                            assertEquals(choice.size.height,bitmap.height)
                            val sample=Bitmap.createScaledBitmap(bitmap,256,160,true)
                            try { markers(sample,Color.GREEN).assertCorrect("Gallery ${choice.name}") }
                            finally { if(sample!==bitmap) sample.recycle() }
                        } finally { bitmap.recycle() }
                    }
                    actions.click(context.getString(R.string.stage_gallery_open,context.getString(R.string.stage_png_square)))
                    actions.waitFor("the real Open handoff to the exact verified Gallery URI") { openedGallery.get()!=null }
                    val opened=checkNotNull(openedGallery.get())
                    assertEquals(rows.single { it.name.endsWith("-square.png") }.uri,opened.data)
                    assertTrue(opened.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION!=0)
                    actions.scrollToTop()
                    click(R.string.stage_png_story)
                    gallerySelection(R.string.stage_png_square,R.string.stage_png_landscape)
                    click(R.string.stage_png_landscape)
                    gallerySelection(R.string.stage_png_square)
                    click(R.string.stage_gallery_save)
                    actions.waitFor("one additional published Gallery file") {
                        (galleryRows()-beforeGallery-rows).any { !it.pending }
                    }
                    actions.waitForVisible(context.getString(R.string.stage_gallery_saved,1))
                    val again=galleryRows()-beforeGallery-rows
                    assertEquals("Second publication needs an independent row",1,again.size)
                    val new=again.single()
                    assertTrue(new.name.endsWith("-square.png"))
                    assertFalse(new.pending)
                    assertFalse(rows.any { it.uri==new.uri || it.name==new.name })
                    for((row,bytes) in firstContents) assertArrayEquals(bytes,galleryBytes(row))
                    val againBytes=galleryBytes(new)
                    // Panorama is opt-in. The older three default outputs and
                    // standalone re-export must stay byte-for-byte unchanged.
                    actions.scrollToTop()
                    click(R.string.stage_png_square)
                    actions.waitForVisible(context.getString(R.string.stage_gallery_no_selection))
                    click(R.string.stage_png_panorama)
                    gallerySelection(R.string.stage_png_panorama)
                    click(R.string.stage_gallery_save)
                    actions.waitFor("one independently published panoramic PNG") {
                        (galleryRows()-beforeGallery-rows-again).count { !it.pending }==1
                    }
                    actions.waitForVisible(context.getString(R.string.stage_gallery_saved,1))
                    val panorama=(galleryRows()-beforeGallery-rows-again).single()
                    assertTrue("Only the selected panorama may publish, got ${panorama.name}",
                        panorama.name.endsWith("-panorama.png"))
                    assertFalse(panorama.pending)
                    val bytes=galleryBytes(panorama)
                    val panoramic=checkNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size))
                    try {
                        assertEquals(1008,panoramic.width)
                        assertEquals(432,panoramic.height)
                        val sample=Bitmap.createScaledBitmap(panoramic,256,160,true)
                        try { markers(sample,Color.GREEN).assertCorrect("Panoramic Gallery") }
                        finally { if(sample!==panoramic) sample.recycle() }
                    } finally { panoramic.recycle() }
                    for((row,original) in firstContents) assertArrayEquals(original,galleryBytes(row))
                    assertArrayEquals(againBytes,galleryBytes(new))
                } else {
                    actions.waitForVisible(context.getString(R.string.stage_gallery_unavailable))
                    assertNull("Unsupported platform exposes no save action",
                        actions.label(context.getString(R.string.stage_gallery_save)))
                    assertNull("Unsupported platform exposes no panoramic format",
                        actions.label(context.getString(R.string.stage_png_panorama)))
                }
                assertArrayEquals(copiedBytes,manifest(stageId).readBytes())
                assertArrayEquals(templateBytes,manifest(templateId).readBytes())
                assertArrayEquals(singleBefore,manifest(singleId).readBytes())
            }
        } finally {
            if(rotated) automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
            active.get()?.let { activity -> instrument.runOnMainSync { activity.finish() } }
            instrument.removeMonitor(monitor)
            instrument.removeMonitor(galleryMonitor)
            app.unregisterActivityLifecycleCallbacks(resumed)
            service.flags=previousFlags
            automation.serviceInfo=service
            files.forEach(cache::discard)
            for(row in galleryRows()-beforeGallery) context.contentResolver.delete(row.uri,null,null)
            for(id in listOf(stageId,singleId,templateId)) if(manifest(id).exists())
                store.delete(id).get(15,TimeUnit.SECONDS)
        }
    }

    @Test fun stageLibraryCopiesTwoDeviceProjectAndSavesOnlyTheChosenThirdScreen() {
        val instr=InstrumentationRegistry.getInstrumentation()
        val context=instr.targetContext
        val store=(context.applicationContext as StudioApplication).projectStore
        val key=UUID.randomUUID().toString().take(10)
        val pairId="ui-pair-$key"
        val trioId="ui-trio-$key"
        val root=File(context.filesDir,"studio/projects")
        fun manifest(id:String)=File(root,"$id/project.json")
        fun load(id:String)=(store.load(id).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value
        val cache=StillShareCache(context.cacheDir)
        val bitmap=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888)
        val bytes=try {
            // No placeholder texture quadrant is saturated magenta.
            bitmap.eraseColor(Color.MAGENTA)
            ByteArrayOutputStream().use { out ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,out))
                out.toByteArray()
            }
        } finally { bitmap.recycle() }
        val file=cache.stage(StillFormat.PNG,bytes,System.currentTimeMillis())
        val uri=FileProvider.getUriForFile(context,"${context.packageName}.still-shares",file)
        val digest=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val picked=AtomicInteger()
        val request=ActivityResultContracts.OpenDocument().createIntent(context,arrayOf("image/png","image/jpeg","image/webp"))
        val monitor=object:Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                if(intent.action!=request.action || intent.type!=request.type) return null
                picked.incrementAndGet()
                return Instrumentation.ActivityResult(Activity.RESULT_OK,Intent().setData(uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
        }
        val actions=OwnedStageActions(instr.uiAutomation,context.packageName)
        fun click(id:Int)=actions.click(context.getString(id))
        instr.addMonitor(monitor)
        try {
            store.createFixedStage(pairId).get(10,TimeUnit.SECONDS)
            val original=manifest(pairId).readBytes()
            ActivityScenario.launch(FixedStageActivity::class.java).use { scenario ->
                actions.click(pairId)
                click(R.string.stage_trio_copy)
                actions.enterText(trioId)
                click(R.string.stage_trio_copy_save)
                actions.waitFor("a separately persisted three-device copy") { manifest(trioId).isFile }
                assertNull(load(trioId).stageThird?.screenMedia)

                data class Presented(val draw:FixedStageDraw,val composed:IntArray)
                fun presented(revision:FixedStageRevision):Presented {
                    val witnessed=AtomicReference<FixedStageDraw>()
                    var reveals=0
                    var nextReveal=0L
                    actions.waitFor("an exact fully visible view of the three-device revision") {
                        var clipped=false
                        scenario.onActivity { activity ->
                            val draw=activity.currentPreviewDraw()
                            val decor=activity.window.decorView
                            val bounds=draw?.boundsInWindow
                            if(draw?.frame?.revision==revision && activity.hasWindowFocus() && bounds!=null) {
                                if(bounds.left>=0 && bounds.top>=0 && bounds.right<=decor.width && bounds.bottom<=decor.height)
                                    witnessed.set(draw)
                                else clipped=true
                            }
                        }
                        val now=SystemClock.elapsedRealtime()
                        if(clipped && reveals<5 && now>=nextReveal) {
                            if(actions.scrollBackward()) reveals++
                            nextReveal=now+500L
                        }
                        witnessed.get()!=null
                    }
                    val draw=checkNotNull(witnessed.get())
                    val frame=draw.frame.bitmap
                    val window=Bitmap.createBitmap(frame.width,frame.height,Bitmap.Config.ARGB_8888)
                    val done=CountDownLatch(1)
                    val status=AtomicInteger(-1)
                    try {
                        scenario.onActivity { activity ->
                            check(activity.hasWindowFocus() && activity.currentPreviewDraw()===draw)
                            PixelCopy.request(activity.window,Rect(draw.boundsInWindow),window,
                                { code -> status.set(code); done.countDown() },Handler(Looper.getMainLooper()))
                        }
                        assertTrue("Three-device Window PixelCopy completed",done.await(12,TimeUnit.SECONDS))
                        assertEquals(PixelCopy.SUCCESS,status.get())
                        return Presented(draw,IntArray(window.width*window.height).also {
                            window.getPixels(it,0,window.width,0,0,window.width,window.height)
                        })
                    } finally { window.recycle() }
                }

                val before=presented(FixedStageRevision.of(load(trioId)))
                click(R.string.stage_pick_third)
                actions.waitFor("only the third screen saves the selected photo") {
                    load(trioId).stageThird?.screenMedia?.sha256==digest
                }
                val saved=load(trioId)
                assertNull(saved.screenMedia)
                assertNull(saved.stageCompanion?.screenMedia)
                assertArrayEquals(original,manifest(pairId).readBytes())
                assertEquals(1,picked.get())
                val after=presented(FixedStageRevision.of(saved))
                assertTrue(after.draw.frame.generation>before.draw.frame.generation)
                val size=after.draw.frame.bitmap
                assertEquals(before.draw.frame.bitmap.width,size.width)
                assertEquals(before.draw.frame.bitmap.height,size.height)
                var oldMagenta=0
                var upperMagenta=0
                var upperChanges=0
                var newLowerMagenta=0
                fun magenta(color:Int):Boolean =
                    Color.red(color)>=105 && Color.blue(color)>=105 &&
                        Color.green(color)+30<minOf(Color.red(color),Color.blue(color))
                for(y in 0 until size.height) for(x in 0 until size.width) {
                    val i=y*size.width+x
                    val prior=before.composed[i]
                    val next=after.composed[i]
                    if(magenta(prior)) oldMagenta++
                    if(y<size.height/2) {
                        if(magenta(next)) upperMagenta++
                        val delta=kotlin.math.abs(Color.red(prior)-Color.red(next))+
                            kotlin.math.abs(Color.green(prior)-Color.green(next))+
                            kotlin.math.abs(Color.blue(prior)-Color.blue(next))
                        if(delta>=42) upperChanges++
                    } else if(magenta(next) && !magenta(prior)) newLowerMagenta++
                }
                assertTrue("Only the third lane may gain the selected screen; marker baseline=$oldMagenta upper=$upperMagenta upperChanges=$upperChanges bottom=$newLowerMagenta",
                    oldMagenta<24 && upperMagenta<24 && upperChanges<35 && newLowerMagenta>180)
                click(R.string.stage_back_projects)
                actions.click(trioId)
                val reopened=presented(FixedStageRevision.of(saved))
                assertTrue("Reopening must present a fresh render",reopened.draw.frame.generation>after.draw.frame.generation)
                actions.waitForVisible(context.getString(R.string.stage_pick_third),backward=true)
                assertEquals(saved,load(trioId))
                assertArrayEquals(original,manifest(pairId).readBytes())
            }
        } finally {
            instr.removeMonitor(monitor)
            cache.discard(file)
            for(id in listOf(trioId,pairId)) if(manifest(id).exists()) store.delete(id).get(15,TimeUnit.SECONDS)
        }
    }

    internal class OwnedStageActions(private val ui:UiAutomation,private val pkg:String) {
        private fun root()=ui.rootInActiveWindow?.takeIf { it.packageName?.toString()==pkg }

        private fun nodes(root:AccessibilityNodeInfo):List<AccessibilityNodeInfo> {
            val queue=ArrayDeque<AccessibilityNodeInfo>()
            val out=mutableListOf<AccessibilityNodeInfo>()
            queue.add(root)
            while(queue.isNotEmpty() && out.size<500) {
                val node=queue.removeFirst()
                if(node.packageName?.toString()==pkg && node.windowId==root.windowId) out.add(node)
                for(i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
            }
            return out
        }

        private fun AccessibilityNodeInfo.matchesLabel(text:String):Boolean =
            this.text?.toString()==text || contentDescription?.toString()==text

        fun label(text:String):AccessibilityNodeInfo? =
            root()?.let { visibleLabel(it,text) }

        private fun visibleLabel(active:AccessibilityNodeInfo,text:String):AccessibilityNodeInfo? =
            nodes(active).singleOrNull { it.isVisibleToUser && it.matchesLabel(text) }

        fun waitFor(reason:String,detail:(()->String)?=null,ready:()->Boolean) {
            val until=SystemClock.elapsedRealtime()+22_000L
            do { if(ready()) return; SystemClock.sleep(80) } while(SystemClock.elapsedRealtime()<until)
            fail("Missing $reason; Studio owns foreground=${root()!=null}" +
                (detail?.let { "; ${it()}" } ?: ""))
        }

        fun enterText(text:String) {
            waitFor("one editable stage name field") {
                val edit=root()?.let(::nodes)?.filter { it.isVisibleToUser && it.isEnabled && it.isEditable }
                    ?.singleOrNull() ?: return@waitFor false
                edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text)
                })
            }
        }

        fun waitForVisible(text:String,backward:Boolean=false) {
            var scrolled=0
            var nextScroll=SystemClock.elapsedRealtime()+300L
            waitFor("visible receipt '$text'") {
                if(label(text)!=null) return@waitFor true
                val active=root()
                val now=SystemClock.elapsedRealtime()
                if(active!=null && scrolled<6 && now>=nextScroll &&
                    scroll(active,if(backward) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                        else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                    scrolled++
                    nextScroll=now+420L
                }
                false
            }
        }

        fun click(text:String,revealExactTarget:Boolean=false,allowScroll:Boolean=true) {
            var accepted=false
            var scrolled=0
            var requestedExactReveal=false
            var nextScroll=SystemClock.elapsedRealtime()+600L
            var revealResult="none"
            waitFor("fresh visible action '$text'",detail={ "scrollActions=$scrolled reveal=$revealResult" }) {
                val active=root()
                val l=active?.let { visibleLabel(it,text) }
                if(l!=null && active!=null && active.windowId==l.windowId) {
                    val candidate=generateSequence(l) { it.parent }.take(4).firstOrNull {
                        it.windowId==active.windowId && it.packageName?.toString()==pkg &&
                        it.isVisibleToUser && it.isEnabled &&
                        it.actionList.any { action -> action.id==AccessibilityNodeInfo.ACTION_CLICK }
                    }
                    if(candidate!=null && candidate.refresh()) {
                        accepted=candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        // Do not submit a second click after Android acknowledged one.
                        return@waitFor accepted
                    }
                }
                val now=SystemClock.elapsedRealtime()
                if(allowScroll && l==null && active!=null && scrolled<5 && now>=nextScroll) {
                    // Prefer Android's targeted reveal when the actual node can
                    // be seen in the owned hierarchy, but never click it hidden.
                    val targeted=revealExactTarget && !requestedExactReveal && revealHiddenLabel(active,text)
                    if(targeted) requestedExactReveal=true
                    val moved=targeted || scroll(active,AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    revealResult=when {
                        targeted -> "exact-node"
                        moved -> "forward-page"
                        else -> "unavailable"
                    }
                    if(moved) scrolled++
                    nextScroll=now+500L
                }
                false
            }
            assertTrue(accepted)
        }

        private fun revealHiddenLabel(active:AccessibilityNodeInfo,text:String):Boolean {
            val hidden=nodes(active).singleOrNull { !it.isVisibleToUser && it.matchesLabel(text) } ?: return false
            val action=AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id
            return generateSequence(hidden) { it.parent }.take(4).firstOrNull { node ->
                node.windowId==active.windowId && node.packageName?.toString()==pkg &&
                    node.actionList.any { it.id==action }
            }?.let { it.refresh() && it.performAction(action) } ?: false
        }

        private fun scroll(active:AccessibilityNodeInfo,action:Int):Boolean = nodes(active).firstOrNull {
            it.isVisibleToUser && it.isScrollable && it.actionList.any { available -> available.id==action }
        }?.performAction(action) ?: false

        fun scrollBackward():Boolean = root()?.let {
            scroll(it,AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        } ?: false

        fun scrollToTop() {
            repeat(5) {
                val active=root() ?: return
                if(!scroll(active,AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return
                SystemClock.sleep(220L)
            }
        }
    }
}
