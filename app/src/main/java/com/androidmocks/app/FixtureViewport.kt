package com.androidmocks.app

import android.content.Context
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
import com.google.android.filament.Renderer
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

/** All native resources are confined to the main thread and to one surface lifetime. */
internal class FixtureViewport(
    context: Context,
) : SurfaceView(context), SurfaceHolder.Callback {
    var statusListener: ((Int) -> Unit)? = null
    private var session: RenderSession? = null
    private var active = false
    private var disposed = false
    private var ready = false
    private var scheduled = false
    private var yaw = 0.0
    private var pitch = 0.0
    private var distance = 0.30
    private var lastX = 0f
    private var lastY = 0f
    private var w = 0
    private var h = 0
    private val choreographer = Choreographer.getInstance()
    private val frameCallback = Choreographer.FrameCallback { nanos ->
        scheduled = false
        val current = session
        if (active && !disposed && current != null && w > 0 && h > 0) {
            try {
                current.cameraPose(yaw, pitch, distance, w, h)
                if (current.render(nanos) && !ready) {
                    ready = true
                    statusListener?.invoke(R.string.fixture_ready)
                    Log.i(TAG, "Rendered original GLB fixture")
                }
                schedule()
            } catch (e: RuntimeException) {
                fail(e)
            }
        }
    }

    init {
        contentDescription = context.getString(R.string.fixture_viewport)
        holder.addCallback(this)
    }

    fun setActive(value: Boolean) {
        active = value
        if (value) schedule() else stopFrames()
    }

    private fun schedule() {
        if (!scheduled && active && !disposed && session != null && w > 0 && h > 0) {
            scheduled = true
            choreographer.postFrameCallback(frameCallback)
        }
    }

    private fun stopFrames() {
        choreographer.removeFrameCallback(frameCallback)
        scheduled = false
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (disposed) return
        release()
        statusListener?.invoke(R.string.fixture_waiting)
        try {
            Filament.init()
            Gltfio.init()
            // This is a bounded, bundled fixture, never user input.
            val bytes = context.assets.open("fixture.glb").use { it.readBytes() }
            require(bytes.size in 1..20_000)
            session = RenderSession.open(holder.surface, ByteBuffer.wrap(bytes))
        } catch (e: RuntimeException) {
            fail(e)
        } catch (e: java.io.IOException) {
            fail(e)
        } catch (e: LinkageError) {
            fail(e)
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        w = width
        h = height
        try {
            if (width > 0 && height > 0) session?.resize(width, height)
            schedule()
        } catch (e: RuntimeException) {
            fail(e)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        release()
        w = 0
        h = 0
    }

    fun reset() {
        yaw = 0.0
        pitch = 0.0
        distance = 0.30
    }

    fun zoom(factor: Double) {
        distance = (distance * factor).coerceIn(0.18, 0.65)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                yaw = (yaw - (event.x - lastX) * 0.008) % (Math.PI * 2)
                pitch = (pitch + (event.y - lastY) * 0.008).coerceIn(-1.25, 1.25)
                lastX = event.x
                lastY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> { performClick(); return true }
            MotionEvent.ACTION_CANCEL -> return true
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
        release()
    }

    private fun fail(error: Throwable) {
        Log.e(TAG, "Fixture renderer failed", error)
        release()
        statusListener?.invoke(R.string.fixture_error)
    }

    private fun release() {
        stopFrames()
        val old = session
        session = null
        ready = false
        old?.close()
    }

    private companion object { const val TAG = "AndroidMocksFixture" }
}

/** Owns exactly one engine, native surface and asset. Close only on the owner thread. */
private class RenderSession private constructor(private val engine: Engine) {
    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var view: View? = null
    private var camera: Camera? = null
    private var cameraEntity = 0
    private var lightEntity = 0
    private var swap: SwapChain? = null
    private var sky: Skybox? = null
    private var materials: UbershaderProvider? = null
    private var assets: AssetLoader? = null
    private var resources: ResourceLoader? = null
    private var model: FilamentAsset? = null
    private var closed = false

    companion object {
        fun open(surface: Surface, bytes: ByteBuffer): RenderSession {
            val owner = RenderSession(Engine.create(Engine.Backend.OPENGL))
            try {
                owner.initialize(surface, bytes)
                return owner
            } catch (e: RuntimeException) {
                owner.close()
                throw e
            } catch (e: LinkageError) {
                owner.close()
                throw e
            }
        }
    }

    private fun initialize(surface: Surface, bytes: ByteBuffer) {
        renderer = engine.createRenderer()
        val world = engine.createScene().also { scene = it }
        val renderView = engine.createView().also { view = it }
        cameraEntity = EntityManager.get().create()
        val lens = engine.createCamera(cameraEntity).also { camera = it }
        lens.setExposure(16f, 1f / 125f, 100f)
        renderView.scene = world
        renderView.camera = lens
        val background = Skybox.Builder().color(0.10f, 0.12f, 0.16f, 1f).build(engine)
        sky = background
        world.skybox = background
        lightEntity = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1f, 1f, 1f).intensity(100_000f)
            .direction(-0.3f, -0.5f, -1f).build(engine, lightEntity)
        world.addEntity(lightEntity)
        val provider = UbershaderProvider(engine).also { materials = it }
        val loader = AssetLoader(engine, provider, EntityManager.get()).also { assets = it }
        val resourceLoader = ResourceLoader(engine).also { resources = it }
        val asset = requireNotNull(loader.createAsset(bytes)) { "GLB import failed" }
        model = asset
        resourceLoader.loadResources(asset)
        asset.releaseSourceData()
        world.addEntities(asset.entities)
        swap = engine.createSwapChain(surface)
    }

    fun resize(width: Int, height: Int) {
        view?.viewport = Viewport(0, 0, width, height)
    }

    fun cameraPose(yaw: Double, pitch: Double, distance: Double, width: Int, height: Int) {
        val lens = camera ?: return
        val aspect = width.toDouble() / height
        val radius = distance / minOf(1.0, aspect / 0.55)
        lens.setProjection(45.0, aspect, 0.01, 10.0, Camera.Fov.VERTICAL)
        lens.lookAt(radius * sin(yaw) * cos(pitch), radius * sin(pitch),
            radius * cos(yaw) * cos(pitch), 0.0, 0.0, 0.0, 0.0, 1.0, 0.0)
    }

    fun render(nanos: Long): Boolean {
        val target = swap ?: return false
        val draw = renderer ?: return false
        val renderView = view ?: return false
        if (!draw.beginFrame(target, nanos)) return false
        try { draw.render(renderView) } finally { draw.endFrame() }
        return true
    }

    fun close() {
        if (closed) return
        closed = true
        swap?.let { engine.destroySwapChain(it) }
        engine.flushAndWait()
        model?.let {
            scene?.removeEntities(it.entities)
            assets?.destroyAsset(it)
        }
        resources?.destroy()
        assets?.destroy()
        materials?.destroyMaterials()
        materials?.destroy()
        scene?.skybox = null
        sky?.let { engine.destroySkybox(it) }
        view?.let { engine.destroyView(it) }
        renderer?.let { engine.destroyRenderer(it) }
        scene?.let { engine.destroyScene(it) }
        if (lightEntity != 0) {
            engine.destroyEntity(lightEntity)
            EntityManager.get().destroy(lightEntity)
        }
        if (cameraEntity != 0) {
            engine.destroyCameraComponent(cameraEntity)
            EntityManager.get().destroy(cameraEntity)
        }
        engine.destroy()
    }
}
