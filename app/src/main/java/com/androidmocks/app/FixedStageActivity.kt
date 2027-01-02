package com.androidmocks.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.core.graphics.createBitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.Stroke
import com.androidmocks.model.SceneLightDirection
import kotlin.math.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.androidmocks.model.ScreenFit
import com.androidmocks.model.StageCinemaEasing
import com.androidmocks.model.StageCinemaMotionPreset
import com.androidmocks.model.StageCinemaTrack
import com.androidmocks.model.StillAspect
import com.androidmocks.model.StudioBackground
import com.androidmocks.model.StudioLighting
import com.androidmocks.model.StillPixels
import com.androidmocks.model.StudioDevice
import java.util.concurrent.Future
import kotlin.math.roundToInt

/** Isolated Stage still workflow. It never opens or exports through the v7 editor. */
class FixedStageActivity:ComponentActivity() {
    private data class Pick(val revision:FixedStageRevision,val slot:FixedStageSlot)
    private val store by lazy { ProjectStore.get(this) }
    private var listing by mutableStateOf(emptyList<String>())
    private var listingLoaded by mutableStateOf(false)
    private var document by mutableStateOf<ProjectDocument?>(null)
    private var preview by mutableStateOf<FixedStageFrame?>(null)
    private var pickGeometry:Pair<Long,FixedStageScreenPicker>?=null
    private var previewAspect by mutableFloatStateOf(0f)
    private var cinemaPercent by mutableIntStateOf(0)
    private var cinemaRevealGeneration by mutableStateOf<Long?>(null)
    private var finishedRevealGeneration:Long?=null
    internal fun previewAcceptsTouch(frame:FixedStageFrame):Boolean =
        currentPreviewDraw()?.frame===frame && pickGeometry?.first==frame.generation &&
            document?.let { FixedStageRevision.of(it)==frame.revision }==true && active() &&
            (cinemaRevealGeneration!=frame.generation || finishedRevealGeneration==frame.generation)

    private val presentation=FixedStagePresentation<FixedStageDraw>()
    private var previewBounds by mutableStateOf<Rect?>(null)

    internal fun currentPreviewDraw():FixedStageDraw?=presentation.committed?.takeIf {
        it.frame===preview && it.boundsInWindow==previewBounds
    }

    // The emulator failure combines four separate proof boundaries. Report
    // only render status and geometry, never project names or image contents.
    internal fun describeCinemaPresentation():String {
        val ready=preview
        val committed=presentation.committed
        val drawn=currentPreviewDraw()
        val decor=window.decorView
        return "focus=${hasWindowFocus()} busy=$busy issue=$issue requested=$cinemaPercent " +
            "bitmap=${ready?.cinemaPercent} canvas=${decor.width}x${decor.height} " +
            "submitted=${committed?.frame?.cinemaPercent} current=${drawn?.frame?.cinemaPercent} " +
            "placement=$previewBounds submittedBounds=${committed?.boundsInWindow}"
    }

