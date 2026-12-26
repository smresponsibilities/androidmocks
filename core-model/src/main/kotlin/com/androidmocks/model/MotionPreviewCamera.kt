package com.androidmocks.model

/** The editable still camera and the motion viewport can use one exact sampled pose. */
object MotionPreviewCamera {
    fun sample(scene: Scene,expected: MotionTimeline,timeUs: Long): Scene? {
        if (scene.motion !== expected || timeUs !in 0..expected.durationUs) return null
        val view=scene.withStudioRig(expected.evaluate(timeUs))
        return if (view==scene) scene else view
    }
}
