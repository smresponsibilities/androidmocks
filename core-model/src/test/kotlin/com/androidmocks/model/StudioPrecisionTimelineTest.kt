package com.androidmocks.model

import kotlin.math.abs
class StudioPrecisionTimelineTest {
    @org.junit.Test fun precisionAndRetimeInvariants() {
    var n=0
    fun checkThat(b:Boolean){check(b){"assertion $n"};n++}
    fun close(a:Double,b:Double){checkThat(abs(a-b)<1e-7)}
    for(d in StudioDevice.entries) for(yaw in listOf(-180.0,-90.0,-35.0,0.0,45.0,90.0,179.0)) for(pitch in listOf(-80.0,-30.0,0.0,45.0,80.0)) for(bank in listOf(-90.0,-20.0,0.0,35.0,90.0)){
        val r=d.homeRig().orbit(yaw,-pitch).roll(bank).pan(.01,-.02)
        for(v in listOf(-150.0,-30.0,0.0,35.0,140.0)){
            val a=PoseAxis.YAW.adjust(r,v,d)
            close(StudioTwist.wrap(PoseAxis.YAW.value(a,d)-v),0.0)
            close(PoseAxis.PITCH.value(a,d),pitch);close(StudioTwist.wrap(PoseAxis.ROLL.value(a,d)-bank),0.0)
            val b=PoseAxis.ROLL.adjust(r,v,d)
            close(StudioTwist.wrap(PoseAxis.ROLL.value(b,d)-v),0.0)
            close(b.position.x,r.position.x);close(b.position.y,r.position.y);close(b.position.z,r.position.z)
        }
        for(v in listOf(-89.0,-50.0,0.0,40.0,89.0)){
            val a=PoseAxis.PITCH.adjust(r,v,d)
            close(PoseAxis.PITCH.value(a,d),v);close(StudioTwist.wrap(PoseAxis.YAW.value(a,d)-yaw),0.0)
            close(StudioTwist.wrap(PoseAxis.ROLL.value(a,d)-bank),0.0)
        }
        val zoom=PoseAxis.ZOOM.adjust(r,123.0,d);close(PoseAxis.ZOOM.value(zoom,d),123.0)
        checkThat(zoom.target==r.target && zoom.orientation==r.orientation)
    }
    val base=StudioDevice.PHONE.homeRig()
    val t=MotionTimeline(listOf(MotionKeyframe(base,100_000,900_000),MotionKeyframe(base.roll(45.0),200_000,800_000),MotionKeyframe(base.roll(90.0),300_000,0)))
    checkThat(TimelineLayout.starts(t)==listOf(0L,1_000_000L,2_000_000L))
    for(time in -500_000L..2_500_000L step 25_000L){
        val moved=TimelineLayout.move(t,1,time)
        checkThat(moved.durationUs==t.durationUs)
        checkThat(moved.keyframes.map{it.rig}==t.keyframes.map{it.rig})
        checkThat(moved.keyframes.map{it.holdUs}==t.keyframes.map{it.holdUs})
        checkThat(TimelineLayout.starts(moved)[1]==time.coerceIn(100_000,1_800_000))
        checkThat(TimelineLayout.starts(moved).last()==2_000_000L)
    }
    for(time in 0L..2_300_000L step 311L){
        val snapped=TimelineLayout.snap(time,t.durationUs)
        checkThat(snapped in 0..t.durationUs)
        checkThat(abs(snapped-time)<=16_667)
        checkThat(TimelineLayout.snap(snapped,t.durationUs)==snapped)
    }
    checkThat(TimelineLayout.move(t,0,1_000_000)==t)
    checkThat(TimelineLayout.snap(t.durationUs,t.durationUs)==t.durationUs)
    println("$n precision-axis and timeline assertions passed")
}

}
