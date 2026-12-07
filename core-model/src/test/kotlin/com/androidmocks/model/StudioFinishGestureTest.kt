package com.androidmocks.model

import kotlin.math.*
class StudioFinishGestureTest {
    @org.junit.Test fun finishAndQuaternionTwist() {
    var n=0
    fun checkThat(b:Boolean){check(b){"assertion $n"};n++}
    fun close(a:Double,b:Double){checkThat(abs(a-b)<1e-8)}
    val f=StudioFinish.TITANIUM
    checkThat(f.railLinear().contentEquals(floatArrayOf(.22f,.24f,.28f)))
    checkThat(f.rearLinear().contentEquals(floatArrayOf(.42f,.40f,.38f)))
    checkThat(StudioFinish.entries.map{it.railLinear().toList()}.toSet().size==5)
    for(finish in StudioFinish.entries) {
        checkThat(finish.railLinear().all{it in 0f..1f});checkThat(finish.rearLinear().all{it in 0f..1f})
        val initial=Scene().withStudioRig(StudioDevice.PHONE.homeRig())
        val state=EditorState.create(initial).reduce(EditorAction.Edit(initial.copy(finish=finish)))
        checkThat(state.scene.finish==finish)
        checkThat(state.scene.studioRig==initial.studioRig)
        checkThat(state.reduce(EditorAction.Undo).scene.finish==initial.finish)
    }
    for(yaw in listOf(0.0,30.0,90.0,180.0,-179.0)) for(pitch in listOf(-80.0,-12.0,0.0,12.0,80.0)) for(bank in listOf(-90.0,-30.0,0.0,30.0,90.0,179.0)) {
        val rig=CameraRig().orbit(yaw,pitch).roll(bank)
        close(StudioTwist.wrap(requireNotNull(StudioTwist.bank(rig))-bank),0.0)
    }
    checkThat(StudioTwist.bank(CameraRig().orbit(0.0,90.0))==null)
    val t=StudioTwist()
    close(t.step(3.0,20.0).roll,0.0);close(t.step(2.0,20.0).roll,0.0)
    close(t.step(3.0,20.0).roll,2.0)
    t.reset();close(t.step(5.0,0.0).roll,0.0)
    t.reset();val snap=t.step(7.0,89.0);close(snap.roll,1.0);checkThat(snap.snapped)
    val held=t.step(2.0,90.0);close(held.roll,0.0);checkThat(!held.snapped)
    val released=t.step(3.0,90.0);close(released.roll,5.0);checkThat(!released.snapped)
    t.reset();close(t.step(-8.0,null).roll,-2.0)
    close(StudioTwist.wrap(358.0),-2.0);close(StudioTwist.wrap(-358.0),2.0)
    close(StudioTwist.delta(1f,0f,0f,1f),90.0)
    println("$n finish and gesture assertions passed")
}

}