    private fun clearPreview(resetAspect:Boolean=false) {
        cinemaRevealGeneration=null
        finishedRevealGeneration=null
        presentation.target(null)
        preview=null
        pickGeometry=null
        if(resetAspect) {
            previewAspect=0f
            previewBounds=null
        }
    }
    private var busy by mutableStateOf(false)
    private var pending by mutableStateOf<Pick?>(null)
    private var issue by mutableIntStateOf(0)
    private var openedId by mutableStateOf<String?>(null)
    private var epoch=0L
    private var reading:ProviderPhotoRead<ProjectStore.ImportedPhoto>? by mutableStateOf(null)
    private var previewAborted by mutableStateOf(false)
    private var templateChoices by mutableStateOf<List<FixedStageLookSource>?>(null)
    private var templateFailure by mutableStateOf(false)
    private var lookHandoff by mutableIntStateOf(0)
    private var galleryRun:FixedStageGalleryRun? by mutableStateOf(null)
    private var galleryReceipt by mutableStateOf<FixedStageBatchProgress.State<GalleryStillIdentity>?>(null)
    private var galleryFrame by mutableIntStateOf(0)
    private var galleryCount by mutableIntStateOf(0)
    private var galleryStopping by mutableStateOf(false)
    private var galleryOpenFailed by mutableStateOf(false)
    private val pickImage=registerForActivityResult(ActivityResultContracts.OpenDocument(),::onPicked)

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val restored=savedInstanceState?.getString("stageId")
        val requestedId=savedInstanceState?.getString("pickId")
        val requestedDigest=savedInstanceState?.getString("pickDigest")
        val requestedSlot=savedInstanceState?.getString("pickSlot")?.let { raw ->
            FixedStageSlot.entries.firstOrNull { it.name==raw }
        }
        if(restored!=null && requestedId==restored && requestedDigest!=null && requestedSlot!=null)
            pending=Pick(FixedStageRevision(restored,requestedDigest),requestedSlot)
        if(restored==null) showLibrary() else open(restored,(savedInstanceState?.getInt("stageSample",0) ?: 0).coerceIn(0,100))
        setContent { StudioTheme { Screen() } }
    }

    override fun onSaveInstanceState(outState:Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("stageId",openedId)
        outState.putInt("stageSample",cinemaPercent)
        pending?.let {
            outState.putString("pickId",it.revision.id)
            outState.putString("pickDigest",it.revision.digest)
            outState.putString("pickSlot",it.slot.name)
        }
    }

    override fun onDestroy() {
        reading?.cancel(false)
        if(Build.VERSION.SDK_INT>=29) galleryRun?.cancel()
        super.onDestroy()
    }

    private fun available() = !isFinishing && !isDestroyed
    private fun active() = !busy && pending==null
    private fun <T:Any> await(task:Future<T>,@StringRes error:Int=R.string.stage_not_saved,
        onFailure:(()->Unit)?=null,done:(T)->Unit) {
        val expected=epoch
        Thread({
            val value=try { task.get() } catch (_:Exception) { null }
            runOnUiThread {
                if(available() && epoch==expected) {
                    if(value==null) {
                        busy=false
                        if(onFailure!=null) onFailure() else issue=error
                    } else done(value)
                }
            }
        },"FixedStageResult").start()
    }

    private fun showLibrary() {
        resetLookAndGallery()
        epoch++
        openedId=null
        cinemaPercent=0
        document=null
        clearPreview(resetAspect=true)
        issue=0
        listingLoaded=false
        busy=true
        await(store.listFixedStageIds()) { value -> listing=value; listingLoaded=true; busy=false }
    }

    private fun open(id:String,requestedPercent:Int=if(id==openedId) cinemaPercent else 0,
        revealCinemaFrame:Boolean=false) {
        resetLookAndGallery()
        val expected=++epoch
        if(openedId!=id) document=null
        clearPreview(resetAspect=openedId!=id)
        openedId=id
        issue=0
        busy=true
        await(store.loadFixedStageSnapshot(id)) { snapshot ->
            if(openedId!=id) return@await
            document=snapshot.document
            val sample=snapshot.document.stageCinema?.previewMark(requestedPercent) ?: 0
            cinemaPercent=sample
            if(previewAborted) {
                busy=false
                issue=R.string.stage_preview_error
                return@await
            }
            val frame=FixedStagePreview.frameSize(snapshot.document.stillExport.aspect)
            val revision=FixedStageRevision.of(snapshot.document)
            previewAspect=frame.width.toFloat()/frame.height
            val handler=Handler(Looper.getMainLooper())
            val timedOut=Runnable {
                if(available() && epoch==expected && busy) {
                    epoch++
                    busy=false
                    issue=R.string.stage_preview_error
                }
            }
            handler.postDelayed(timedOut,15_000L)
            try {
                FixedStagePreview.renderPickable(this,snapshot,frame,sample) { rgba,picker ->
                    handler.removeCallbacks(timedOut)
                    if(available() && epoch==expected && document==snapshot.document && openedId==id) {
                        try {
                            val bitmap=createBitmap(frame.width,frame.height,Bitmap.Config.ARGB_8888)
                            val row=IntArray(frame.width)
                            for(y in 0 until frame.height) {
                                StillPixels.rowToStraightArgb(rgba,frame,y,row)
                                bitmap.setPixels(row,0,frame.width,0,y,frame.width,1)
                            }
                            // Reveal only a fresh, successful user-requested
                            // seek, never the placeholder or a superseded draw.
                            cinemaRevealGeneration=expected.takeIf {
                                revealCinemaFrame && snapshot.document.stageCinema!=null
                            }
                            pickGeometry=expected to picker
                            preview=FixedStageFrame(expected,revision,bitmap,sample)
                        } catch (_:RuntimeException) { issue=R.string.stage_preview_error }
                        busy=false
                    }
                }
            } catch (fatal:NativeCleanupFailure) {
                // Do not reuse a failed native owner in this Activity.
                handler.removeCallbacks(timedOut)
                previewAborted=true
                busy=false
                issue=R.string.stage_preview_error
            } catch (_:RuntimeException) {
                handler.removeCallbacks(timedOut)
                busy=false
                issue=R.string.stage_preview_error
            }
        }
    }

    private fun resetLookAndGallery() {
        closeLooks()
        galleryReceipt=null
        galleryOpenFailed=false
    }

    private fun closeLooks() {
        templateChoices=null
        templateFailure=false
    }

    private fun listLooks(source:ProjectDocument) {
        if(!active() || document!=source) return
        issue=0
        templateFailure=false
        templateChoices=emptyList()
        busy=true
        await(store.listFixedStageLooks(source.projectId),onFailure={templateFailure=true}) {
            templateChoices=it
            busy=false
        }
    }

    private fun useLook(target:ProjectDocument,source:FixedStageLookSource) {
        if(!active() || document!=target || templateFailure || templateChoices?.contains(source)!=true) return
        issue=0
        busy=true
        // Keep the choice surface open until completion. A stale revision must
        // explain how to recover right where it was selected, not above the
        // current scroll position in the underlying editor.
        await(store.applyFixedStageLook(FixedStageRevision.of(target),source),onFailure={templateFailure=true}) {
            open(it.projectId)
            // The successful copy returns to its refreshed preview rather
            // than leaving the user down at the dismissed look chooser.
            lookHandoff++
        }
    }

    private fun saveStills(source:ProjectDocument,frames:List<FixedStageStillFrame>,retry:Boolean=false) {
        if(Build.VERSION.SDK_INT<29 || !active() || document!=source || previewAborted) return
        val frame=preview ?: return
        val revision=FixedStageRevision.of(source)
        if(frame.revision!=revision || frame.cinemaPercent!=cinemaPercent) return
        val resumed=galleryReceipt?.takeIf { retry && it.retry==frames }
        if(retry && resumed==null) return
        val batch=FixedStageStillBatch(revision,frames,cinemaPercent=frame.cinemaPercent,retainedSlides=resumed?.retainedSlides,retainedTiles=resumed?.retainedTiles)
        val preserve=resumed?.verified.orEmpty()
        galleryReceipt=null
        galleryOpenFailed=false
        galleryStopping=false
        galleryFrame=1
        galleryCount=frames.size
        busy=true
        val run=FixedStageGalleryRun(applicationContext,batch,
            load={ store.loadFixedStageSnapshot(revision.id,revision).get(15,java.util.concurrent.TimeUnit.SECONDS) },
            activeFrame={ index -> runOnUiThread { if(available()) galleryFrame=index } },
            completed={ result,poisoned ->
                runOnUiThread {
                    if(available()) {
                        galleryRun=null
                        busy=false
                        if(poisoned) {
                            previewAborted=true
                            issue=R.string.stage_preview_error
                        }
                        galleryReceipt=result.copy(verified=preserve+result.verified)
                    }
                }
            })
        galleryRun=run
        run.start()
    }

    private fun cancelStills() {
        if(Build.VERSION.SDK_INT<29) return
        galleryStopping=true
        galleryRun?.cancel()
    }

    private fun openStill(image:GalleryStillIdentity) {
        if(Build.VERSION.SDK_INT<29 || !active()) return
        val revision=galleryReceipt ?: return
        if(revision.verified.none { it.output===image }) return
        galleryOpenFailed=false
        busy=true
        Thread({
            val exact=try {
                StillPng.readPublishedGallery(contentResolver,image)?.let { bytes -> bytes.fill(0); true } ?: false
            } catch (_:Exception) { false }
            runOnUiThread {
                if(available() && galleryReceipt===revision) {
                    busy=false
                    if(!exact) galleryOpenFailed=true
                    else try {
                        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(image.uri,image.format.mimeType)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    } catch (_:RuntimeException) { galleryOpenFailed=true }
                }
            }
        },"FixedStageGalleryReadback").start()
    }

    private fun createNewStage(name:String,trio:Boolean) {
        if(!active() || !listingLoaded) return
        epoch++
        issue=0
        busy=true
        await(store.createFixedStage(name,trio)) { open(it.projectId) }
    }

    private fun duplicateAsTrio(source:ProjectDocument,name:String) {
        if(!active() || document!=source || source.stageThird!=null) return
        issue=0
        busy=true
        await(store.createThreeDeviceCopy(FixedStageRevision.of(source),name),R.string.stage_copy_unavailable) {
            open(it.projectId)
        }
    }

    private fun duplicateAsCinema(source:ProjectDocument,name:String) {
        if(!active() || document!=source || source.stageCinema!=null) return
        issue=0
        busy=true
        await(store.createCinemaCopy(FixedStageRevision.of(source),name),R.string.stage_copy_unavailable) {
            open(it.projectId)
        }
    }

    private fun update(source:ProjectDocument,edit:FixedStageEdit,revealAfterSave:Boolean=false) {
        if(!active() || document!=source) return
        issue=0
        busy=true
        await(store.editFixedStage(FixedStageRevision.of(source),edit)) {
            open(it.projectId)
            if(revealAfterSave) lookHandoff++
        }
    }

    private fun launchPicker(source:ProjectDocument,slot:FixedStageSlot) {
        if(!active() || document!=source) return
        pending=Pick(FixedStageRevision.of(source),slot)
        try { pickImage.launch(arrayOf("image/png","image/jpeg","image/webp")) }
        catch (_:RuntimeException) { pending=null; issue=R.string.stage_image_error }
    }

    private fun onPicked(uri:Uri?) {
        val destination=pending ?: return
        pending=null
        if(uri==null || !available()) return
        if(uri.scheme!="content" || openedId!=destination.revision.id) {
            issue=R.string.stage_image_error
            return
        }
        epoch++
        issue=0
        busy=true
        val request=store.importPhoto(uri)
        reading=request
        request.whenComplete { photo,_ ->
            runOnUiThread {
                if(reading!==request || !available()) {
                    photo?.let(store::release)
                    return@runOnUiThread
                }
                reading=null
                if(photo==null) { issue=R.string.stage_image_error; busy=false }
                else await(store.attachFixedStagePhoto(destination.revision,destination.slot,photo)) { open(it.projectId) }
            }
        }
    }

    private fun cancelRead() {
        val request=reading ?: return
        reading=null
        if(request.cancel(false)) busy=false else reading=request
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable private fun Screen() {
        val id=openedId
        val scroll=key(id,lookHandoff) { rememberScrollState() }
        val focus=LocalFocusManager.current
        val keyboard=LocalSoftwareKeyboardController.current
        fun finishName() {
            keyboard?.hide()
            focus.clearFocus(force=true)
        }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding()) {
                val cinemaSource=document
                val cinemaTrack=cinemaSource?.stageCinema
                if(id!=null && cinemaSource!=null && cinemaTrack!=null) {
                    // Keep the actual seek controls visible when the preview scrolls
                    // into view, including after reopening on a compact display.
                    Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp)) {
                        CinemaSeek(cinemaSource,cinemaTrack,active())
                    }
                }
                Column(Modifier.weight(1f).verticalScroll(scroll).padding(16.dp),
                    verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.stage_library),style=MaterialTheme.typography.headlineMedium)
                    if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(reading!=null) TextButton(::cancelRead,Modifier.heightIn(min=48.dp)) {
                        Text(stringResource(android.R.string.cancel))
                    }
                    if(issue!=0) Text(stringResource(issue),
                        modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
                    val source=document
                    if(id==null) {
                        var name by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
                        OutlinedTextField(name,{ if(it.length<=64) name=it },Modifier.fillMaxWidth(),
                            label={Text(stringResource(R.string.project_name))},singleLine=true,enabled=active())
                        val canCreate=active() && listingLoaded && stageNamePattern.matches(name)
                        Button(enabled=canCreate,onClick={finishName(); createNewStage(name,false)},
                            modifier=Modifier.heightIn(min=48.dp)) { Text(stringResource(R.string.stage_create)) }
                        OutlinedButton(enabled=canCreate,onClick={finishName(); createNewStage(name,true)},
                            modifier=Modifier.heightIn(min=48.dp)) { Text(stringResource(R.string.stage_create_trio)) }
                        if(listingLoaded && listing.isEmpty()) Text(stringResource(R.string.stage_no_projects))
                        for(row in listing) OutlinedButton({open(row)},Modifier.fillMaxWidth().heightIn(min=48.dp),
                            enabled=active()) { Text(row) }
                        if(!listingLoaded && !busy) TextButton(::showLibrary) { Text(stringResource(R.string.stage_reopen)) }
                    } else {
                        TextButton(::showLibrary,Modifier.heightIn(min=48.dp),enabled=active()) {
                            Text(stringResource(R.string.stage_back_projects))
                        }
                        Text(id,style=MaterialTheme.typography.titleLarge)
                        Text(stringResource(if(source?.stageThird==null) R.string.stage_devices else R.string.stage_trio_preview))
                        val companion=source?.stageCompanion
                        if(source!=null && companion!=null) {
                            // Photo input belongs at the top of the editor. A tall
                            // crop should not push either picker behind the fold.
                            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                PickScreen(source,FixedStageSlot.PRIMARY,active() && issue!=R.string.stage_not_saved)
                                PickScreen(source,FixedStageSlot.COMPANION,active() && issue!=R.string.stage_not_saved)
                                if(source.stageThird!=null) PickScreen(source,FixedStageSlot.THIRD,
                                    active() && issue!=R.string.stage_not_saved)
                            }
                        }
                        if(previewAspect>0f) StagePreviewImage(preview,previewAspect)
                        if(issue!=0 || galleryReceipt?.stopped==FixedStageBatchProgress.Stop.FAILED)
                            TextButton({open(id)},enabled=active()) { Text(stringResource(R.string.stage_reopen)) }
                        if(source!=null && companion!=null) {
                            val ready=active() && issue!=R.string.stage_not_saved
                            // The primary scene controls sit next to their preview; device
                            // replacement and project reuse are secondary tasks.
                            StageLook(source,ready)
                            HorizontalDivider()
                            Slot(source,FixedStageSlot.PRIMARY,source.scene.screenFit,source.screenMedia!=null,ready)
                            HorizontalDivider()
                            DeviceSlot(source,FixedStageSlot.COMPANION,companion,ready)
                            source.stageThird?.let { third ->
                                HorizontalDivider()
                                DeviceSlot(source,FixedStageSlot.THIRD,third,ready)
                            } ?: TrioCopy(source,ready)
                            HorizontalDivider()
                            source.stageCinema?.let { CinemaEditor(source,it,ready) } ?: NamedStageCopy(
                                source,ready,R.string.stage_cinema_copy,R.string.stage_cinema_copy_help,
                                R.string.stage_cinema_copy_name,R.string.stage_cinema_copy_save,::duplicateAsCinema)
                            HorizontalDivider()
                            StageGallery(source,ready)
                        }
                    }
                }
            }
        }
    }

    @Composable private fun StagePreviewImage(frame:FixedStageFrame?,aspect:Float) {
        // Keep one layout node while the old image is replaced. A bitmap update
        // at the same dimensions need not deliver another placement callback.
        val bitmap=remember(frame) { frame?.bitmap?.asImageBitmap() }
        val lastDraw=remember { arrayOfNulls<FixedStageDraw>(1) }
        val reveal=remember { BringIntoViewRequester() }
        val seekGeneration=cinemaRevealGeneration
        LaunchedEffect(frame,seekGeneration) {
            if(frame!=null && seekGeneration!=null && frame.generation==seekGeneration) {
                // The controls precede the canvas, so a perfectly visible
                // action can produce a preview below the viewport. Wait for
                // layout of the new render, then reveal the actual image.
                withFrameNanos { }
                if(preview===frame && cinemaRevealGeneration==seekGeneration) {
                    reveal.bringIntoView()
                    if(preview===frame && cinemaRevealGeneration==seekGeneration) finishedRevealGeneration=seekGeneration
                }
            }
        }
        Box(Modifier.fillMaxWidth().aspectRatio(aspect).bringIntoViewRequester(reveal)
            .pointerInput(frame) {
                if(frame!=null) detectTapGestures { tap ->
                    val geometry=pickGeometry ?: return@detectTapGestures
                    val source=document ?: return@detectTapGestures
                    if(!previewAcceptsTouch(frame) || size.width<=0 || size.height<=0) return@detectTapGestures
                    // Image uses ContentScale.Fit and Alignment.Center. Normalizing against the
                    // enclosing box instead moves the ray into another slot when letterboxed.
                    val scale=minOf(size.width.toFloat()/frame.bitmap.width,size.height.toFloat()/frame.bitmap.height)
                    val w=frame.bitmap.width*scale
                    val h=frame.bitmap.height*scale
                    val u=(tap.x-(size.width-w)/2f)/w
                    val v=(tap.y-(size.height-h)/2f)/h
                    val picked=geometry.second.pick(u,v)
                    if(picked!=null) launchPicker(source,picked)
                }
            }
            .onGloballyPositioned { coordinates ->
                val origin=coordinates.positionInWindow()
                val x=origin.x.roundToInt()
                val y=origin.y.roundToInt()
                previewBounds=Rect(x,y,x+coordinates.size.width,y+coordinates.size.height)
            }.drawWithContent {
                // Reading placement in the draw phase invalidates that exact
                // node on scroll/reflow even when Compose reuses the bitmap layer.
                val placement=previewBounds
                drawContent()
                if(frame==null || preview!==frame || placement==null || placement.isEmpty ||
                    placement.width()!=size.width.roundToInt() || placement.height()!=size.height.roundToInt()
                ) return@drawWithContent
                val previous=lastDraw[0]
                if(previous!=null && previous.frame===frame && previous.boundsInWindow==placement) return@drawWithContent
                val decor=window.decorView
                val queuedProof=Build.VERSION.SDK_INT>=29 && decor.isHardwareAccelerated
                val draw=FixedStageDraw(frame,Rect(placement),queuedProof)
                lastDraw[0]=draw
                presentation.target(draw)
                fun currentDraw()=available() && preview===frame && previewBounds==draw.boundsInWindow &&
                    lastDraw[0]===draw
                if(queuedProof) {
                    // A bitmap draw is not a submitted Window buffer yet.
                    decor.post {
                        if(currentDraw() && decor.isAttachedToWindow) {
                            decor.viewTreeObserver.registerFrameCommitCallback {
                                if(currentDraw()) presentation.commit(draw)
                            }
                            decor.postInvalidateOnAnimation()
                        }
                    }
                } else {
                    decor.post { if(currentDraw()) presentation.commit(draw) }
                }
            }) {
            if(bitmap!=null) Image(bitmap,stringResource(R.string.stage_preview_description),Modifier.matchParentSize())
        }
    }

    @Composable private fun StageLook(source:ProjectDocument,enabled:Boolean) {
        val lights=listOf(StudioLighting.NEUTRAL to R.string.light_neutral,
            StudioLighting.WARM to R.string.light_warm,StudioLighting.EDGE to R.string.light_edge,
            StudioLighting.REAR to R.string.light_rear)
        val backdrops=listOf(StudioBackground.CHARCOAL to R.string.studio_charcoal,
            StudioBackground.IVORY to R.string.studio_ivory,StudioBackground.BLUE to R.string.studio_blue,
            StudioBackground.GRADIENT_SLATE to R.string.gradient_slate,
            StudioBackground.GRADIENT_AMBER to R.string.gradient_amber)
        val frames=listOf(StillAspect.MATCH to R.string.still_match,StillAspect.SQUARE to R.string.ratio_square,
            StillAspect.PORTRAIT to R.string.ratio_portrait,StillAspect.STORY to R.string.ratio_story,
            StillAspect.LANDSCAPE to R.string.ratio_landscape)
        Text(stringResource(R.string.stage_looks),style=MaterialTheme.typography.titleLarge)
        StageChoices(R.string.studio_lighting,source.scene.lighting,lights,enabled) {
            update(source,FixedStageEdit.Light(it))
        }
        var directionDialog by remember(source.revision) { mutableStateOf(false) }
        TextButton({directionDialog=true},enabled=enabled) { Text(stringResource(R.string.stage_edit_light_direction)) }
        if(directionDialog) {
            val initial=source.scene.lightDirection ?: SceneLightDirection.from(source.scene.lighting)
            var direction by remember { mutableStateOf(initial) }
            AlertDialog(onDismissRequest={directionDialog=false},
                title={Text(stringResource(R.string.stage_edit_light_direction))},
                text={ Column { CinemaLightPad(direction,enabled) { direction=it } } },
                confirmButton={ TextButton({
                    directionDialog=false
                    update(source,FixedStageEdit.Direction(direction),revealAfterSave=true)
                },enabled=enabled && direction!=initial) { Text(stringResource(android.R.string.ok)) } },
                dismissButton={ TextButton({directionDialog=false}) { Text(stringResource(android.R.string.cancel)) } })
        }
        StageChoices(R.string.studio_background,source.scene.background,backdrops,enabled) {
            update(source,FixedStageEdit.Backdrop(it))
        }
        StageChoices(R.string.still_aspect,source.stillExport.aspect,frames,enabled) {
            update(source,FixedStageEdit.Framing(it))
        }
        StageChoices(R.string.stage_look_presets,FixedStageAppearance.of(source),stageDefaultLooks,enabled) {
            update(source,FixedStageEdit.Appearance(it))
        }
        TextButton({listLooks(source)},Modifier.heightIn(min=48.dp),enabled=enabled) {
            Text(stringResource(R.string.stage_look_reuse))
        }
        templateChoices?.let { choices ->
            AlertDialog(onDismissRequest={if(!busy) closeLooks()},
                title={Text(stringResource(R.string.stage_look_reuse))},
                text={
                    Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState())) {
                        if(templateFailure) Text(stringResource(R.string.stage_look_unavailable),
                            Modifier.semantics { liveRegion=LiveRegionMode.Polite })
                        else {
                            if(!busy || choices.isNotEmpty())
                                Text(stringResource(if(choices.isEmpty()) R.string.stage_look_empty else R.string.stage_look_explain))
                            for(choice in choices) TextButton({useLook(source,choice)},Modifier.heightIn(min=48.dp),
                                enabled=!busy) { Text(choice.revision.id) }
                        }
                        if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                },
                confirmButton={
                    if(templateFailure) TextButton({listLooks(source)},Modifier.heightIn(min=48.dp),enabled=!busy) {
                        Text(stringResource(R.string.stage_look_reload))
                    } else TextButton(::closeLooks,enabled=!busy) {Text(stringResource(android.R.string.cancel))}
                },
                dismissButton={
                    if(templateFailure) TextButton(::closeLooks,enabled=!busy) {Text(stringResource(android.R.string.cancel))}
                })
        }

    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable private fun StageGallery(source:ProjectDocument,enabled:Boolean) {
        Text(stringResource(R.string.stage_gallery),style=MaterialTheme.typography.titleLarge)
        if(Build.VERSION.SDK_INT<29) {
            Text(stringResource(R.string.stage_gallery_unavailable))
            return
        }
        var selected by androidx.compose.runtime.saveable.rememberSaveable(source.projectId) {
            mutableIntStateOf(FixedStageStillFrame.defaultSelection.sumOf { 1 shl it.ordinal })
        }
        var slides by androidx.compose.runtime.saveable.rememberSaveable(source.projectId) { mutableStateOf(false) }
        var tiles by androidx.compose.runtime.saveable.rememberSaveable(source.projectId) { mutableStateOf(false) }
        val selection=FixedStageStillFrame.stillChoices.filter { selected and (1 shl it.ordinal)!=0 }+
            FixedStageStillFrame.slideChoices.takeIf { slides }.orEmpty()+
            FixedStageStillFrame.tileChoices.takeIf { tiles }.orEmpty()
        Text(stringResource(R.string.stage_gallery_help))
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            for(choice in FixedStageStillFrame.stillChoices) FilterChip(
                selected=choice in selection,onClick={selected=selected xor (1 shl choice.ordinal)},
                enabled=enabled,label={Text(stringResource(choice.label()))},
                modifier=Modifier.heightIn(min=48.dp))
            FilterChip(selected=slides,onClick={slides=!slides},enabled=enabled,
                label={Text(stringResource(R.string.stage_png_slides))},modifier=Modifier.heightIn(min=48.dp))
            FilterChip(selected=tiles,onClick={tiles=!tiles},enabled=enabled,
                label={Text(stringResource(R.string.stage_png_store_tiles))},modifier=Modifier.heightIn(min=48.dp))
        }
        val readyLabels=selection.map { stringResource(it.label()) }
        Text(if(readyLabels.isEmpty()) stringResource(R.string.stage_gallery_no_selection)
            else stringResource(R.string.stage_gallery_selection,readyLabels.joinToString()),
            Modifier.semantics { liveRegion=LiveRegionMode.Polite })
        val ready=enabled && preview!=null && !previewAborted
        Button({saveStills(source,selection)},enabled=ready && selection.isNotEmpty(),
            modifier=Modifier.heightIn(min=48.dp)) { Text(stringResource(R.string.stage_gallery_save)) }
        if(galleryRun!=null) {
            Text(stringResource(R.string.stage_gallery_saving,galleryFrame,galleryCount),
                Modifier.semantics { liveRegion=LiveRegionMode.Polite })
            TextButton(::cancelStills,enabled=!galleryStopping,modifier=Modifier.heightIn(min=48.dp)) {
                Text(stringResource(if(galleryStopping) R.string.stage_gallery_stopping else R.string.stage_gallery_cancel))
            }
        }
        galleryReceipt?.let { receipt ->
            val receiptTarget=remember { BringIntoViewRequester() }
            Text(stringResource(R.string.stage_gallery_saved,receipt.verified.size),
                Modifier.bringIntoViewRequester(receiptTarget).semantics { liveRegion=LiveRegionMode.Polite })
            LaunchedEffect(receipt) {
                // Keep the completed result in the Gallery viewport even when
                // the temporary progress controls disappear above it.
                withFrameNanos { }
                receiptTarget.bringIntoView()
            }
            val result=when(receipt.stopped) {
                null -> null
                FixedStageBatchProgress.Stop.CANCELLED -> R.string.stage_gallery_cancelled
                FixedStageBatchProgress.Stop.FAILED -> R.string.stage_gallery_failed
                FixedStageBatchProgress.Stop.UNCONFIRMED -> R.string.stage_gallery_unconfirmed
            }
            if(result!=null) Text(stringResource(result))
            if(receipt.retry.isNotEmpty()) TextButton({saveStills(source,receipt.retry,retry=true)},
                enabled=ready,modifier=Modifier.heightIn(min=48.dp)) {
                Text(stringResource(R.string.stage_gallery_retry))
            }
            for(image in receipt.verified) TextButton({openStill(image.output)},enabled=enabled,
                modifier=Modifier.heightIn(min=48.dp)) {
                Text(stringResource(R.string.stage_gallery_open,stringResource(image.frame.label())))
            }
        }
        if(galleryOpenFailed) Text(stringResource(R.string.stage_gallery_open_failed))
    }

    @StringRes private fun FixedStageStillFrame.label()=when(this) {
        FixedStageStillFrame.SQUARE -> R.string.stage_png_square
        FixedStageStillFrame.STORY -> R.string.stage_png_story
        FixedStageStillFrame.LANDSCAPE -> R.string.stage_png_landscape
        FixedStageStillFrame.PANORAMA -> R.string.stage_png_panorama
        FixedStageStillFrame.PANORAMA_SLIDE_1 -> R.string.stage_png_slide_1
        FixedStageStillFrame.PANORAMA_SLIDE_2 -> R.string.stage_png_slide_2
        FixedStageStillFrame.PANORAMA_SLIDE_3 -> R.string.stage_png_slide_3
        FixedStageStillFrame.STORE_TILE_1 -> R.string.stage_png_store_tile_1
        FixedStageStillFrame.STORE_TILE_2 -> R.string.stage_png_store_tile_2
        FixedStageStillFrame.STORE_TILE_3 -> R.string.stage_png_store_tile_3
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable private fun <T> StageChoices(@StringRes title:Int,current:T,options:List<Pair<T,Int>>,enabled:Boolean,choose:(T)->Unit) {
        Text(stringResource(title),style=MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            for((value,label) in options) {
                FilterChip(selected=current==value,onClick={choose(value)},enabled=enabled,
                    label={Text(stringResource(label))},modifier=Modifier.heightIn(min=48.dp))
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable private fun DeviceSlot(source:ProjectDocument,slot:FixedStageSlot,value:StageCompanion,enabled:Boolean) {
        Text(stringResource(if(slot==FixedStageSlot.THIRD) R.string.stage_third else R.string.stage_companion),
            style=MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            StudioDevice.entries.forEach { model ->
                FilterChip(model==value.device,{update(source,FixedStageEdit.CompanionDevice(model,slot))},
                    label={Text(stringResource(when(model) {
                        StudioDevice.PHONE -> R.string.studio_phone
                        StudioDevice.TABLET -> R.string.studio_tablet
                        StudioDevice.SLAB -> R.string.studio_slab
                    }))},enabled=enabled,modifier=Modifier.heightIn(min=48.dp))
            }
        }
        Slot(source,slot,value.screenFit,value.screenMedia!=null,enabled)
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable private fun CinemaSeek(source:ProjectDocument,track:StageCinemaTrack,enabled:Boolean) {
        val elapsed=track.durationMs*cinemaPercent/100
        Text(if(track.hardCut) stringResource(R.string.stage_cinema_cut_preview)
            else stringResource(R.string.stage_cinema_preview,elapsed/1_000.0,track.durationMs/1_000.0))
        val marks=if(track.hardCut) listOf(0,100) else listOf(0,25,50,75,100)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            for(mark in marks) FilterChip(
                selected=mark==cinemaPercent,onClick={
                    // A keyframe save can keep this mark selected while resetting the scroll.
                    // Reselecting it must reveal a fresh owned preview, not do nothing.
                    if(active() && document==source) open(source.projectId,mark,revealCinemaFrame=true)
                },
                enabled=enabled,label={Text(if(!track.hardCut) stringResource(R.string.stage_cinema_seek,mark)
                    else stringResource(if(mark==0) R.string.stage_cinema_before_cut else R.string.stage_cinema_after_cut))},
                modifier=Modifier.heightIn(min=48.dp))
        }
    }

    @Composable private fun CinemaEditor(source:ProjectDocument,track:StageCinemaTrack,enabled:Boolean) {
        var editing by remember(source.revision) { mutableStateOf<Boolean?>(null) }
        Text(stringResource(R.string.stage_cinema_editor),style=MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.stage_cinema_editor_help))
        for(start in listOf(true,false)) {
            val frame=if(start) track.start else track.end
            val title=if(start) R.string.stage_cinema_edit_start else R.string.stage_cinema_edit_end
            TextButton({editing=start},Modifier.heightIn(min=48.dp),enabled=enabled) {
                Text(stringResource(title))
            }
            Text(stringResource(R.string.stage_cinema_frame_details,stringResource(cinemaLightLabel(frame.light)),frame.blurPercent))
        }
        Text(stringResource(R.string.stage_cinema_tempo_presets_help))
        StageChoices(R.string.stage_cinema_tempo_presets,
            StageCinemaMotionPreset.entries.firstOrNull { track.durationMs==it.durationMs && track.easing==it.easing },
            cinemaMotionPresets,enabled) { preset ->
            update(source,FixedStageEdit.Cinema(track.withPreset(checkNotNull(preset))),revealAfterSave=true)
        }
        if(!track.hardCut) {
            StageChoices(R.string.stage_cinema_duration,track.durationMs,cinemaDurations,enabled) {
                update(source,FixedStageEdit.Cinema(track.copy(durationMs=it)))
            }
            StageChoices(R.string.stage_cinema_easing,track.easing,cinemaEasings,enabled) {
                update(source,FixedStageEdit.Cinema(track.copy(easing=it)))
            }
        }
        editing?.let { start ->
            val prior=if(start) track.start else track.end
            var draft by remember(start,prior) { mutableStateOf(prior) }
            val title=if(start) R.string.stage_cinema_edit_start else R.string.stage_cinema_edit_end
            AlertDialog(onDismissRequest={editing=null},title={Text(stringResource(title))},
                text={
                    Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())) {
                        StageChoices(R.string.studio_lighting,draft.light,cinemaLights,enabled) {
                            draft=draft.copy(light=it,direction=null)
                        }
                        CinemaLightPad(draft.direction ?: SceneLightDirection.from(draft.light),enabled) {
                            draft=draft.copy(direction=it)
                        }
                        StageChoices(R.string.stage_cinema_blur,draft.blurPercent,cinemaBlurLevels,enabled) {
                            draft=draft.copy(blurPercent=it)
                        }
                    }
                },
                confirmButton={
                    TextButton({
                        editing=null
                        val revised=if(start) track.copy(start=draft) else track.copy(end=draft)
                        // Saving a keyframe returns to the preview for inspection;
                        // timing/easing chips keep the user's editing position.
                        update(source,FixedStageEdit.Cinema(revised),revealAfterSave=true)
                    },enabled=enabled && draft!=prior) { Text(stringResource(R.string.stage_cinema_save_keyframe)) }
                },
                dismissButton={TextButton({editing=null}) { Text(stringResource(android.R.string.cancel)) }})
        }
    }

    @Composable private fun CinemaLightPad(direction:SceneLightDirection,enabled:Boolean,
        onChange:(SceneLightDirection)->Unit) {
        val changeDirection by rememberUpdatedState(onChange)
        val color=MaterialTheme.colorScheme.primary
        Text(stringResource(R.string.stage_cinema_light_direction,
            direction.azimuthDeg.roundToInt(),direction.elevationDeg.roundToInt()))
        val padLabel=stringResource(R.string.stage_light_direction_pad)
        Canvas(Modifier.size(112.dp).semantics { contentDescription=padLabel }.pointerInput(enabled) {
            if(enabled) detectDragGestures { change,_ ->
                change.consume()
                val radius=(minOf(size.width,size.height)*0.45f).coerceAtLeast(1f)
                val x=(change.position.x-size.width/2f)/radius
                val y=(change.position.y-size.height/2f)/radius
                changeDirection(SceneLightDirection(
                    Math.toDegrees(atan2(y.toDouble(),x.toDouble())).toFloat(),
                    85f-hypot(x,y).coerceIn(0f,1f)*80f))
            }
        }) {
            val radius=size.minDimension*0.45f
            val az=Math.toRadians(direction.azimuthDeg.toDouble())
            val r=radius*(85f-direction.elevationDeg)/80f
            val dot=center+Offset((cos(az)*r).toFloat(),(sin(az)*r).toFloat())
            drawCircle(color.copy(alpha=0.6f),radius=radius,style=Stroke(2.dp.toPx()))
            drawCircle(color.copy(alpha=0.3f),radius=radius/2,style=Stroke(1.dp.toPx()))
            drawLine(color,center,dot,strokeWidth=2.dp.toPx())
            drawCircle(color, radius=5.dp.toPx(),center=dot)
        }
    }

    @Composable private fun TrioCopy(source:ProjectDocument,enabled:Boolean) {
        NamedStageCopy(source,enabled,R.string.stage_trio_copy,R.string.stage_trio_copy_help,
            R.string.stage_trio_copy_name,R.string.stage_trio_copy_save,::duplicateAsTrio)
    }

    @Composable private fun NamedStageCopy(source:ProjectDocument,enabled:Boolean,@StringRes title:Int,
        @StringRes help:Int,@StringRes label:Int,@StringRes confirm:Int,copy:(ProjectDocument,String)->Unit) {
        var show by androidx.compose.runtime.saveable.rememberSaveable(source.projectId) { mutableStateOf(false) }
        var name by androidx.compose.runtime.saveable.rememberSaveable(source.projectId) { mutableStateOf("") }
        TextButton({name=""; show=true},Modifier.heightIn(min=48.dp),enabled=enabled) {
            Text(stringResource(title))
        }
        if(show) AlertDialog(onDismissRequest={ show=false },
            title={Text(stringResource(title))},
            text={
                Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(help))
                    OutlinedTextField(name,{ if(it.length<=64) name=it },Modifier.fillMaxWidth(),
                        label={Text(stringResource(label))},singleLine=true)
                }
            },
            confirmButton={TextButton({show=false; copy(source,name)},
                enabled=enabled && stageNamePattern.matches(name) && name!=source.projectId) {
                Text(stringResource(confirm))
            }},
            dismissButton={TextButton({show=false}) { Text(stringResource(android.R.string.cancel)) }})
    }

    @Composable private fun PickScreen(source:ProjectDocument,slot:FixedStageSlot,enabled:Boolean) {
        val label=when(slot) {
            FixedStageSlot.PRIMARY -> R.string.stage_pick_primary
            FixedStageSlot.COMPANION -> R.string.stage_pick_companion
            FixedStageSlot.THIRD -> R.string.stage_pick_third
        }
        Button({launchPicker(source,slot)},Modifier.heightIn(min=48.dp),enabled=enabled) {
            Text(stringResource(label))
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable private fun Slot(source:ProjectDocument,slot:FixedStageSlot,fit:ScreenFit,hasImage:Boolean,enabled:Boolean) {
        val primary=slot==FixedStageSlot.PRIMARY
        if(primary) Text(stringResource(R.string.stage_primary),style=MaterialTheme.typography.titleMedium)
        if(hasImage) TextButton({update(source,FixedStageEdit.Screen(slot,null))},Modifier.heightIn(min=48.dp),
            enabled=enabled) {
            Text(stringResource(when(slot) {
                FixedStageSlot.PRIMARY -> R.string.stage_clear_primary
                FixedStageSlot.COMPANION -> R.string.stage_clear_companion
                FixedStageSlot.THIRD -> R.string.stage_clear_third
            }))
        }
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            for((mode,label) in listOf(ScreenFit.CONTAIN to R.string.photo_contain,ScreenFit.COVER to R.string.photo_cover))
                FilterChip(fit==mode,{update(source,FixedStageEdit.Fit(slot,mode))},enabled=enabled,
                    label={Text(stringResource(label))},modifier=Modifier.heightIn(min=48.dp))
        }
    }
}

