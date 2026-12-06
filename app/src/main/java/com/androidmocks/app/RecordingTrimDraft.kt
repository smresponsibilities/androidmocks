package com.androidmocks.app

import com.androidmocks.model.*
import java.math.BigDecimal

/** Exact decimal seconds, never binary floating-point slider rounding. */
internal object RecordingTrimDraft {
    fun parseUs(value:String):Long? {
        if(!value.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,6})?"))) return null
        return try { BigDecimal(value).movePointRight(6).longValueExact() }
            catch(_: ArithmeticException) { null }
    }
    fun seconds(us:Long):String=BigDecimal.valueOf(us,6).stripTrailingZeros().toPlainString()

    fun build(media:ProjectRecording,scene:Scene,fit:ScreenFit,
              startUs:Long,endUs:Long,staticCamera:Boolean):ProjectDocument {
        val trimmed=media.copy(trimStartUs=startUs,trimEndUs=endUs)
        val motion=if(staticCamera) MotionTimeline(listOf(
            MotionKeyframe(requireNotNull(scene.studioRig),holdUs=trimmed.trimDurationUs)))
            else requireNotNull(scene.motion)
        require(motion.durationUs==trimmed.trimDurationUs)
        return ProjectDocument("recording-export",0,scene.copy(motion=motion),null,fit.name,
            recording=trimmed)
    }
}
