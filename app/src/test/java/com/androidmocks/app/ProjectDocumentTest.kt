package com.androidmocks.app

import org.junit.Test

import com.androidmocks.model.*

class ProjectDocumentTest {
    @Test fun recordingIdentityAndTrimAreValidated() {
        val base=ProjectDocument.empty("video")
        val media=ProjectRecording("a".repeat(64),1234,720,1280,90,3,1000,100_000,4)
        val video=base.edit(recording=media)
        check(video.revision==1L && video.mediaHashes==setOf(media.sha256))
        val trimmed=video.edit(recording=media.copy(trimStartUs=10_000,trimEndUs=90_000))
        check(trimmed.revision==2L && trimmed.recording?.trimDurationUs==80_000L)
        check(trimmed.edit()===trimmed)
        check(trimmed.edit(recording=null).mediaHashes.isEmpty())
        check(runCatching { video.edit(screenMedia=ProjectMedia("b".repeat(64),"image/png",720,1280,1234)) }.isFailure)
        for (invalid in listOf<()->Unit>(
            { media.copy(rotation=45) }, { media.copy(trimEndUs=100_001) },
            { media.copy(trimStartUs=100_000) }, { media.copy(sampleCount=0) },
            { media.copy(width=4096,height=4096) }, { media.copy(colorTransfer=6) },
            { media.copy(originUs=Long.MAX_VALUE) }, { media.copy(sha256="content://provider") })) {
            check(runCatching(invalid).isFailure)
        }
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
