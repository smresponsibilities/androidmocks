package com.androidmocks.model

import kotlin.math.sqrt

enum class StageCinemaEasing(val curve:MotionEase) {
    LINEAR(MotionEase.LINEAR), SMOOTH(MotionEase.SMOOTH),
    EASE_IN(MotionEase.EASE_IN), EASE_OUT(MotionEase.EASE_OUT),
}

data class StageCinemaKeyframe(val light:StudioLighting,val blurPercent:Int) {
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
    init { require(durationMs in MIN_DURATION_MS..MAX_DURATION_MS) }

    fun sampleAt(elapsedMs:Int):StageCinemaSample {
        require(elapsedMs in 0..durationMs)
        val t=easing.curve.value(elapsedMs.toDouble()/durationMs)
        val a=start.light
        val b=end.light
        fun mix(first:Float,last:Float)=(first+(last-first)*t).toFloat()
        val dx=mix(a.x,b.x)
        val dy=mix(a.y,b.y)
        val dz=mix(a.z,b.z)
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
