package com.androidmocks.model

/** The editable still camera and the motion viewport can use one exact sampled pose. */
object MotionPreviewCamera {
    /** A look or still-framing edit is not a request to change the currently reviewed pose.
     * Keep the exact microsecond only on the same authored timeline and camera. */
    fun afterSceneEdit(before: Scene, after: Scene, pausedAtUs: Long?): Long? {
        val source=before.motion ?: return null
        if (pausedAtUs==null || pausedAtUs !in 0..source.durationUs || after.motion!==source) return null
        val lookAndFraming=before.copy(
            background=after.background,customBackgroundRgb=after.customBackgroundRgb,
            lighting=after.lighting,finish=after.finish,contactShadows=after.contactShadows,
            focus=after.focus,glare=after.glare,screenFit=after.screenFit,stillExport=after.stillExport,
        )
        return pausedAtUs.takeIf { lookAndFraming==after }
    }

    fun sample(scene: Scene,expected: MotionTimeline,timeUs: Long): Scene? {
        if (scene.motion !== expected || timeUs !in 0..expected.durationUs) return null
        val view=scene.withStudioRig(expected.evaluate(timeUs))
        return if (view==scene) scene else view
    }
}
