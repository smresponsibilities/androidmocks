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
    val scene: Scene, val screenMedia: ProjectMedia?, val screenFit: String,
    val motionIndex: Int = 0, val stillExport: StillExportRecipe = StillExportRecipe()) {
    init {
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        require(revision in 0..MAX_REVISION)
        require(screenFit in setOf("CONTAIN", "COVER"))
        val rig = requireNotNull(scene.studioRig)
        require(scene == scene.withStudioRig(rig)) { "Studio camera and rig must agree" }
        require(scene.durationUs in 0..MotionTimeline.MAX_DURATION_US)
        require(motionIndex in 0..(scene.motion?.keyframes?.lastIndex ?: 0))
        // Do not clamp legacy camera poses, nor silently discard a timeline on restore.
        require((scene.motion?.keyframes?.size ?: 0) <= MotionTimeline.MAX_KEYFRAMES)
    }
    val mediaHashes: Set<String> get() = setOfNotNull(screenMedia?.sha256)

    fun edit(scene: Scene = this.scene, screenMedia: ProjectMedia? = this.screenMedia,
        screenFit: String = this.screenFit, motionIndex: Int = this.motionIndex,
        stillExport: StillExportRecipe = this.stillExport): ProjectDocument {
        val next = copy(scene=scene,screenMedia=screenMedia,screenFit=screenFit,motionIndex=motionIndex,stillExport=stillExport)
        return if (next == this) this else next.copy(revision = Math.addExact(revision, 1))
    }

    /** Snapshot for a separate fork. Do not enqueue this snapshot on the source writer. */
    fun motionVariant(range: MotionReviewRange): ProjectDocument? =
        MotionTrim.edit(scene,range)?.let { copy(scene=it,motionIndex=0) }

    /** A fresh project identity; sharing a validated internal image hash never copies the blob. */
    fun fork(newId: String,includeImage: Boolean): ProjectDocument {
        require(newId != projectId)
        val media = if (includeImage) requireNotNull(screenMedia) else null
        return copy(projectId=newId,revision=0,screenMedia=media)
    }

    companion object {
        const val MAX_REVISION=Long.MAX_VALUE-1
        fun empty(id: String) = ProjectDocument(id, 0,
            Scene().withStudioRig(StudioDevice.PHONE.homeRig()), null, "CONTAIN")
    }
}
