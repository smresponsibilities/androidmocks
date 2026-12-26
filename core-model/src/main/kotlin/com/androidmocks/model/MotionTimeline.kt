package com.androidmocks.model

import kotlin.math.asin
import kotlin.math.sin
import kotlin.math.sqrt

/** Monotone timing curve: bounded inversion of x, then evaluate y. */
data class MotionEase(val x1: Double, val y1: Double, val x2: Double, val y2: Double) {
    init {
        require(listOf(x1,y1,x2,y2).all { it in 0.0..1.0 })
    }

    fun value(progress: Double): Double {
        require(progress in 0.0..1.0)
        if (progress == 0.0 || progress == 1.0 || x1 == y1 && x2 == y2) return progress
        return cubic(parameterAt(progress),y1,y2).coerceIn(0.0,1.0)
    }

    /** Split the authored easing, not its timing presets. Both halves retain their
     * share of a nonlinear move when concatenated at this exact input progress. */
    internal fun splitAt(progress: Double): Pair<MotionEase, MotionEase>? {
        require(progress > 0.0 && progress < 1.0)
        if (x1 == y1 && x2 == y2) return LINEAR to LINEAR
        val t = parameterAt(progress)
        fun mix(a: Point,b: Point) = Point(a.x+(b.x-a.x)*t,a.y+(b.y-a.y)*t)
        val a = mix(Point(0.0,0.0),Point(x1,y1))
        val b = mix(Point(x1,y1),Point(x2,y2))
        val c = mix(Point(x2,y2),Point(1.0,1.0))
        val d = mix(a,b)
        val e = mix(b,c)
        val y = cubic(t,y1,y2).coerceIn(0.0,1.0)
        fun curve(vararg points: Double): MotionEase? {
            // An imported curve can use reversed control points. Its subdivisions
            // need not fit the v1 unit-square schema; do not silently reshape them.
            if (points.any { it !in -1e-8..(1+1e-8) }) return null
            val (x1,y1,x2,y2) = points.map { it.coerceIn(0.0,1.0) }
            return MotionEase(x1,y1,x2,y2)
        }
        val before = if (y == 0.0) LINEAR else
            curve(a.x/progress,a.y/y,d.x/progress,d.y/y) ?: return null
        val after = if (y == 1.0) LINEAR else curve(
            (e.x-progress)/(1-progress),(e.y-y)/(1-y),
            (c.x-progress)/(1-progress),(c.y-y)/(1-y)) ?: return null
        return before to after
    }

    /** Reparameterize a cubic sub-arc from its endpoints and endpoint tangents.
     * Imported curves sometimes need controls outside the v1 unit square after
     * normalization. Refuse those instead of changing the visible pacing.
     */
    internal fun portion(from: Double,to: Double): MotionEase? {
        require(from in 0.0..1.0 && to in 0.0..1.0 && from<to)
        if (from==0.0 && to==1.0) return this
        if (x1==y1 && x2==y2) return LINEAR
        val a=if(from==0.0) 0.0 else parameterAt(from)
        val b=if(to==1.0) 1.0 else parameterAt(to)
        fun controls(c1: Double,c2: Double): Pair<Double,Double>? {
            fun tangent(t: Double): Double {
                val u=1-t
                return u*u*c1+2*u*t*(c2-c1)+t*t*(1-c2)
            }
            val delta=cubic(b,c1,c2)-cubic(a,c1,c2)
            if (delta<=0.0) return null
            val first=tangent(a)*(b-a)/delta
            val second=1-tangent(b)*(b-a)/delta
            if (first !in -1e-8..(1+1e-8) || second !in -1e-8..(1+1e-8)) return null
            return first.coerceIn(0.0,1.0) to second.coerceIn(0.0,1.0)
        }
        val x=controls(x1,x2) ?: return null
        val y=controls(y1,y2) ?: return null
        return MotionEase(x.first,y.first,x.second,y.second)
    }

    private data class Point(val x: Double,val y: Double)

