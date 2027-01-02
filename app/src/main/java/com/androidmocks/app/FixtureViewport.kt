package com.androidmocks.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.LightManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.Renderer
import com.google.android.filament.RenderTarget
import com.google.android.filament.PixelBufferDescriptor
import android.os.Handler
import android.os.Looper
import com.androidmocks.model.StillSize
import com.androidmocks.model.TiledPanoramaFrustum
import com.androidmocks.model.StillCrop
import com.google.android.filament.Scene
import com.google.android.filament.Skybox
import com.google.android.filament.SwapChain
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import java.nio.ByteBuffer
import kotlin.math.cos
import kotlin.math.sin
import com.androidmocks.model.CameraRig
import com.androidmocks.model.Scene as EditorScene
import com.androidmocks.model.StudioBackground
import com.androidmocks.model.SceneLightDirection
import com.androidmocks.model.StageCinemaSample
import com.androidmocks.model.StageCinemaTrack
import com.androidmocks.model.StudioLighting
import com.androidmocks.model.StudioFocus
import com.androidmocks.model.StudioFinish
import com.androidmocks.model.StudioDevice
import com.androidmocks.app.NativeSessionLifetime.Slot

/** Main-thread native scene lifetime is bounded by this viewport; swapchains by each surface. */
internal class FixtureViewport(
    context: Context,
) : SurfaceView(context), SurfaceHolder.Callback {
    var statusListener: ((Int) -> Unit)? = null
    private var studioScene: EditorScene? = null
    internal val displayedStudioRig: CameraRig? get() = studioScene?.studioRig
    var studioTouch: ((MotionEvent) -> Boolean)? = null
    private var loadedDevice: StudioDevice? = null
    private var photo: Bitmap? = null
    private var fit = ScreenFit.CONTAIN
    private val screenWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val screenGeneration = java.util.concurrent.atomic.AtomicLong()
    private val screenHandler = Handler(Looper.getMainLooper())
    private var preparedScreen: ScreenPixels? = null
    internal var screenPreparationPending = false
        private set
    internal var screenPreparationFailed = false
        private set
    internal var modelReplacementCount = 0
        private set
    var stillScreenListener: ((StillScreenPreparation)->Unit)? = null
    var stillSurfaceListener: ((StudioSurfaceSize?)->Unit)? = null

    /** Transfers bitmap ownership; all CPU reads and recycling share one FIFO worker. */
    fun showPhoto(value: Bitmap?, mode: ScreenFit) {
        if (disposed) { value?.recycle(); return }
        if (photo === value && fit == mode) return
        val previous = photo
        photo = value
        fit = mode
        prepareScreen(if (previous !== value) previous else null)
    }

    fun changeScreenFit(mode: ScreenFit) {
        if (fit == mode) return
        fit = mode
        prepareScreen()
    }

    private fun publishScreenState(state:StillScreenPreparation) {
        screenPreparationPending=state==StillScreenPreparation.PREPARING
        screenPreparationFailed=state==StillScreenPreparation.FAILED
        stillScreenListener?.invoke(state)
    }

    /** A retry uses only the image already owned by this viewport. */
    fun retryScreenPreparation():Boolean {
        if(disposed || session==null || photo==null || !screenPreparationFailed) return false
        prepareScreen()
        return true
    }

    private fun prepareScreen(retired: Bitmap? = null) {
        val generation = screenGeneration.incrementAndGet()
        if (retired != null) screenWorker.execute { retired.recycle() }
        preparedScreen=null
        val source=photo
        val device=studioScene?.device
        val mode=fit
        publishScreenState(StillScreenPreparation.PREPARING)
        if(source==null) {
            try {
                session?.clearScreen()
                publishScreenState(StillScreenPreparation.READY)
                requestRender()
            } catch(failure:RuntimeException) {
                publishScreenState(StillScreenPreparation.FAILED)
                fail(failure)
            }
            return
        }
        if(device==null) return
        screenWorker.execute {
            if(screenGeneration.get()!=generation) return@execute
            val result=try { screenPixels(source,device,mode) }
                catch (_:RuntimeException) { null }
            screenHandler.post {
                if(disposed || screenGeneration.get()!=generation) return@post
                try {
                    val committed=ScreenTextureCommit.finish(result,bind={ pixels ->
                        session?.setScreen(pixels)
                        preparedScreen=pixels
                    },clear={ session?.clearScreen() })
                    publishScreenState(committed)
                    requestRender()
                } catch(failure:RuntimeException) {
                    publishScreenState(StillScreenPreparation.FAILED)
                    fail(failure)
                }
            }
        }
    }

    fun showStudioScene(value: EditorScene) {
        if (disposed || studioScene == value) return
        val previous = studioScene
        studioScene = value
        try {
            val current = session
            if (current != null && loadedDevice != value.device) {
                current.replaceModel(readModel(value.device))
                current.studioDevice = value.device
                modelReplacementCount++
                loadedDevice = value.device
                ready = false
                statusListener?.invoke(R.string.fixture_waiting)
            }
            if (previous?.device != value.device && photo != null) prepareScreen()
            if (previous?.device != value.device || previous?.finish != value.finish) current?.finish(value.finish)
            if (previous?.device != value.device || previous?.glare != value.glare) current?.glare(value.glare)
            if (previous?.background != value.background || previous?.customBackgroundRgb != value.customBackgroundRgb)
                current?.background(value.background,value.customBackgroundRgb)
            if (previous?.lighting != value.lighting || previous?.lightDirection != value.lightDirection)
                current?.lighting(value.lighting,value.lightDirection)
            if (previous?.contactShadows != value.contactShadows) current?.contactShadows(value.contactShadows)
            if (previous?.focus != value.focus) current?.focus(value.focus)
            requestRender()
        } catch (e: RuntimeException) { fail(e) }
        catch (e: java.io.IOException) { fail(e) }
    }

    private fun readModel(device: StudioDevice?): ByteBuffer {
        val bytes = context.assets.open(device?.assetName ?: "fixture.glb").use { it.readBytes() }
        require(bytes.size in 1..(if (device == null) 20_000 else 200_000))
        return ByteBuffer.wrap(bytes)
    }
    private val stillGate = StillReadbackGate()
    private val stillHandler = Handler(Looper.getMainLooper())
    private var stillTimeout: Runnable? = null
    private var stillFailure: (() -> Unit)? = null

    private fun finishStill(token: Long): Boolean {
        if (!stillGate.finish(token)) return false
        stillTimeout?.let(stillHandler::removeCallbacks)
        stillTimeout = null
        stillFailure = null
        return true
    }

    private fun abandonStill(notify: Boolean) {
        val token = stillGate.active ?: return
        val failed = stillFailure
        if (finishStill(token) && notify) failed?.invoke()
    }

    /** One native submission at a time. Late descriptor callbacks cannot complete another export. */
    internal fun captureStill(transparent: Boolean, longEdge: Int = 1440, exact: StillSize? = null,
        onFailure: () -> Unit = {}, callback: (StillSize, ByteBuffer) -> Unit): Boolean {
        val current = session ?: return false
        val editing = studioScene ?: return false
        if (!active || disposed || !ready || !surfaceBound || stillGate.active != null || screenPreparationPending ||
            screenPreparationFailed || w <= 0 || h <= 0) return false
        val size = exact ?: StillSize.fromViewport(w,h,longEdge)
        val rig = editing.studioRig ?: editing.device.homeRig()
        val crop = StillCrop.fit(w,h,size)
        // Validate extreme aspect ratios before submitting anything native.
        val exportRig = try { crop.exportRig(rig) } catch (_: IllegalArgumentException) { return false }
        val token = stillGate.begin()
        stillFailure = onFailure
        try {
            current.captureStill(rig, w,h,size,transparent, exportRig) { buffer ->
                if (finishStill(token) && !disposed) callback(size,buffer)
            }
            // Native submission already flushed; this timeout is for the posted descriptor callback.
            if (stillGate.active == token) {
                val timeout = Runnable {
                    if (stillGate.active == token) abandonStill(true)
                }
                stillTimeout = timeout
                stillHandler.postDelayed(timeout,15_000L)
            }
            requestRender()
            return true
        } catch (failure: NativeCleanupFailure) {
            finishStill(token)
            throw failure
        } catch (failure: RuntimeException) {
            finishStill(token)
            fail(failure)
            return false
        }
    }

    private var session: RenderSession? = null
    internal var engineOpenCount = 0
        private set
    internal var surfaceAttachCount = 0
        private set
    internal val surfaceBound: Boolean get() = session?.surfaceBound == true
    private var active = false
    private var disposed = false
    private var ready = false
    private var rendererFailed = false
    private var rejectRedrawForTest = false
    private var scheduled = false
    private val redraw = DemandFrameBudget()
    internal var submittedFrameCount = 0L
        private set
    internal val redrawPending: Boolean get() = redraw.pending || scheduled
    // Numeric/lifecycle state only. No user content or shader internals.
    internal fun presentationState():String =
        "view=${width}x$height buffer=${w}x$h active=$active disposed=$disposed rendererFailed=$rendererFailed " +
            "attached=$isAttachedToWindow surfaceValid=${holder.surface.isValid} sessionBound=$surfaceBound " +
            "engines=$engineOpenCount attaches=$surfaceAttachCount submitted=$submittedFrameCount " +
            "screenPreparing=$screenPreparationPending screenFailed=$screenPreparationFailed " +
            redraw.diagnostics(SystemClock.elapsedRealtimeNanos())
    internal var pose = FixturePose.DEFAULT
        private set
    private val drag = FixtureDrag()
    private var w = 0
    private var h = 0
    private val choreographer = Choreographer.getInstance()
    private val frameCallback = Choreographer.FrameCallback { nanos ->
        scheduled = false
        val current = session
        if (active && !disposed && current != null && current.surfaceBound && w > 0 && h > 0 && redraw.pending) {
            try {
                val editing = studioScene
                if (editing == null) current.cameraPose(pose.yaw, pose.pitch, pose.distance, w, h)
                else current.studioCamera(editing.studioRig ?: editing.device.homeRig(), w, h)
                val accepted = !rejectRedrawForTest && current.render(nanos)
                val now = SystemClock.elapsedRealtimeNanos()
                redraw.record(accepted, now)
                if (accepted) Log.i(TAG, "Static redraw ${redraw.diagnostics(now)}")
                if (accepted) {
                    submittedFrameCount++
                    if (!ready) {
                        ready = true
                        statusListener?.invoke(R.string.fixture_ready)
                        Log.i(TAG, "Submitted original GLB fixture frame")
                    }
                }
                schedule()
            } catch (e: RuntimeException) {
                Log.e(TAG, "Redraw active=$active disposed=$disposed ready=$ready size=${w}x$h surfaceValid=${holder.surface.isValid} ${redraw.diagnostics(SystemClock.elapsedRealtimeNanos())}")
                fail(e)
            }
        }
    }

    init {
        contentDescription = context.getString(R.string.fixture_viewport)
        holder.addCallback(this)
    }

    fun setActive(value: Boolean) {
        if (disposed || active == value) return
        active = value
        if (value) requestRender() else {
            drag.cancel()
            stopFrames()
        }
    }

    private fun requestRender() {
        if (disposed) return
        redraw.invalidate()
        schedule()
    }

    private fun schedule() {
        if (!scheduled && redraw.pending && active && !disposed && surfaceBound && w > 0 && h > 0) {
            scheduled = true
            choreographer.postFrameCallback(frameCallback)
        }
    }

    private fun stopFrames() {
        choreographer.removeFrameCallback(frameCallback)
        scheduled = false
        redraw.clear()
    }

    /** Only a debuggable instrumentation run can force the existing bounded
     * redraw path to see beginFrame rejections. No production caller uses it. */
    internal fun rejectNextRedrawUntilExhaustedForTest() {
        check(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        check(active && ready && surfaceBound && !disposed && !rendererFailed)
        rejectRedrawForTest=true
        requestRender()
    }

    /** After clean teardown, a user can retry this exact live surface. We keep
     * its project scene and private screen pixels; no reopen or import occurs. */
    fun retryRenderer():Boolean {
        if(disposed || !active || !rendererFailed || !isAttachedToWindow ||
            !holder.surface.isValid || w<=0 || h<=0) return false
        check(session==null)
        rendererFailed=false
        statusListener?.invoke(R.string.fixture_waiting)
        try {
            val attached=attachRenderer(holder.surface)
            attached.resize(w,h)
            stillSurfaceListener?.invoke(StudioSurfaceSize(w,h))
            if(photo!=null && preparedScreen==null) prepareScreen()
            else publishScreenState(StillScreenPreparation.READY)
            requestRender()
        } catch(e:RuntimeException) { fail(e) }
        catch(e:java.io.IOException) { fail(e) }
        return true
    }

    private fun attachRenderer(surface:Surface):RenderSession {
        check(!surfaceBound) { "Duplicate surface creation" }
        val current=session ?: run {
            Filament.init()
            Gltfio.init()
            val editing=studioScene
            val probe=if(editing!=null) context.assets.open("studio-reflections.amibl").use { it.readBytes() } else null
            RenderSession.open(readModel(editing?.device),probe).also {
                session=it
                loadedDevice=editing?.device
                editing?.let { scene ->
                    it.studioDevice=scene.device
                    it.background(scene.background,scene.customBackgroundRgb)
                    it.lighting(scene.lighting,scene.lightDirection)
                    it.contactShadows(scene.contactShadows)
                    it.focus(scene.focus)
                    it.finish(scene.finish)
                    it.glare(scene.glare)
                    preparedScreen?.let(it::setScreen)
                }
                engineOpenCount++
            }
        }
        current.attach(surface)
        surfaceAttachCount++
        return current
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if(disposed || rendererFailed) return
        statusListener?.invoke(R.string.fixture_waiting)
        try {
            attachRenderer(holder.surface)
            requestRender()
        } catch (e: RuntimeException) {
            fail(e)
        } catch (e: java.io.IOException) {
            fail(e)
        } catch (e: LinkageError) {
            // A missing JNI symbol may leave native state unknown. Do not restart.
            throw e
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        w = width
        h = height
        if(rendererFailed) return
        try {
            if (width > 0 && height > 0) {
                session?.resize(width, height)
                stillSurfaceListener?.invoke(StudioSurfaceSize(width,height))
                requestRender()
            } else {
                stillSurfaceListener?.invoke(null)
                stopFrames()
            }
        } catch (e: RuntimeException) {
            fail(e)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        abandonStill(!disposed)
        drag.cancel()
        stopFrames()
        ready = false
        w = 0
        h = 0
        stillSurfaceListener?.invoke(null)
        session?.detach()
        if(!rendererFailed) statusListener?.invoke(R.string.fixture_waiting)
    }

    private fun applyPose(value: FixturePose) {
        if (pose == value || disposed) return
        pose = value
        requestRender()
    }

    fun restorePose(values: DoubleArray?) {
        drag.cancel()
        applyPose(FixturePose.restore(values))
    }

    fun reset() {
        drag.cancel()
        applyPose(FixturePose.DEFAULT)
    }

    fun zoom(factor: Double) {
        applyPose(pose.zoom(factor))
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        studioTouch?.let { return it(event) }
        fun pointer(index: Int) = FixturePointer(
            event.getPointerId(index), event.getX(index), event.getY(index))
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                drag.begin(pointer(event.actionIndex))
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> return true
            MotionEvent.ACTION_MOVE -> {
                applyPose(drag.move((0 until event.pointerCount).map(::pointer), pose))
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                drag.lift(event.getPointerId(event.actionIndex),
                    (0 until event.pointerCount).filter { it != event.actionIndex }.map(::pointer))
                return true
            }
            MotionEvent.ACTION_UP -> {
                drag.cancel()
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                drag.cancel()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    fun dispose() {
        disposed = true
        active = false
        holder.removeCallback(this)
        statusListener = null
        studioTouch = null
        stillScreenListener = null
        stillSurfaceListener = null
        screenGeneration.incrementAndGet()
        screenHandler.removeCallbacksAndMessages(null)
        preparedScreen = null
        val retired = photo
        photo = null
        if (retired != null) screenWorker.execute { retired.recycle() }
        screenWorker.shutdown() // do not interrupt an in-flight Bitmap read or discard recycling
        release()
    }

    private fun fail(error: Exception) {
        // A failed native teardown is not a recoverable viewport error.
        if (error is NativeCleanupFailure) throw error
        Log.e(TAG, "Fixture renderer failed", error)
        try {
            release()
        } catch (cleanup: NativeCleanupFailure) {
            cleanup.addSuppressed(error)
            throw cleanup
        }
        rendererFailed=true
        rejectRedrawForTest=false
        stillSurfaceListener?.invoke(null)
        statusListener?.invoke(R.string.fixture_error)
    }

    private fun release() {
        abandonStill(!disposed)
        drag.cancel()
        stopFrames()
        val old = session
        session = null
        loadedDevice = null
        ready = false
        old?.close()
    }

    private companion object { const val TAG = "AndroidMocksFixture" }
}

/** Owns one engine and scene plus a replaceable surface lease. Owner thread only. */
internal class RenderSession private constructor(private val engine: Engine) {
    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var view: View? = null
    private var camera: Camera? = null
    private var cameraEntity = 0
    private var lightEntity = 0
    private val binding = SurfaceLease<SwapChain>(engine::destroySwapChain, engine::flushAndWait)
    val surfaceBound: Boolean get() = binding.bound

    fun attach(surface: Surface) {
        lifetime.requireReady()
        check(surface.isValid)
        binding.attach { engine.createSwapChain(surface) }
    }

    fun detach() {
        lifetime.requireReady()
        binding.detach()
    }
    private var sky: Skybox? = null
    private var materials: UbershaderProvider? = null
    private var assets: AssetLoader? = null
    private var resources: ResourceLoader? = null
    private var model: FilamentAsset? = null
    private var screenTexture: Texture? = null
    private var screenOriginal: com.google.android.filament.MaterialInstance? = null
    private var screenMaterial: com.google.android.filament.MaterialInstance? = null
    private var companionAsset: FilamentAsset? = null
    private var companionScreen: Pair<com.google.android.filament.MaterialInstance,Texture>? = null
    private var trioDepth:Double?=null
    private var cinemaBlur:Float?=null
    private var thirdAsset: FilamentAsset? = null
    private var thirdScreen: Pair<com.google.android.filament.MaterialInstance,Texture>? = null
    var studioDevice: StudioDevice? = null
    private var focusRig = CameraRig.Default
    private var backdrop: FilamentAsset? = null
    private var gradientActive = false
    private var studioSession = false
    private var contactShadowsEnabled = false
    private var focusMode = StudioFocus.OFF
    private var previewWidth = 0
    private var previewHeight = 0
    private val lifetime = NativeSessionLifetime().apply {
        register(Slot.ENGINE) { engine.destroy() }
        register(Slot.SYNCHRONIZE) { engine.flushAndWait() }
    }

    companion object {
        fun open(bytes: ByteBuffer, probe: ByteArray? = null): RenderSession {
            val owner = RenderSession(Engine.create(Engine.Backend.OPENGL))
            try {
                owner.initialize(bytes,probe)
                owner.lifetime.ready()
                return owner
            } catch (failure: RuntimeException) {
                try {
                    owner.close()
                } catch (cleanup: NativeCleanupFailure) {
                    cleanup.addSuppressed(failure)
                    throw cleanup
                }
                throw failure
            }
            // Never catch Error here to attempt further JNI calls on unknown state.
        }
    }

    private fun initialize(bytes: ByteBuffer, probe: ByteArray?) {
        renderer = lifetime.acquire(Slot.RENDERER, { engine.createRenderer() }, engine::destroyRenderer)
        val world = lifetime.acquire(Slot.SCENE, { engine.createScene() }, engine::destroyScene)
            .also { scene = it }
        val renderView = lifetime.acquire(Slot.VIEW, { engine.createView() }, engine::destroyView)
            .also { view = it }
        cameraEntity = lifetime.acquire(Slot.CAMERA, { EntityManager.get().create() }) {
            engine.destroyCameraComponent(it)
            EntityManager.get().destroy(it)
        }
        val lens = engine.createCamera(cameraEntity).also { camera = it }
        lens.setExposure(16f, 1f / 125f, 100f)
        renderView.scene = world
        renderView.camera = lens
        val background = lifetime.acquire(Slot.SKYBOX, {
            Skybox.Builder().color(0.10f, 0.12f, 0.16f, 1f).build(engine)
        }) {
            world.skybox = null
            engine.destroySkybox(it)
        }
        sky = background
        world.skybox = background
        lightEntity = lifetime.acquire(Slot.LIGHT, { EntityManager.get().create() }) {
            engine.destroyEntity(it)
            EntityManager.get().destroy(it)
        }
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1f, 1f, 1f).intensity(100_000f)
            .direction(-0.3f, -0.5f, -1f).build(engine, lightEntity)
        world.addEntity(lightEntity)
        studioSession = probe != null
        if (probe != null) installEnvironment(world,probe)
        val provider = lifetime.acquire(Slot.MATERIALS, { UbershaderProvider(engine) }) {
            it.destroyMaterials()
            it.destroy()
        }.also { materials = it }
        val loader = lifetime.acquire(Slot.ASSET_LOADER, {
            AssetLoader(engine, provider, EntityManager.get())
        }, AssetLoader::destroy).also { assets = it }
        lifetime.acquire(Slot.RESOURCES, { ResourceLoader(engine) },
            ResourceLoader::destroy).also { resources = it }
        lifetime.register(Slot.MODEL) {
            val owned = model
            screenOriginal = null
            model = null
            if (owned != null) {
                world.removeEntities(owned.entities)
                loader.destroyAsset(owned)
            }
        }
        lifetime.register(Slot.COMPANION_MODEL) {
            companionAsset?.let {
                companionAsset=null
                world.removeEntities(it.entities)
                loader.destroyAsset(it)
            }
        }
        lifetime.register(Slot.THIRD_MODEL) {
            thirdAsset?.let {
                thirdAsset=null
                world.removeEntities(it.entities)
                loader.destroyAsset(it)
            }
        }
        lifetime.register(Slot.SCREEN_TEXTURE) { destroyScreenTexture() }
        lifetime.register(Slot.COMPANION_SCREEN) {
            companionScreen?.let { (material,texture) ->
                companionScreen=null
                engine.destroyMaterialInstance(material)
                engine.destroyTexture(texture)
                engine.flushAndWait()
            }
        }
        lifetime.register(Slot.THIRD_SCREEN) {
            thirdScreen?.let { (material,texture) ->
                thirdScreen=null
                engine.destroyMaterialInstance(material)
                engine.destroyTexture(texture)
                engine.flushAndWait()
            }
        }
        lifetime.register(Slot.BACKDROP) {
            val owned = backdrop
            backdrop = null
            if (owned != null) {
                world.removeEntities(owned.entities)
                loader.destroyAsset(owned)
            }
        }
        loadModel(bytes)
    }

    /** The debug fixture keeps its historical lighting; only the Studio owns a probe. */
    private fun installEnvironment(world: Scene, bytes: ByteArray) {
        val header = ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        require(bytes.size >= 124 && header.int == 0x42494d41 && header.int == 1)
        val edge = header.int
        val levels = header.int
        require(edge == 64 && levels == 7)
        val sh = FloatArray(27) { header.float }
        require(sh.all { it.isFinite() })
        require(bytes.size == 124 + (0 until levels).sumOf { level ->
            val size = edge shr level
            size * size * 6 * 8
        })
        val texture = lifetime.acquire(Slot.REFLECTION_TEXTURE, {
            Texture.Builder().width(edge).height(edge).levels(levels)
                .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
                .format(Texture.InternalFormat.RGBA16F).build(engine)
        },engine::destroyTexture)
        var offset = header.position()
        for (level in 0 until levels) {
            val size = edge shr level
            val count = size * size * 6 * 8
            val buffer = ByteBuffer.allocateDirect(count).order(java.nio.ByteOrder.nativeOrder())
            if (java.nio.ByteOrder.nativeOrder() == java.nio.ByteOrder.LITTLE_ENDIAN) {
                buffer.put(bytes,offset,count)
            } else {
                val source = ByteBuffer.wrap(bytes,offset,count).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                while (source.hasRemaining()) buffer.putShort(source.short)
            }
            buffer.flip()
            texture.setImage(engine,level,0,0,0,size,size,6,
                Texture.PixelBufferDescriptor(buffer,Texture.Format.RGBA,Texture.Type.HALF,4))
            offset += count
        }
        val indirect = lifetime.acquire(Slot.INDIRECT_LIGHT, {
            IndirectLight.Builder().reflections(texture)
                .radiance(3,sh)
                .intensity(26_000f).build(engine)
        }) {
            world.indirectLight = null
            engine.destroyIndirectLight(it)
        }
        world.indirectLight = indirect
        engine.flushAndWait()
    }

    private fun destroyScreenTexture() {
        screenMaterial?.let { material ->
            screenMaterial = null
            engine.destroyMaterialInstance(material)
        }
        screenTexture?.let { texture ->
            screenTexture = null
            engine.destroyTexture(texture)
        }
        engine.flushAndWait()
    }

    private fun screenInstance(): Int {
        val entity = requireNotNull(model).getEntitiesByName("screen").single()
        val manager = engine.renderableManager
        return manager.getInstance(entity).also { check(it != 0 && manager.getPrimitiveCount(it) == 1) }
    }

    fun clearScreen() {
        lifetime.requireReady()
        if (screenMaterial == null) return
        try {
            engine.renderableManager.setMaterialInstanceAt(screenInstance(),0,requireNotNull(screenOriginal))
            engine.flushAndWait()
            destroyScreenTexture()
        } catch (failure: RuntimeException) {
            throw NativeCleanupFailure(Slot.SCREEN_TEXTURE,failure)
        }
    }

    fun setScreen(pixels: ScreenPixels) {
        lifetime.requireReady()
        // Keep the diagnostic marker path unchanged; its exact decoded CRC is independent of Studio filtering.
        if (!studioSession) { setDiagnosticScreen(pixels); return }
        val instance = screenInstance()
        val manager = engine.renderableManager
        val original = requireNotNull(screenOriginal)
        val (replacement,next)=allocateStudioScreen(original,pixels)
        val oldMaterial = screenMaterial
        val oldTexture = screenTexture
        screenMaterial = replacement
        screenTexture = next
        try {
            manager.setMaterialInstanceAt(instance,0,replacement)
            engine.flushAndWait()
            oldMaterial?.let(engine::destroyMaterialInstance)
            oldTexture?.let(engine::destroyTexture)
            engine.flushAndWait()
        } catch (failure: RuntimeException) {
            throw NativeCleanupFailure(Slot.SCREEN_TEXTURE,failure)
        }
    }

    private fun allocateStudioScreen(original:com.google.android.filament.MaterialInstance,pixels:ScreenPixels):
        Pair<com.google.android.filament.MaterialInstance,Texture> {
        check(original.material.hasParameter("baseColorMap"))
        require(pixels.width > 0 && pixels.height > 0 && pixels.rgba.remaining() == pixels.width*pixels.height*4)
        val levels = 32 - Integer.numberOfLeadingZeros(maxOf(pixels.width,pixels.height))
        val next = Texture.Builder().width(pixels.width).height(pixels.height).levels(levels)
            .usage(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE)
            .sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.SRGB8_A8).build(engine)
        var staged: com.google.android.filament.MaterialInstance? = null
        // Staging has not mutated the attached model. Retire only unbound staged resources.
        try {
            next.setImage(engine,0,Texture.PixelBufferDescriptor(pixels.rgba.duplicate(),Texture.Format.RGBA,Texture.Type.UBYTE))
            next.generateMipmaps(engine)
            staged = com.google.android.filament.MaterialInstance.duplicate(original)
            staged.setParameter("baseColorMap",next,TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
                TextureSampler.MagFilter.LINEAR,TextureSampler.WrapMode.CLAMP_TO_EDGE).apply { anisotropy = 4f })
        } catch (failure: RuntimeException) {
            try {
                engine.flushAndWait()
                staged?.let(engine::destroyMaterialInstance)
                engine.destroyTexture(next)
                engine.flushAndWait()
            } catch (cleanup: RuntimeException) {
                cleanup.addSuppressed(failure)
                throw NativeCleanupFailure(Slot.SCREEN_TEXTURE,cleanup)
            }
            throw failure
        }
        return requireNotNull(staged) to next
    }

    /** Only the isolated fixed-stage session calls this. Every slot owns its own native assets. */
    internal fun attachFixedStage(snapshot:FixedStageSnapshot,companionBytes:ByteBuffer,thirdBytes:ByteBuffer?=null) {
        lifetime.requireReady()
        check(studioSession && companionAsset==null && thirdAsset==null && !surfaceBound)
        val primary=requireNotNull(model)
        val document=snapshot.document
        val second=checkNotNull(document.stageCompanion)
        check((document.stageThird!=null)==(thirdBytes!=null) && studioDevice==document.scene.device)
        val world=requireNotNull(scene)
        val loader=requireNotNull(assets)
        val transforms=engine.transformManager
        fun position(asset:FilamentAsset,x:Float,y:Float) {
            val instance=transforms.getInstance(asset.root)
            check(instance!=0)
            transforms.setTransform(instance,floatArrayOf(
                1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,1f,0f, x,y,0f,1f))
        }
        fun attachSlot(bytes:ByteBuffer,slot:StageCompanion,pixels:ScreenPixels?,x:Float,y:Float,third:Boolean) {
            val asset=requireNotNull(loader.createAsset(bytes))
            if(third) thirdAsset=asset else companionAsset=asset
            requireNotNull(resources).loadResources(asset)
            asset.releaseSourceData()
            position(asset,x,y)
            finishModel(asset,slot.finish)
            val manager=engine.renderableManager
            manager.setLayerMask(manager.getInstance(asset.getEntitiesByName("screen-glare").single()),0xff,0)
            configureModelShadows(asset)
            pixels?.let {
                val screen=manager.getInstance(asset.getEntitiesByName("screen").single())
                check(screen!=0 && manager.getPrimitiveCount(screen)==1)
                val staged=allocateStudioScreen(requireNotNull(manager.getMaterialInstanceAt(screen,0)),it)
                if(third) thirdScreen=staged else companionScreen=staged
                try {
                    manager.setMaterialInstanceAt(screen,0,staged.first)
                    engine.flushAndWait()
                } catch(failure:RuntimeException) {
                    throw NativeCleanupFailure(if(third) Slot.THIRD_SCREEN else Slot.COMPANION_SCREEN,failure)
                }
            }
            world.addEntities(asset.entities)
        }
        val placement=snapshot.placement
        trioDepth=placement.trio?.depth
        position(primary,-placement.offset,placement.upperY)
        attachSlot(companionBytes,second,snapshot.companion,placement.offset,placement.upperY,false)
        if(thirdBytes!=null) attachSlot(thirdBytes,checkNotNull(document.stageThird),snapshot.third,0f,placement.thirdY,true)
        snapshot.primary?.let(::setScreen)
    }

    private fun setDiagnosticScreen(pixels: ScreenPixels) {
        lifetime.requireReady()
        val entity = requireNotNull(model).getEntitiesByName("screen").single()
        val manager = engine.renderableManager
        val instance = manager.getInstance(entity)
        check(instance != 0 && manager.getPrimitiveCount(instance) == 1)
        val material = requireNotNull(manager.getMaterialInstanceAt(instance,0))
        check(material.material.hasParameter("baseColorMap"))
        val next = Texture.Builder().width(pixels.width).height(pixels.height).levels(1)
            .sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.SRGB8_A8).build(engine)
        val old = screenTexture
        // Own the new handle immediately; a JNI mutation failure is fatal, not a blind retry.
        screenTexture = next
        try {
            next.setImage(engine,0,Texture.PixelBufferDescriptor(pixels.rgba,Texture.Format.RGBA,Texture.Type.UBYTE))
            material.setParameter("baseColorMap",next,TextureSampler(TextureSampler.MagFilter.LINEAR))
            engine.flushAndWait()
            if (old != null) engine.destroyTexture(old)
            engine.flushAndWait()
        } catch (failure: RuntimeException) {
            throw NativeCleanupFailure(Slot.SCREEN_TEXTURE,failure)
        }
    }

    private fun loadModel(bytes: ByteBuffer) {
        val loader = requireNotNull(assets)
        val resourceLoader = requireNotNull(resources)
        val world = requireNotNull(scene)
        val asset = requireNotNull(loader.createAsset(bytes)) { "GLB import failed" }
        model = asset
        resourceLoader.loadResources(asset)
        asset.releaseSourceData()
        world.addEntities(asset.entities)
        if (studioSession) {
            screenOriginal = requireNotNull(engine.renderableManager.getMaterialInstanceAt(screenInstance(),0))
            // Hide before first render, including device replacement.
            val manager=engine.renderableManager
            val instance=manager.getInstance(asset.getEntitiesByName("screen-glare").single())
            check(instance!=0)
            manager.setLayerMask(instance,0xff,0)
            configureModelShadows(asset)
        }
    }

    fun replaceModel(bytes: ByteBuffer) {
        lifetime.requireReady()
        val previous = requireNotNull(model)
        if (studioSession) clearScreen()
        screenOriginal = null
        model = null
        try {
            engine.flushAndWait()
            requireNotNull(scene).removeEntities(previous.entities)
            requireNotNull(assets).destroyAsset(previous)
            engine.flushAndWait()
            destroyScreenTexture()
        } catch (failure: RuntimeException) {
            throw NativeCleanupFailure(Slot.MODEL, failure)
        }
        loadModel(bytes)
    }

    /** Native filtered self-shadowing only; no invisible floor or fabricated shadow matte. */
    private fun configureModelShadows(asset: FilamentAsset) {
        val manager = engine.renderableManager
        val screens = (asset.getEntitiesByName("screen").toList()+asset.getEntitiesByName("screen-glare").toList()).toSet()
        for (entity in asset.renderableEntities) {
            val instance = manager.getInstance(entity)
            val enabled = contactShadowsEnabled && entity !in screens
            manager.setCastShadows(instance,enabled)
            manager.setReceiveShadows(instance,enabled)
            manager.setScreenSpaceContactShadows(instance,enabled)
        }
    }

    fun contactShadows(enabled: Boolean) {
        lifetime.requireReady()
        check(studioSession)
        if (contactShadowsEnabled == enabled) return
        contactShadowsEnabled = enabled
        val manager = engine.lightManager
        val instance = manager.getInstance(lightEntity)
        check(instance != 0)
        if (enabled) {
            val options = LightManager.ShadowOptions().apply {
                mapSize = 1024
                shadowFar = 4f
                shadowNearHint = .05f
                shadowFarHint = 3f
                screenSpaceContactShadows = true
                stepCount = 12
                maxShadowDistance = .025f
                shadowBulbRadius = .045f
            }
            manager.setShadowOptions(instance,options)
        }
        manager.setShadowCaster(instance,enabled)
        model?.let(::configureModelShadows)
        view?.let(::configureViewShadows)
    }

    private fun configureViewShadows(target: View) {
        target.setShadowType(if (contactShadowsEnabled) View.ShadowType.PCSS else View.ShadowType.PCF)
        target.setShadowingEnabled(contactShadowsEnabled)
    }

    internal fun stageScreenPicker(rig:CameraRig,aspect:Double):FixedStageScreenPicker {
        lifetime.requireReady()
        val manager=engine.renderableManager
        val transforms=engine.transformManager
        val slots=listOf(FixedStageSlot.PRIMARY to model,FixedStageSlot.COMPANION to companionAsset,
            FixedStageSlot.THIRD to thirdAsset)
        val screens=slots.mapNotNull { (slot,asset) ->
            val entity=asset?.getEntitiesByName("screen")?.singleOrNull() ?: return@mapNotNull null
            val renderable=manager.getInstance(entity)
            val transform=transforms.getInstance(entity)
            if(renderable==0 || transform==0) return@mapNotNull null
            val bounds=manager.getAxisAlignedBoundingBox(renderable,null)
            val inverse=FloatArray(16)
            if(!android.opengl.Matrix.invertM(inverse,0,transforms.getWorldTransform(transform,null),0))
                return@mapNotNull null
            FixedStageScreenPicker.Screen(slot,inverse,bounds.center,bounds.halfExtent)
        }
        return FixedStageScreenPicker(rig,aspect,screens)
    }

    fun lighting(preset:StudioLighting,direction:SceneLightDirection?=null) {
        val ray=direction?.vector() ?: floatArrayOf(preset.x,preset.y,preset.z)
        applyLight(ray[0],ray[1],ray[2],preset.red,preset.green,preset.blue,
            preset.lux,StageCinemaTrack.reflectionYaw(preset))
    }

    /** A fixed Stage sample drives the native light and optics used by both still paths. */
    fun cinemaLook(sample:StageCinemaSample) {
        lifetime.requireReady()
        check(studioSession && companionAsset!=null && !surfaceBound)
        cinemaBlur=sample.blur
        applyLight(sample.directionX,sample.directionY,sample.directionZ,sample.red,sample.green,sample.blue,
            sample.lux,sample.reflectionYawDegrees)
    }

    private fun applyLight(x:Float,y:Float,z:Float,red:Float,green:Float,blue:Float,lux:Float,yawDegrees:Float) {
        lifetime.requireReady()
        val manager = engine.lightManager
        val instance = manager.getInstance(lightEntity)
        check(instance != 0)
        manager.setDirection(instance,x,y,z)
        manager.setColor(instance,red,green,blue)
        manager.setIntensity(instance,lux)
        scene?.indirectLight?.let { ibl ->
            val yaw=yawDegrees.toDouble()*Math.PI/180.0
            val c = kotlin.math.cos(yaw).toFloat()
            val s = kotlin.math.sin(yaw).toFloat()
            ibl.setRotation(floatArrayOf(c,0f,-s,0f,1f,0f,s,0f,c))
            ibl.setIntensity(26_000f)
        }
    }

    fun background(color: StudioBackground, customRgb: Int? = null) {
        lifetime.requireReady()
        val custom = customRgb
        if(custom==null) sky?.setColor(color.red, color.green, color.blue, 1f)
        else {
            val linear=com.androidmocks.model.ScreenshotPalette::linear
            sky?.setColor(linear((custom ushr 16) and 255),linear((custom ushr 8) and 255),linear(custom and 255),1f)
        }
        if (color.gradient) {
            val asset = backdrop ?: requireNotNull(requireNotNull(assets).createAsset(GradientBackdrop.glb())).also {
                backdrop = it // Track ownership before loading or mutating native resources.
                requireNotNull(resources).loadResources(it)
                it.releaseSourceData()
                val manager = engine.renderableManager
                for (entity in it.renderableEntities) {
                    val instance = manager.getInstance(entity)
                    manager.setLayerMask(instance,0xff,GradientBackdrop.LAYER)
                    manager.setCastShadows(instance,false)
                    manager.setReceiveShadows(instance,false)
                    manager.setCulling(instance,false)
                }
                requireNotNull(scene).addEntities(it.entities)
            }
            val manager = engine.renderableManager
            val instance = manager.getInstance(asset.renderableEntities.single())
            val material = requireNotNull(manager.getMaterialInstanceAt(instance,0))
            material.setParameter("baseColorFactor",color.red,color.green,color.blue,1f)
        }
        gradientActive = color.gradient
        view?.setVisibleLayers(GradientBackdrop.LAYER,if (gradientActive) GradientBackdrop.LAYER else 0)
    }

    /** Generator enclosure primitives are rail (0), front bezel (1), rear back (2).
     * Mutate glTF-owned instances only. No texture or native object allocation. */
    fun finish(value: StudioFinish) {
        lifetime.requireReady()
        check(studioSession)
        finishModel(requireNotNull(model),value)
    }

    private fun finishModel(asset:FilamentAsset,value:StudioFinish) {
        val entity = asset.getEntitiesByName("enclosure").single()
        val manager = engine.renderableManager
        val instance = manager.getInstance(entity)
        check(instance != 0 && manager.getPrimitiveCount(instance) == 3)
        val rail = requireNotNull(manager.getMaterialInstanceAt(instance,0))
        val rear = requireNotNull(manager.getMaterialInstanceAt(instance,2))
        check(rail.material.hasParameter("baseColorFactor") && rear.material.hasParameter("baseColorFactor"))
        val a = value.railLinear()
        val b = value.rearLinear()
        rail.setParameter("baseColorFactor",a[0],a[1],a[2],1f)
        rear.setParameter("baseColorFactor",b[0],b[1],b[2],1f)
    }

    fun glare(mode: com.androidmocks.model.StudioGlare) {
        lifetime.requireReady()
        check(studioSession)
        val manager=engine.renderableManager
        val entity=requireNotNull(model).getEntitiesByName("screen-glare").single()
        val instance=manager.getInstance(entity)
        check(instance!=0)
        if (!mode.visible) {
            manager.setLayerMask(instance,0xff,0)
            return
        }
        val material=requireNotNull(manager.getMaterialInstanceAt(instance,0))
        check(material.material.hasParameter("baseColorFactor") && material.material.hasParameter("roughnessFactor"))
        material.setParameter("baseColorFactor",.08f,.08f,.08f,mode.alpha)
        material.setParameter("roughnessFactor",mode.roughness)
        manager.setLayerMask(instance,0xff,1)
    }

    fun focus(mode: StudioFocus) {
        lifetime.requireReady()
        check(studioSession)
        if (focusMode == mode) return
        focusMode = mode
        view?.let { configureFocus(it,previewWidth,previewHeight) }
    }

    /** Keep the existing exposure; vary only the optical circle of confusion scale. */
    private fun configureFocus(target: View, width: Int, height: Int, transparentStill: Boolean = false) {
        target.setDepthOfFieldOptions(View.DepthOfFieldOptions().apply {
            val blur=cinemaBlur
            enabled = if(blur==null) focusMode.enabledForStill(width,height,transparentStill)
                else blur>0f && !transparentStill && minOf(width,height)>=64
            // Cinema is deliberately stronger than static portrait focus but
            // retains the same optical pass and maximum sampling radius.
            cocScale = if(blur==null) focusMode.scaleFor(focusRig) else StudioFocus.PORTRAIT.scaleFor(focusRig)*10f*blur
            foregroundRingCount = 3
            backgroundRingCount = 3
            fastGatherRingCount = 3
            maxForegroundCOC = 24
            maxBackgroundCOC = 24
        })
    }

    fun studioCamera(rig: CameraRig, width: Int, height: Int, updateBackdrop: Boolean = true,
        panoramaTile: Pair<Int,Int>? = null) {
        lifetime.requireReady()
        val lens = camera ?: return
        val eye = rig.position
        val up = rig.up
        val (near,far) = trioDepth?.let { depth ->
            // Stage cameras are fixed front-facing. Include the largest of
            // all three models rather than only the primary device's depth.
            val near=(rig.distanceMeters-depth-.02).coerceAtLeast(.001)
            near to maxOf(near+.1,rig.distanceMeters+depth+.02,if(gradientActive) 12.0 else 2.5)
        } ?: (studioDevice?.clipping(rig,gradientActive) ?: (.001 to 100.0))
        if(panoramaTile==null) {
            lens.setProjection(rig.verticalFovDegrees,width.toDouble()/height,near,far,Camera.Fov.VERTICAL)
        } else {
            val slice=TiledPanoramaFrustum.slice(panoramaTile.first,panoramaTile.second,
                StillSize(width,height),rig.verticalFovDegrees,near,far)
            lens.setProjection(Camera.Projection.PERSPECTIVE,slice.left,slice.right,
                slice.bottom,slice.top,slice.near,slice.far)
        }
        if (focusRig.verticalFovDegrees != rig.verticalFovDegrees) {
            focusRig = rig
            if (focusMode != StudioFocus.OFF) view?.let { configureFocus(it,previewWidth,previewHeight) }
        }
        lens.lookAt(eye.x, eye.y, eye.z, rig.target.x, rig.target.y, rig.target.z, up.x, up.y, up.z)
        val blur=cinemaBlur
        if(blur!=null && blur>0f) {
            // A small focus pull toward the viewer adds visible lens softness
            // to the fixed Stage, while the exposure and camera pose stay fixed.
            val opticalDistance=rig.distanceMeters*(1.0-.45*blur)
            val focal=lens.focalLength
            lens.setFocusDistance(maxOf(opticalDistance,focal+maxOf(.01,focal*.05)).toFloat())
        } else if (focusMode != StudioFocus.OFF) lens.setFocusDistance(focusMode.distanceMeters(rig,lens.focalLength))
        if (gradientActive && updateBackdrop) backdrop?.let {
            val manager = engine.transformManager
            manager.setTransform(manager.getInstance(it.root),GradientBackdrop.transform(rig,width,height))
        }
    }

    fun resize(width: Int, height: Int) {
        lifetime.requireReady()
        view?.viewport = Viewport(0, 0, width, height)
        previewWidth = width
        previewHeight = height
        if (studioSession && focusMode != StudioFocus.OFF) view?.let { configureFocus(it,width,height) }
    }

    fun cameraPose(yaw: Double, pitch: Double, distance: Double, width: Int, height: Int) {
        lifetime.requireReady()
        val lens = camera ?: return
        val aspect = width.toDouble() / height
        val radius = distance / minOf(1.0, aspect / 0.55)
        lens.setProjection(45.0, aspect, 0.01, 10.0, Camera.Fov.VERTICAL)
        lens.lookAt(radius * sin(yaw) * cos(pitch), radius * sin(pitch),
            radius * cos(yaw) * cos(pitch), 0.0, 0.0, 0.0, 0.0, 1.0, 0.0)
    }

    fun render(nanos: Long): Boolean {
        lifetime.requireReady()
        val target = binding.current ?: return false
        val draw = renderer ?: return false
        val renderView = view ?: return false
        if (!draw.beginFrame(target, nanos)) return false
        try { draw.render(renderView) } finally { draw.endFrame() }
        return true
    }

    /** Diagnostic only: an isolated session bound to a codec surface, never the live editor.
     * Caller drains codec concurrently and supplies explicit nonzero presentation timestamps.
     * False beginFrame is not retried or counted as an encoded frame.
     */
    internal fun renderEncoderProbe(rig: CameraRig,width: Int,height: Int,ptsNs: Long): Boolean {
        lifetime.requireReady()
        require(ptsNs>0 && width>0 && height>0)
        val target=requireNotNull(binding.current)
        val draw=requireNotNull(renderer)
        val renderView=requireNotNull(view)
        studioCamera(rig,width,height)
        resize(width,height)
        draw.setPresentationTime(ptsNs)
        if (!draw.beginFrame(target,System.nanoTime())) return false
        try { draw.render(renderView) } finally { draw.endFrame() }
        engine.flushAndWait()
        return true
    }

    /** Same engine, camera, geometry and lighting; temporary offscreen view and attachments. */
    fun captureStill(rig: CameraRig, previewWidth: Int, previewHeight: Int, size: StillSize,
        transparent: Boolean, exportRig: CameraRig, callback: (ByteBuffer) -> Unit) =
        captureStill(rig,previewWidth,previewHeight,size,transparent,exportRig,null,callback)

    /** The tile affects only the offscreen eye; the common preview camera is restored in finally. */
    fun captureStill(rig: CameraRig, previewWidth: Int, previewHeight: Int, size: StillSize,
        transparent: Boolean, exportRig: CameraRig, panoramaTile: Pair<Int,Int>?,
        callback: (ByteBuffer) -> Unit) {
        lifetime.requireReady()
        val draw = requireNotNull(renderer)
        val world = requireNotNull(scene)
        val lens = requireNotNull(camera)
        val oldClear = draw.clearOptions
        val rgba = ByteBuffer.allocateDirect(size.byteCount)
        var color: Texture? = null
        var depth: Texture? = null
        var target: RenderTarget? = null
        var offscreen: View? = null
        try {
            color = Texture.Builder().width(size.width).height(size.height).levels(1)
                .sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.RGBA8)
                .usage(Texture.Usage.COLOR_ATTACHMENT or Texture.Usage.SAMPLEABLE or Texture.Usage.BLIT_SRC)
                .build(engine)
            depth = Texture.Builder().width(size.width).height(size.height).levels(1)
                .sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.DEPTH24)
                .usage(Texture.Usage.DEPTH_ATTACHMENT).build(engine)
            target = RenderTarget.Builder().texture(RenderTarget.AttachmentPoint.COLOR0,color)
                .texture(RenderTarget.AttachmentPoint.DEPTH,depth).build(engine)
            offscreen = engine.createView()
            offscreen.scene = world
            offscreen.camera = lens
            offscreen.viewport = Viewport(0,0,size.width,size.height)
            offscreen.renderTarget = target
            if (studioSession) {
                configureViewShadows(offscreen)
            }
            offscreen.blendMode = if (transparent) View.BlendMode.TRANSLUCENT else View.BlendMode.OPAQUE
            // Filament temporal dithering adds noise to RGBA, including alpha. For an
            // exported matte retain exact zero and full coverage; do not clamp real edges.
            if (transparent) offscreen.setDithering(View.Dithering.NONE)
            offscreen.setVisibleLayers(GradientBackdrop.LAYER,
                if (gradientActive && !transparent) GradientBackdrop.LAYER else 0)
            if (transparent) world.skybox = null
            draw.clearOptions = Renderer.ClearOptions(0.0,0.0,0.0,0.0,0,true,true)
            // Anchor the gradient quad to preview geometry so the exported region is a crop,
            // not a newly stretched gradient. Camera changes below preserve that transform.
            studioCamera(rig,previewWidth,previewHeight)
            studioCamera(exportRig,size.width,size.height,updateBackdrop=false,panoramaTile=panoramaTile)
            if (studioSession) configureFocus(offscreen,size.width,size.height,transparent)
            draw.renderStandaloneView(offscreen)
            val descriptor = PixelBufferDescriptor(rgba,Texture.Format.RGBA,Texture.Type.UBYTE)
            descriptor.setCallback(Handler(Looper.getMainLooper()), Runnable { callback(rgba) })
            draw.readPixels(target,0,0,size.width,size.height,descriptor)
            // Submit and retire native commands before deleting their attachments. The descriptor
            // itself owns the buffer until its asynchronous callback; never wait on the UI callback.
            engine.flushAndWait()
        } finally {
            try {
                world.skybox = sky
                draw.clearOptions = oldClear
                studioCamera(rig,previewWidth,previewHeight)
                offscreen?.let {
                    it.renderTarget = null
                    engine.destroyView(it)
                }
                target?.let(engine::destroyRenderTarget)
                depth?.let(engine::destroyTexture)
                color?.let(engine::destroyTexture)
                engine.flushAndWait()
            } catch (failure: RuntimeException) {
                throw NativeCleanupFailure(Slot.VIEW,failure)
            }
        }
    }

    fun close() {
        lifetime.checkOwner()
        // Remove all externally usable handles before entering native teardown.
        binding.detach()
        resources = null
        assets = null
        materials = null
        sky = null
        view = null
        renderer = null
        scene = null
        camera = null
        lightEntity = 0
        cameraEntity = 0
        lifetime.close()
    }
}
