package com.androidmocks.app

import android.content.Context
import android.view.Surface
import com.androidmocks.model.VideoExportPlan
import com.google.android.filament.Filament
import com.google.android.filament.gltfio.Gltfio
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** One export-worker-owned Filament session, independent of the editor.
 * The caller owns the codec Surface, must keep it alive until close returns,
 * and must not release native handles after an uncertain teardown.
 * Uses output-aspect projection at the authored vertical FOV, not a claim
 * of matching the current still-preview crop or measured physical fidelity.
 */
internal class VideoSceneRenderer private constructor(
    private val plan: VideoExportPlan,
    private var session: RenderSession?,
) : AutoCloseable {
    private val owner = Thread.currentThread()
    private var next = 0L
    private var poisoned = false

    /** Owner-thread replacement. No asynchronous codec-owned buffer escapes.
     * The static screen hash contract is intentionally not reused for recordings.
     */
    fun replaceRecordingScreen(pixels: ScreenPixels) {
        check(Thread.currentThread()===owner)
        check(!poisoned && next<plan.frameCount && plan.screenSha256==null)
        require(pixels.height==1536 && pixels.width==(1536*plan.scene.device.screenAspect).roundToInt())
        try {
            checkNotNull(session).setScreen(pixels)
        } catch(failure: NativeCleanupFailure) {
            poisoned=true
            throw failure
        } catch(failure: Error) {
            poisoned=true
            throw failure
        }
    }

    fun renderFrame(index: Long) {
        check(Thread.currentThread() === owner)
        check(!poisoned && index == next && index < plan.frameCount)
        val renderer = checkNotNull(session)
        val size = plan.output.size
        val ptsNs = Math.multiplyExact(Math.addExact(plan.timestampUs(index), 1L), 1_000L)
        try {
            // Preserve the exact nonzero timestamp origin and ordering of the
            // independently verified Route A probe. No skipped-frame retry.
            check(renderer.renderEncoderFrame(plan.rigAt(index), size.width, size.height, ptsNs)) {
                "Video frame $index rejected"
            }
            next++
        } catch (failure: NativeCleanupFailure) {
            poisoned = true
            throw failure
        } catch (failure: Error) {
            poisoned = true
            throw failure
        }
    }

    override fun close() {
        check(Thread.currentThread() === owner)
        check(!poisoned) { "Native video ownership uncertain; do not continue teardown" }
        val renderer = session ?: return
        session = null
        renderer.close()
    }

    companion object {
        fun open(context: Context, plan: VideoExportPlan, screen: FrozenVideoScreen?,
                 surface: Surface): VideoSceneRenderer {
            check(surface.isValid)
            require(plan.screenSha256 == screen?.sha256) { "Screen snapshot identity mismatch" }
            val scene = plan.scene
            if (screen != null) {
                require(screen.height == 1536 && screen.width == (1536 * scene.device.screenAspect).roundToInt()) {
                    "Fitted screen dimensions do not match the selected device"
                }
            }
            val model = context.assets.open(scene.device.assetName).use { it.readBytes() }
            require(model.size in 1..200_000)
            val probe = context.assets.open("studio-reflections.amibl").use { it.readBytes() }
            // Read-only packaged assets and owned pixel storage, no editor View.
            Filament.init()
            Gltfio.init()
            val render = RenderSession.open(ByteBuffer.wrap(model), probe)
            try {
                render.studioDevice = scene.device
                render.background(scene.background, scene.customBackgroundRgb)
                render.lighting(scene.lighting,scene.lightAim)
                render.contactShadows(scene.contactShadows,scene.shadowPlacement)
                val size = plan.output.size
                render.resize(size.width, size.height)
                render.focus(scene.focus,scene.focusDistanceMeters)
                render.finish(scene.finish)
                render.glare(scene.glare)
                screen?.let { render.setScreen(ScreenPixels(it.width, it.height, it.uploadBuffer())) }
                render.attach(surface)
                return VideoSceneRenderer(plan, render)
            } catch (failure: NativeCleanupFailure) {
                // Existing native policy: do not guess which resource is live.
                throw failure
            } catch (failure: RuntimeException) {
                try { render.close() } catch (cleanup: NativeCleanupFailure) {
                    cleanup.addSuppressed(failure)
                    throw cleanup
                }
                throw failure
            }
            // Do not attempt additional JNI cleanup on Error.
        }
    }
}
