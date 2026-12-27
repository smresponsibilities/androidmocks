package com.androidmocks.model

/** Original camera motions; no competitor media, thumbnails or animation assets. */
enum class StudioMotionPreset {
    ORBIT_REVEAL, PUSH_IN;

    /** An appended move starts at the camera at its splice, not the end it just authored.
     * Keep that starting pose selected so Replace without a camera edit is a no-op. */
    fun appendTo(scene:Scene):MotionStoryboard.Edit? {
        val previous=scene.motion
        val start=previous?.keyframes?.last()?.rig ?: scene.studioRig ?: scene.device.homeRig()
        val added=keyframes(start,scene.device)
        val selection=previous?.keyframes?.lastIndex ?: 0
        val timeline=try {
            if(previous==null) MotionTimeline(added) else {
                // Give the old terminal slot its new outgoing move, but keep
                // the existing terminal dwell and all prior poses/timing.
                val terminal=previous.keyframes.last()
                previous.replace(selection,terminal.copy(transitionUs=added.first().transitionUs,
                    ease=added.first().ease)).append(added.drop(1))
            }
        } catch (_:IllegalArgumentException) {
            return null
        }
        return MotionStoryboard.Edit(timeline,selection)
    }

    fun keyframes(start: CameraRig, device: StudioDevice): List<MotionKeyframe> {
        val end = when (this) {
            ORBIT_REVEAL -> start.orbit(55.0,-10.0)
            PUSH_IN -> device.bound(start.dolly(.72))
        }
        return listOf(MotionKeyframe(start,500_000,1_500_000),MotionKeyframe(end,500_000,1_000_000))
    }
}
