package com.androidmocks.app

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
        fun preview(wanted:Int,ratio:Double?=null):StageFrame {
            actions.scrollToTop()
            val label=context.getString(R.string.stage_preview_description)
            val owner=checkNotNull(active.get()) { "No resumed stage Activity" }
            val revision=FixedStageRevision.of(loadStage())
            val idleAction=context.getString(R.string.stage_back_projects)
            val receipt=AtomicReference<FixedStageDraw?>()
            var proof="waiting-for-image"
            actions.waitFor("a committed preview for the exact saved stage revision and its real visible bounds",
                detail={ proof }) {
                val image=actions.label(label)
                val idle=actions.label(idleAction)?.isEnabled==true
                val screen=image?.let { Rect().also(it::getBoundsInScreen) }
                instrument.runOnMainSync {
                    val shown=owner.currentPreviewDraw()
                    when {
                        active.get()!==owner || !owner.hasWindowFocus() -> proof="owned-window-not-focused"
                        shown==null -> proof="draw-not-committed imageVisible=${image!=null} editorIdle=$idle"
                        shown.frame.revision!=revision -> proof="different-saved-revision"
                        screen==null || !idle -> proof="committed-draw-awaiting-visible-image editorIdle=$idle"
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
                        }
                    }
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
        val launch=Intent(context,MainActivity::class.java).putExtra("studio_test_project",singleId)
        var rotated=false
        try {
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
                click(R.string.gradient_slate)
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
                assertArrayEquals(singleBefore,manifest(singleId).readBytes())
            }
        } finally {
            if(rotated) automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
            active.get()?.let { activity -> instrument.runOnMainSync { activity.finish() } }
            instrument.removeMonitor(monitor)
            app.unregisterActivityLifecycleCallbacks(resumed)
            service.flags=previousFlags
            automation.serviceInfo=service
            files.forEach(cache::discard)
            for(id in listOf(stageId,singleId)) if(manifest(id).exists())
                store.delete(id).get(15,TimeUnit.SECONDS)
        }
    }

    private class OwnedStageActions(private val ui:UiAutomation,private val pkg:String) {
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

        fun label(text:String):AccessibilityNodeInfo? = root()?.let(::nodes)?.filter {
            it.isVisibleToUser && (it.text?.toString()==text || it.contentDescription?.toString()==text)
        }?.singleOrNull()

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

        fun click(text:String) {
            var accepted=false
            var scrolled=0
            var nextScroll=SystemClock.elapsedRealtime()+600L
            waitFor("fresh visible action '$text'") {
                val l=label(text)
                val active=root()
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
                if(l==null && active!=null && scrolled<5 && now>=nextScroll &&
                    scroll(active,AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                    scrolled++
                    nextScroll=now+500L
                }
                false
            }
            assertTrue(accepted)
        }

        private fun scroll(active:AccessibilityNodeInfo,action:Int):Boolean = nodes(active).firstOrNull {
            it.isVisibleToUser && it.isScrollable && it.actionList.any { available -> available.id==action }
        }?.performAction(action) ?: false

        fun scrollToTop() {
            repeat(5) {
                val active=root() ?: return
                if(!scroll(active,AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return
                SystemClock.sleep(220L)
            }
        }
    }
}
