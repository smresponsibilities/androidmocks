package com.androidmocks.app

import com.androidmocks.model.*
import org.junit.Assert.*
import org.junit.Test

class SavedMotionReuseTest {
    private val a=StudioDevice.PHONE.homeRig().dolly(.5).pan(.03,-.01)
    private val b=a.orbit(57.0,-20.0).dolly(2.8)
    private val from=MotionTimeline(listOf(MotionKeyframe(a,80_011,908_003,MotionEase.EASE_OUT),
        MotionKeyframe(b,0,0),MotionKeyframe(a,400_001,0)))
    private val old=MotionTimeline(listOf(MotionKeyframe(b,223_771)))
    private val writer=ProjectEditorSession("destination",1)
    private val destination=Scene(device=StudioDevice.TABLET,motion=old,
        background=StudioBackground.SAGE,lighting=StudioLighting.EDGE,poses=PoseShelf.Empty.save("Local view",b))
        .withStudioRig(StudioDevice.TABLET.homeRig())

    @Test fun crossDeviceReuseClampsOnlyZoomAndKeepsExactTimingCutsAndDestinationLook() {
        val target=MotionReuseTarget(writer,destination)
        val source=SavedMotion("source",from)
        val plan=requireNotNull(target.plan(source))
        assertEquals(2,plan.distanceLimitedCount)
        val next=requireNotNull(target.apply(plan,writer,destination))
        val motion=checkNotNull(next.motion)
        assertEquals(from.durationUs,motion.durationUs)
        assertEquals(TimelineLayout.starts(from),TimelineLayout.starts(motion))
        assertEquals(destination,next.copy(motion=old))
        for (i in from.keyframes.indices) {
            val key=from.keyframes[i]
            assertEquals(key.copy(rig=destination.device.bound(key.rig)),motion.keyframes[i])
        }
        assertEquals(destination.device.bound(a),motion.evaluate(988_014))
        assertSame(from,source.timeline)
        val edited=EditorState.create(destination).reduce(EditorAction.Edit(next))
        assertEquals(1,edited.undoCount)
        assertEquals(destination,edited.reduce(EditorAction.Undo).scene)
    }

    @Test fun foreignPlansAndStaleEditorDeviceOrTimelineCannotReplaceCurrentMotion() {
        val target=MotionReuseTarget(writer,destination)
        val source=SavedMotion("source",from)
        val plan=requireNotNull(target.plan(source))
        assertNull(target.plan(SavedMotion(writer.projectId,from)))
        assertNull(target.apply(plan,ProjectEditorSession(writer.projectId,1),destination))
        assertNull(target.apply(plan,writer,destination.copy(device=StudioDevice.PHONE)))
        assertNull(target.apply(plan,writer,destination.copy(motion=MotionTimeline(old.keyframes))))
        val another=MotionReuseTarget(writer,destination)
        assertNull(another.apply(plan,writer,destination))
        val changedLook=destination.copy(background=StudioBackground.BLUE)
        assertEquals(StudioBackground.BLUE,target.apply(plan,writer,changedLook)?.background)
    }
}
