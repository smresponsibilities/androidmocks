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

/** Transient picker destination and expected original. Never contains a source URI. */
internal data class OriginalPhotoRequest(val projectId: String,val media: ProjectMedia) {
    fun appliesTo(document: ProjectDocument?): Boolean = document!=null && document.projectId==projectId && document.screenMedia==media
}

/** Studio v1 project contract. Render and export jobs use immutable snapshots. */
internal data class ProjectDocument(val projectId: String, val revision: Long,
    val scene: Scene, val screenMedia: ProjectMedia?, val motionIndex: Int = 0) {
    init {
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        require(revision in 0..MAX_REVISION)
        val rig = requireNotNull(scene.studioRig)
        require(scene == scene.withStudioRig(rig)) { "Studio camera and rig must agree" }
        require(scene.durationUs in 0..MotionTimeline.MAX_DURATION_US)
        require(motionIndex in 0..(scene.motion?.keyframes?.lastIndex ?: 0))
        // Do not clamp legacy camera poses, nor silently discard a timeline on restore.
        require((scene.motion?.keyframes?.size ?: 0) <= MotionTimeline.MAX_KEYFRAMES)
    }
    val mediaHashes: Set<String> get() = setOfNotNull(screenMedia?.sha256)
    val screenFit:String get()=scene.screenFit.name
    val stillExport:StillExportRecipe get()=scene.stillExport

    fun edit(scene: Scene = this.scene, screenMedia: ProjectMedia? = this.screenMedia,
        screenFit: String = scene.screenFit.name, motionIndex: Int = this.motionIndex,
        stillExport: StillExportRecipe = scene.stillExport): ProjectDocument {
        val next = copy(scene=scene.copy(screenFit=ScreenFit.valueOf(screenFit),stillExport=stillExport),
            screenMedia=screenMedia,motionIndex=motionIndex)
        return if (next == this) this else next.copy(revision = Math.addExact(revision, 1))
    }

    /** A separate fork opens statically at its own in-point, without changing the source. */
    fun motionVariant(range: MotionReviewRange): ProjectDocument? =
        MotionTrim.edit(scene,range)?.let { clip ->
            copy(scene=clip.withStudioRig(checkNotNull(clip.motion).evaluate(0)),motionIndex=0)
        }

    /** A fresh project identity; sharing a validated internal image hash never copies the blob. */
    fun fork(newId: String,includeImage: Boolean): ProjectDocument {
        require(newId != projectId)
        val media = if (includeImage) requireNotNull(screenMedia) else null
        return copy(projectId=newId,revision=0,screenMedia=media)
    }

    companion object {
        const val MAX_REVISION=Long.MAX_VALUE-1
        fun empty(id: String) = ProjectDocument(id, 0,
            Scene().withStudioRig(StudioDevice.PHONE.homeRig()), null)
    }
}