private val stageNamePattern=Regex("[A-Za-z0-9_-]{1,64}")
private val stageDefaultLooks=listOf(
    FixedStageAppearance(StudioLighting.NEUTRAL,StudioBackground.IVORY,null,StillAspect.SQUARE) to R.string.stage_look_catalogue,
    FixedStageAppearance(StudioLighting.WARM,StudioBackground.GRADIENT_AMBER,null,StillAspect.STORY) to R.string.stage_look_story,
    FixedStageAppearance(StudioLighting.EDGE,StudioBackground.GRADIENT_SLATE,null,StillAspect.LANDSCAPE) to R.string.stage_look_showcase,
)

@StringRes private fun cinemaLightLabel(value:StudioLighting)=when(value) {
    StudioLighting.NEUTRAL -> R.string.light_neutral
    StudioLighting.WARM -> R.string.light_warm
    StudioLighting.EDGE -> R.string.light_edge
    StudioLighting.REAR -> R.string.light_rear
}

private val cinemaLights=StudioLighting.entries.map { it to cinemaLightLabel(it) }
private val cinemaBlurLevels=listOf(0 to R.string.stage_cinema_blur_off,
    35 to R.string.stage_cinema_blur_soft,70 to R.string.stage_cinema_blur_medium,100 to R.string.stage_cinema_blur_full)
private val cinemaDurations=listOf(1_000 to R.string.stage_cinema_second,2_000 to R.string.stage_cinema_two_seconds,
    4_000 to R.string.stage_cinema_four_seconds)
private val cinemaEasings=listOf(StageCinemaEasing.LINEAR to R.string.stage_cinema_linear,
    StageCinemaEasing.SMOOTH to R.string.stage_cinema_smooth,StageCinemaEasing.EASE_IN to R.string.stage_cinema_ease_in,
    StageCinemaEasing.EASE_OUT to R.string.stage_cinema_ease_out)

private val cinemaMotionPresets=listOf(
    StageCinemaMotionPreset.QUICK_RISE to R.string.stage_cinema_quick_rise,
    StageCinemaMotionPreset.SOFT_BLEND to R.string.stage_cinema_soft_blend,
    StageCinemaMotionPreset.SLOW_ARRIVAL to R.string.stage_cinema_slow_arrival,
    StageCinemaMotionPreset.HARD_CUT to R.string.stage_cinema_hard_cut,
)