    private fun cubic(t: Double,a: Double,b: Double): Double {
        val u = 1.0-t
        return 3*u*u*t*a+3*u*t*t*b+t*t*t
    }

    private fun parameterAt(progress: Double): Double {
        var low = 0.0
        var high = 1.0
        repeat(48) {
            val mid = (low+high)/2
            if (cubic(mid,x1,x2)<progress) low=mid else high=mid
        }
        return (low+high)/2
    }

    companion object {
        val LINEAR = MotionEase(0.0,0.0,1.0,1.0)
        val SMOOTH = MotionEase(.42,0.0,.58,1.0)
        val EASE_IN = MotionEase(.42,0.0,1.0,1.0)
        val EASE_OUT = MotionEase(0.0,0.0,.58,1.0)
    }
}

/** Hold belongs to this pose; transition and easing lead to the next pose. */
data class MotionKeyframe(
    val rig: CameraRig,
    val holdUs: Long = 0,
    val transitionUs: Long = 1_000_000,
    val ease: MotionEase = MotionEase.SMOOTH,
) {
    init {
        require(holdUs in 0..MotionTimeline.MAX_DURATION_US)
        require(transitionUs in 0..MotionTimeline.MAX_DURATION_US)
    }
}

/** Immutable bounded camera timeline; zero-transition cuts are right-continuous.
 * Final pose's transition is ignored. No renderer state or wall clock enters evaluation.
 */
class MotionTimeline(keyframes: List<MotionKeyframe>) {
    private val poses = keyframes.toList()
    val keyframes: List<MotionKeyframe> get() = poses.toList()
    val durationUs: Long

    init {
        require(poses.size in 1..MAX_KEYFRAMES)
        var duration = 0L
        for ((i,k) in poses.withIndex()) {
            duration += k.holdUs
            if (i<poses.lastIndex) duration += k.transitionUs
            require(duration<=MAX_DURATION_US) { "Timeline duration exceeds limit" }
        }
        durationUs=duration
    }

    fun evaluate(timeUs: Long): CameraRig {
        require(timeUs in 0..durationUs)
        var remaining=timeUs
        for (i in 0 until poses.lastIndex) {
            val k=poses[i]
            if (remaining<k.holdUs) return k.rig
            remaining-=k.holdUs
            if (remaining<k.transitionUs) {
                val t=k.ease.value(remaining.toDouble()/k.transitionUs)
                return interpolateRig(k.rig,poses[i+1].rig,t)
            }
            remaining-=k.transitionUs
        }
        return poses.last().rig
    }

    override fun equals(other: Any?): Boolean = other is MotionTimeline && poses == other.poses
    override fun hashCode(): Int = poses.hashCode()

    fun replace(index: Int, value: MotionKeyframe): MotionTimeline {
        require(index in poses.indices)
        return MotionTimeline(poses.toMutableList().apply { set(index,value) })
    }

    fun remove(index: Int): MotionTimeline? {
        require(index in poses.indices)
        val next=poses.toMutableList().apply { removeAt(index) }
        return if (next.isEmpty()) null else MotionTimeline(next)
    }

    /** Preserve authored timing, orientation and pan when switching device.
     * Clamp distances only where the new model's safe zoom range requires it.
     * Original timeline remains available through scene undo.
     */
    fun forDevice(device: StudioDevice): MotionTimeline = MotionTimeline(poses.map { key ->
        key.copy(rig=device.bound(key.rig))
    })

    /** Append preserves existing endpoint and hold; no hidden duplicate removal. */
    fun append(next: List<MotionKeyframe>) = MotionTimeline(poses+next)

    /** Timestamp of frame n, floor(n/fps) in microseconds without accumulating rounding error.
     * The terminal pose can be inspected via evaluate(durationUs); export uses [0,duration).
     */
    fun frameTimeUs(index: Long, fps: Int): Long {
        return VideoRate(fps).frameTimeUs(index,durationUs)
    }

    fun frameCount(fps: Int): Long {
        return VideoRate(fps).frameCount(durationUs)
    }

