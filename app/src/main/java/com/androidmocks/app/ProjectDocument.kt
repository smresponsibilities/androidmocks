package com.androidmocks.app

import com.androidmocks.model.*

/** Only private, validated content identities. No picker URI or source path. */
internal data class ProjectMedia(val sha256: String, val mimeType: String,
    val width: Int, val height: Int, val byteSize: Long) {
    init {
        require(sha256.matches(Regex("[0-9a-f]{64}")))
        require(mimeType in setOf("image/png", "image/jpeg", "image/webp"))
        // Stored dimensions describe the bounded, orientation-correct decoded preview.
        require(width in 1..2048 && height in 1..2048)
        require(byteSize in 1..50L * 1024 * 1024)
    }
}

/** Persisted metadata for a hash-verified admitted SDR recording. Rebuild the bounded
 * timestamp index from the pinned source; never trust persisted decoder state.
 */
internal data class ProjectRecording(val sha256: String, val byteSize: Long,
    val width: Int, val height: Int, val rotation: Int,
    val colorTransfer: Int?, val originUs: Long, val durationUs: Long,
    val sampleCount: Int, val trimStartUs: Long = 0, val trimEndUs: Long = durationUs) {
    init {
        require(sha256.matches(Regex("[0-9a-f]{64}")))
        require(byteSize in 1..200L*1024*1024)
        require(width in 1..4096 && height in 1..4096 && width.toLong()*height<=8_388_608L)
        require(rotation in setOf(0,90,180,270))
        // Android COLOR_TRANSFER_SDR_VIDEO == 3; unspecified is 0 or null.
        require(colorTransfer==null || colorTransfer in setOf(0,3))
        require(durationUs in 1..RecordingTimeline.MAX_DURATION_US)
        require(originUs in 0..Long.MAX_VALUE-durationUs)
        require(sampleCount in 1..RecordingTimeline.MAX_SAMPLES)
        require(trimStartUs in 0 until trimEndUs && trimEndUs<=durationUs)
    }
    val trimDurationUs: Long get() = trimEndUs-trimStartUs
}

/** Studio project contract. Render and export jobs use immutable snapshots. */
internal data class ProjectDocument(val projectId: String, val revision: Long,
    val scene: Scene, val screenMedia: ProjectMedia?, val screenFit: String,
    val motionIndex: Int = 0, val recording: ProjectRecording? = null) {
    init {
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        require(revision in 0..Long.MAX_VALUE-1)
        require(screenFit in setOf("CONTAIN", "COVER"))
        require(screenMedia==null || recording==null) { "Photo and recording are mutually exclusive" }
        val rig = requireNotNull(scene.studioRig)
        require(scene == scene.withStudioRig(rig)) { "Studio camera and rig must agree" }
        require(scene.durationUs in 0..MotionTimeline.MAX_DURATION_US)
        require(motionIndex in 0..(scene.motion?.keyframes?.lastIndex ?: 0))
        // Do not clamp legacy camera poses, nor silently discard a timeline on restore.
        require((scene.motion?.keyframes?.size ?: 0) <= MotionTimeline.MAX_KEYFRAMES)
    }
    val mediaHashes: Set<String> get() = setOfNotNull(screenMedia?.sha256,recording?.sha256)

    fun edit(scene: Scene = this.scene, screenMedia: ProjectMedia? = this.screenMedia,
        screenFit: String = this.screenFit, motionIndex: Int = this.motionIndex,
        recording: ProjectRecording? = this.recording): ProjectDocument {
        val next = copy(scene = scene, screenMedia = screenMedia, screenFit = screenFit, motionIndex = motionIndex, recording = recording)
        return if (next == this) this else next.copy(revision = Math.addExact(revision, 1))
    }

    companion object {
        fun empty(id: String) = ProjectDocument(id, 0,
            Scene(background=StudioBackground.GRADIENT_SLATE,contactShadows=true).withStudioRig(
                StudioDevice.PHONE.bound(StudioDevice.PHONE.homeRig().orbit(22.0,-8.0).dolly(.76))), null, "CONTAIN")
    }
}
