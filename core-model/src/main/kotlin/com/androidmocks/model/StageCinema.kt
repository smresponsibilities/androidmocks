package com.androidmocks.model

import kotlin.math.*

enum class StageCinemaEasing(val curve:MotionEase) {
    LINEAR(MotionEase.LINEAR), SMOOTH(MotionEase.SMOOTH),
    EASE_IN(MotionEase.EASE_IN), EASE_OUT(MotionEase.EASE_OUT),
}

/** Tempo presets only: authored lighting and blur endpoints remain intact. */
enum class StageCinemaMotionPreset(val durationMs:Int,val easing:StageCinemaEasing) {
    QUICK_RISE(1_000,StageCinemaEasing.EASE_OUT),
    SOFT_BLEND(2_000,StageCinemaEasing.SMOOTH),
    SLOW_ARRIVAL(4_000,StageCinemaEasing.EASE_IN),
    HARD_CUT(0,StageCinemaEasing.LINEAR),
}

data class SceneLightDirection(val azimuthDeg: Float, val elevationDeg: Float) {
    init {
        require(azimuthDeg in -180f..180f && elevationDeg in 5f..85f)
    }

    fun vector(): FloatArray {
        val az = Math.toRadians(azimuthDeg.toDouble())
        val el = Math.toRadians(elevationDeg.toDouble())
        return floatArrayOf((-cos(el)*sin(az)).toFloat(), (-sin(el)).toFloat(), (-cos(el)*cos(az)).toFloat())
    }

    fun interpolate(target: SceneLightDirection, t: Double): SceneLightDirection {
        val arc = (target.azimuthDeg - azimuthDeg + 540f) % 360f - 180f
        return SceneLightDirection(((azimuthDeg + arc*t + 540) % 360 - 180).toFloat(),
            (elevationDeg + (target.elevationDeg-elevationDeg)*t).toFloat())
    }

    companion object {
        fun from(light: StudioLighting) = SceneLightDirection(
            Math.toDegrees(atan2(-light.x.toDouble(), -light.z.toDouble())).toFloat(),
            Math.toDegrees(atan2(-light.y.toDouble(), hypot(light.x.toDouble(), light.z.toDouble())))
                .toFloat().coerceIn(5f,85f))
    }
}

data class StageCinemaKeyframe(val light:StudioLighting,val blurPercent:Int,val direction:SceneLightDirection?=null) {
    init { require(blurPercent in 0..100) }
}

data class StageCinemaSample(
    val directionX:Float,val directionY:Float,val directionZ:Float,
    val red:Float,val green:Float,val blue:Float,val lux:Float,
    val reflectionYawDegrees:Float,val blur:Float,
)

/** An independent, bounded Stage appearance timeline. It never rewrites a camera timeline. */
data class StageCinemaTrack(
    val start:StageCinemaKeyframe,
    val end:StageCinemaKeyframe,
    val durationMs:Int=2_000,
    val easing:StageCinemaEasing=StageCinemaEasing.SMOOTH,
) {
    init {
        require(durationMs in MIN_DURATION_MS..MAX_DURATION_MS ||
            (durationMs==0 && easing==StageCinemaEasing.LINEAR))
    }

    val hardCut get()=durationMs==0

    fun withPreset(preset:StageCinemaMotionPreset)=copy(durationMs=preset.durationMs,easing=preset.easing)

    /** The old time-based sampler stays exact; a cut is right-continuous at t=0. */
    fun sampleAt(elapsedMs:Int):StageCinemaSample {
        require(elapsedMs in 0..durationMs)
        return interpolate(if(hardCut) 1.0 else easing.curve.value(elapsedMs.toDouble()/durationMs))
    }

    /** Preserve the user's chosen side of a cut without inventing an elapsed time. */
    fun previewMark(percent:Int):Int {
        require(percent in 0..100)
        return if(!hardCut) percent else if(percent<CUT_BOUNDARY_PERCENT) 0 else 100
    }

    /** Shared by the on-screen render and Gallery capture for the exact same mark. */
    fun sampleAtPercent(percent:Int):StageCinemaSample {
        val mark=previewMark(percent)
        return if(hardCut) interpolate(mark/100.0) else sampleAt(durationMs*mark/100)
    }

    private fun interpolate(t:Double):StageCinemaSample {
        val a=start.light
        val b=end.light
        fun mix(first:Float,last:Float)=(first+(last-first)*t).toFloat()
        val authored = when (t) {
            0.0 -> start.direction?.vector()
            1.0 -> end.direction?.vector()
            else -> if (start.direction != null || end.direction != null)
                (start.direction ?: SceneLightDirection.from(a))
                    .interpolate(end.direction ?: SceneLightDirection.from(b),t).vector()
            else null
        }
        val dx=authored?.get(0) ?: mix(a.x,b.x)
        val dy=authored?.get(1) ?: mix(a.y,b.y)
        val dz=authored?.get(2) ?: mix(a.z,b.z)
        // All supported presets keep Y negative; their convex blend cannot be zero.
        val length=sqrt(dx*dx+dy*dy+dz*dz)
        val ay=reflectionYaw(a)
        val by=reflectionYaw(b)
        val shortest=(by-ay+540f)%360f-180f
        return StageCinemaSample(dx/length,dy/length,dz/length,
            mix(a.red,b.red),mix(a.green,b.green),mix(a.blue,b.blue),mix(a.lux,b.lux),
            (ay+shortest*t).toFloat(),
            mix(start.blurPercent/100f,end.blurPercent/100f))
    }

    companion object {
        const val CUT_BOUNDARY_PERCENT=50
        const val MIN_DURATION_MS=250
        const val MAX_DURATION_MS=30_000
        fun from(light:StudioLighting)=StageCinemaTrack(StageCinemaKeyframe(light,0),StageCinemaKeyframe(light,0))

        fun reflectionYaw(light:StudioLighting)=when(light) {
            StudioLighting.NEUTRAL -> 0f
            StudioLighting.WARM -> -30f
            StudioLighting.EDGE -> 55f
            StudioLighting.REAR -> 180f
        }
    }
}