    /** Bounded Activity-state transport, not the future persisted project schema.
     * Version followed by fixed 15-value keyframe records. Integer times are exactly
     * representable in Double under the five-minute bound.
     */
    fun encode(): DoubleArray {
        val data=DoubleArray(1+poses.size*RECORD_SIZE)
        data[0]=1.0
        for ((i,k) in poses.withIndex()) {
            val r=k.rig
            val q=r.orientation
            doubleArrayOf(r.target.x,r.target.y,r.target.z,q.x,q.y,q.z,q.w,
                r.distanceMeters,r.verticalFovDegrees,k.holdUs.toDouble(),k.transitionUs.toDouble(),
                k.ease.x1,k.ease.y1,k.ease.x2,k.ease.y2).copyInto(data,1+i*RECORD_SIZE)
        }
        return data
    }

    companion object {
        private const val RECORD_SIZE=15
        fun decode(data: DoubleArray): MotionTimeline {
            require(data.size in (1+RECORD_SIZE)..(1+MAX_KEYFRAMES*RECORD_SIZE))
            require(data[0]==1.0 && (data.size-1)%RECORD_SIZE==0)
            fun time(value: Double): Long {
                require(value in 0.0..MAX_DURATION_US.toDouble() && value==value.toLong().toDouble())
                return value.toLong()
            }
            return MotionTimeline(List((data.size-1)/RECORD_SIZE) { i ->
                val p=1+i*RECORD_SIZE
                val rig=CameraRig(Vec3(data[p],data[p+1],data[p+2]),
                    Rotation(data[p+3],data[p+4],data[p+5],data[p+6]),data[p+7],data[p+8])
                MotionKeyframe(rig,time(data[p+9]),time(data[p+10]),
                    MotionEase(data[p+11],data[p+12],data[p+13],data[p+14]))
            })
        }
        const val MAX_KEYFRAMES=128
        const val MAX_DURATION_US=300_000_000L
    }
}

internal fun interpolateRig(a: CameraRig,b: CameraRig,t: Double): CameraRig {
    require(t in 0.0..1.0)
    if (t==0.0) return a
    if (t==1.0) return b
    fun mix(x: Double,y: Double)=x+(y-x)*t
    return CameraRig(
        Vec3(mix(a.target.x,b.target.x),mix(a.target.y,b.target.y),mix(a.target.z,b.target.z)),
        shortestSlerp(a.orientation,b.orientation,t),
        mix(a.distanceMeters,b.distanceMeters).coerceIn(CameraRig.MIN_DISTANCE,CameraRig.MAX_DISTANCE),
        mix(a.verticalFovDegrees,b.verticalFovDegrees).coerceIn(1.0,179.0),
    )
}

/** Quaternion sign equivalence, normalized inputs and shortest-arc interpolation. */
internal fun shortestSlerp(a: Rotation,b: Rotation,t: Double): Rotation {
    require(t in 0.0..1.0)
    fun unit(q: Rotation): DoubleArray {
        val n=sqrt(q.x*q.x+q.y*q.y+q.z*q.z+q.w*q.w)
        return doubleArrayOf(q.x/n,q.y/n,q.z/n,q.w/n)
    }
    val x=unit(a)
    val y=unit(b)
    if (x.indices.sumOf { x[it]*y[it] }<0) for (i in y.indices) y[i]=-y[i]
    // The chord determines the angle even when dot rounds to one. Avoid a
    // near-angle nlerp branch: a cropped sub-arc must keep its original path.
    val halfChord=sqrt(x.indices.sumOf { (x[it]-y[it])*(x[it]-y[it]) })/2
    val angle=2*asin(halfChord.coerceIn(0.0,1.0))
    if (angle==0.0) return Rotation(x[0],x[1],x[2],x[3])
    val d=sin(angle)
    val s=sin((1-t)*angle)/d
    val e=sin(t*angle)/d
    val v=DoubleArray(4) { i -> s*x[i]+e*y[i] }
    val n=sqrt(v.sumOf { it*it })
    return Rotation(v[0]/n,v[1]/n,v[2]/n,v[3]/n)
}
