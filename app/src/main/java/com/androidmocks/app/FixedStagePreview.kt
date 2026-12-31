package com.androidmocks.app

import android.content.Context
import com.androidmocks.model.CameraRig
import com.androidmocks.model.StillSize
import com.androidmocks.model.StillAspect
import com.androidmocks.model.StudioDevice
import com.google.android.filament.Filament
import com.google.android.filament.gltfio.Gltfio
import java.nio.ByteBuffer
import kotlin.math.hypot
import kotlin.math.tan

/** Derived presentation geometry only. Saving a Stage never serializes native transforms. */
internal data class FixedStagePlacement(val offset:Float,val extent:Double,val upperY:Float=0f,val thirdY:Float=0f,
    val trio:TrioFrameBounds?=null) {
    data class TrioFrameBounds(val horizontal:Double,val vertical:Double,val depth:Double)
    fun frontRig(aspect:Double):CameraRig {
        require(aspect.isFinite() && aspect in 0.5..3.0)
        val halfFov=tan(Math.toRadians(StudioDevice.HOME_FOV/2))
        // Bound a sphere around both original device models, leaving a margin
        // in the smaller view dimension. Keep this slice fixed and front-facing.
        val distance=trio?.let {
            // Fit both projected axes at the nearest allowed surface depth;
            // using a single enclosing sphere wastes space in narrow portraits.
            it.depth+maxOf(it.horizontal/aspect,it.vertical)/halfFov*1.10
        } ?: (extent+extent/(halfFov*minOf(aspect,1.0))*1.10)
        return CameraRig(distanceMeters=distance,verticalFovDegrees=StudioDevice.HOME_FOV)
    }

    companion object {
        fun of(primary:StudioDevice,companion:StudioDevice,third:StudioDevice?=null):FixedStagePlacement {
            val top=maxOf(primary.boundingRadius,companion.boundingRadius)
            val offset=((primary.boundingRadius+companion.boundingRadius+0.018)/2).toFloat()
            if(third==null) return FixedStagePlacement(offset,offset+top)
            // Two upper screens retain their side-of-frame identity; the third
            // owns a separate lower lane. The spheres cannot overlap.
            val lower=third.boundingRadius
            val separation=((top+lower+0.018)/2).toFloat()
            val depth=maxOf(top,lower)
            return FixedStagePlacement(offset,maxOf(hypot(offset.toDouble(),separation.toDouble())+top,
                separation+lower),separation,-separation,TrioFrameBounds(maxOf(offset+top,lower),separation+depth,depth))
        }
    }
}

internal class FixedStageSnapshot(val document:ProjectDocument,val primary:ScreenPixels?,val companion:ScreenPixels?,
    val third:ScreenPixels?=null) {
    val model=checkNotNull(document.stageCompanion)
    val thirdModel=document.stageThird
    val placement=FixedStagePlacement.of(document.scene.device,model.device,thirdModel?.device)

    init {
        require((document.screenMedia!=null)==(primary!=null))
        require((model.screenMedia!=null)==(companion!=null))
        require((thirdModel?.screenMedia!=null)==(third!=null))
    }
}

/** Render an immutable stage snapshot; no project write or export permission is involved. */
internal object FixedStagePreview {
    /** Use the authored preview ratio, not a crop of the old landscape frame. */
    fun frameSize(aspect:StillAspect):StillSize = aspect.size(640) ?: StillSize(640,400)

    /** Returns a prepared but unbound native scene to an owner on the current thread. */
    fun open(context:Context,snapshot:FixedStageSnapshot,cinemaPercent:Int=0):RenderSession {
        require(cinemaPercent in 0..100)
        val track=snapshot.document.stageCinema
        check(track!=null || cinemaPercent==0)
        val sample=track?.sampleAtPercent(cinemaPercent)
        Filament.init()
        Gltfio.init()
        fun asset(name:String)=context.assets.open(name).use { it.readBytes() }
        val scene=snapshot.document.scene
        val primaryBytes=ByteBuffer.wrap(asset(scene.device.assetName))
        val companionBytes=ByteBuffer.wrap(asset(snapshot.model.device.assetName))
        val thirdBytes=snapshot.thirdModel?.let { ByteBuffer.wrap(asset(it.device.assetName)) }
        val probe=asset("studio-reflections.amibl")
        val session=RenderSession.open(primaryBytes,probe)
        try {
            session.studioDevice=scene.device
            session.background(scene.background,scene.customBackgroundRgb)
            session.lighting(scene.lighting,scene.lightDirection)
            session.finish(scene.finish)
            session.attachFixedStage(snapshot,companionBytes,thirdBytes)
            sample?.let(session::cinemaLook)
            return session
        } catch(fatal:NativeCleanupFailure) {
            throw fatal // Never guess ownership after a failed native mutation.
        } catch(failure:RuntimeException) {
            closeAfterFailure(session,failure)
        }
    }

    fun capture(session:RenderSession,snapshot:FixedStageSnapshot,size:StillSize,done:(ByteBuffer)->Unit) {
        require(size.width in 128..1024 && size.height in 128..1024)
        val rig=snapshot.placement.frontRig(size.width.toDouble()/size.height)
        session.captureStill(rig,size.width,size.height,size,false,rig,done)
    }

    /** One bounded GPU target. The gradient and optical camera see the full strip dimensions. */
    fun capturePanoramaTile(session:RenderSession,snapshot:FixedStageSnapshot,
        slide:StillSize,index:Int,count:Int,done:(ByteBuffer)->Unit) {
        require(count in 2..5 && index in 0 until count)
        require(slide.width in 128..1080 && slide.height in 128..1920)
        val fullWidth=slide.width*count
        val rig=snapshot.placement.frontRig(fullWidth.toDouble()/slide.height)
        session.captureStill(rig,fullWidth,slide.height,slide,false,rig,index to count,done)
    }

    fun render(context:Context,snapshot:FixedStageSnapshot,size:StillSize,cinemaPercent:Int=0,done:(ByteBuffer)->Unit) {
        val session=open(context,snapshot,cinemaPercent)
        try {
            capture(session,snapshot,size,done)
        } catch(fatal:NativeCleanupFailure) {
            throw fatal
        } catch(failure:RuntimeException) {
            closeAfterFailure(session,failure)
        }
        session.close()
    }

    fun renderPickable(context:Context,snapshot:FixedStageSnapshot,size:StillSize,cinemaPercent:Int,
        done:(ByteBuffer,FixedStageScreenPicker)->Unit) {
        val session=open(context,snapshot,cinemaPercent)
        try {
            val aspect=size.width.toDouble()/size.height
            val picker=session.stageScreenPicker(snapshot.placement.frontRig(aspect),aspect)
            capture(session,snapshot,size) { done(it,picker) }
        } catch(fatal:NativeCleanupFailure) {
            throw fatal
        } catch(failure:RuntimeException) {
            closeAfterFailure(session,failure)
        }
        session.close()
    }

    private fun closeAfterFailure(session:RenderSession,failure:RuntimeException):Nothing {
        try { session.close() } catch(cleanup:NativeCleanupFailure) {
            cleanup.addSuppressed(failure)
            throw cleanup
        }
        throw failure
    }
}
