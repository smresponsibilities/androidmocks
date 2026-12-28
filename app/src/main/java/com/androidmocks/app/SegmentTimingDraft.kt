package com.androidmocks.app

import com.androidmocks.model.MotionEase
import com.androidmocks.model.MotionSeconds
import com.androidmocks.model.MotionTimeline
import java.math.BigDecimal

/** A whole edit to one outgoing segment. A final pose has a hold but no outgoing
 * curve or move; don't overwrite those latent values when changing its hold. */
internal data class SegmentTimingDraft(val holdUs:Long,val transitionUs:Long,val ease:MotionEase) {
    companion object {
        const val MAX_CURVE_CHARS=120
        private val coordinate=Regex("""-?(?:[0-9]+(?:[.,][0-9]+)?|[.,][0-9]+)(?:[eE][+-]?[0-9]{1,3})?""")
        private val spaces=Regex("""\s+""")
        fun format(ease:MotionEase)=listOf(ease.x1,ease.y1,ease.x2,ease.y2).joinToString(" ")
        fun curve(text:String):MotionEase? {
            if(text.length>MAX_CURVE_CHARS) return null
            val parts=text.trim().split(spaces)
            if(parts.size!=4) return null
            val v=parts.map {
                if(!coordinate.matches(it)) return null
                val decimal=it.replace(',','.').toBigDecimalOrNull() ?: return null
                if(decimal.signum()<0 || decimal>BigDecimal.ONE) return null
                val value=decimal.toDouble()
                if(decimal.signum()>0 && value==0.0) return null
                value
            }
            return MotionEase(v[0],v[1],v[2],v[3])
        }

        fun resolve(timeline:MotionTimeline,index:Int,holdText:String,moveText:String,curveText:String):SegmentTimingDraft? {
            val key=timeline.keyframes.getOrNull(index) ?: return null
            val final=index==timeline.keyframes.lastIndex
            val hold=MotionSeconds.parse(holdText) ?: return null
            val move=if(final) key.transitionUs else MotionSeconds.parse(moveText) ?: return null
            val ease=if(final || move==0L || curveText==format(key.ease)) key.ease else curve(curveText) ?: return null
            if(timeline.durationUs-key.holdUs+hold+(if(final) 0L else move-key.transitionUs)>MotionTimeline.MAX_DURATION_US) return null
            return SegmentTimingDraft(hold,move,ease)
        }
    }
}
