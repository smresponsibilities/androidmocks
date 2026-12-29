package com.androidmocks.app

/** Fixture-only turntable controls; the production camera model belongs to B05. */
internal data class FixturePose(val yaw: Double, val pitch: Double, val distance: Double) {
    init {
        require(yaw.isFinite() && yaw in -TURN..TURN)
        require(pitch.isFinite() && pitch in -1.25..1.25)
        require(distance.isFinite() && distance in 0.18..0.65)
    }

    fun orbit(dx: Double, dy: Double): FixturePose {
        if (!dx.isFinite() || !dy.isFinite()) return this
        return copy(yaw = (yaw - (dx % (TURN / 0.008)) * 0.008) % TURN,
            pitch = (pitch + dy * 0.008).coerceIn(-1.25, 1.25))
    }

    fun zoom(factor: Double): FixturePose =
        if (!factor.isFinite() || factor <= 0.0) this
        else copy(distance = (distance * factor).coerceIn(0.18, 0.65))

    fun savedValues(): DoubleArray = doubleArrayOf(yaw, pitch, distance)

    companion object {
        private const val TURN = Math.PI * 2
        val DEFAULT = FixturePose(0.0, 0.0, 0.30)

        fun restore(values: DoubleArray?): FixturePose {
            if (values == null || values.size != 3) return DEFAULT
            return try {
                FixturePose(values[0], values[1], values[2])
            } catch (_: IllegalArgumentException) {
                DEFAULT
            }
        }
    }
}

internal data class FixturePointer(val id: Int, val x: Float, val y: Float)

/** Only the active pointer can orbit; handoff rebases without applying a delta. */
internal class FixtureDrag {
    private var anchor: FixturePointer? = null

    fun begin(pointer: FixturePointer) {
        anchor = pointer.takeIf { it.x.isFinite() && it.y.isFinite() }
    }

    fun move(pointers: List<FixturePointer>, pose: FixturePose): FixturePose {
        val previous = anchor ?: return pose
        val next = pointers.firstOrNull { it.id == previous.id }
        if (next == null) {
            cancel()
            return pose
        }
        begin(next)
        return if (anchor == null) pose else pose.orbit(
            next.x.toDouble() - previous.x.toDouble(),
            next.y.toDouble() - previous.y.toDouble())
    }

    fun lift(id: Int, remaining: List<FixturePointer>) {
        if (anchor?.id != id) return
        cancel()
        remaining.firstOrNull { it.x.isFinite() && it.y.isFinite() }?.let(::begin)
    }

    fun cancel() { anchor = null }
}
