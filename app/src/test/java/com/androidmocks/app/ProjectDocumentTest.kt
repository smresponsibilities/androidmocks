package com.androidmocks.app

import org.junit.Test

import com.androidmocks.model.*

class ProjectDocumentTest {
    @Test fun originalImageRequestIsValidForOnlyThatProjectAndMedia() {
        val old=ProjectMedia("a".repeat(64),"image/png",720,1536,500)
        val current=ProjectDocument.empty("original").edit(screenMedia=old)
        val selected=OriginalPhotoRequest(current.projectId,old)
        check(selected.appliesTo(current.edit(screenFit="COVER"))) // camera/layout edits are unrelated
        check(!selected.appliesTo(current.edit(screenMedia=null)))
        check(!selected.appliesTo(current.edit(screenMedia=old.copy(width=721))))
        check(!selected.appliesTo(current.fork("other",true)))
        check(!selected.appliesTo(null))
    }

    @Test fun validatedSnapshotsAndRevisions() {
    var n=0
    fun ok(v:Boolean) { check(v); n++ }
    fun rejects(f:()->Unit) { ok(runCatching(f).isFailure) }
    val d=ProjectDocument.empty("studio")
    ok(d.revision==0L); ok(d.mediaHashes.isEmpty()); ok(d.edit()===d)
    val m=ProjectMedia("a".repeat(64),"image/png",720,1536,500)
    val next=d.edit(screenMedia=m,screenFit="COVER")
    ok(next.revision==1L); ok(next.mediaHashes==setOf(m.sha256)); ok(next.edit()===next)
    val phone=StudioDevice.PHONE
    val rig=phone.homeRig().orbit(150.0,-24.0).pan(.012,-.05)
    val motion=MotionTimeline(listOf(MotionKeyframe(phone.homeRig()),MotionKeyframe(rig)))
    val scene=d.scene.copy(motion=motion,lighting=StudioLighting.EDGE,focus=StudioFocus.PORTRAIT).withStudioRig(rig)
    val edited=next.edit(scene=scene,motionIndex=1)
    ok(edited.revision==2L); ok(edited.scene.motion==motion); ok(edited.scene.studioRig==rig); ok(edited.motionIndex==1)
    ok(edited.edit(screenMedia=null).mediaHashes.isEmpty())
    rejects{d.copy(projectId="../escape")}; rejects{d.copy(revision=-1)}; rejects{d.copy(screenFit="content://secret")}
    rejects{d.copy(motionIndex=1)}; rejects{d.copy(scene=Scene())}; rejects{d.copy(scene=d.scene.copy(camera=Camera()))}
    rejects{m.copy(mimeType="content://provider")}; rejects{m.copy(sha256="B".repeat(64))}; rejects{m.copy(width=2049)}
    rejects{m.copy(byteSize=0)}; rejects{m.copy(byteSize=50L*1024*1024+1)}
    rejects{d.copy(revision=Long.MAX_VALUE-1).edit(screenFit="COVER")}
    println("$n project document assertions passed")
}

}
