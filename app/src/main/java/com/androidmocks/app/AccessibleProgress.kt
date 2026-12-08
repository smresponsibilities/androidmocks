package com.androidmocks.app

/** Reject invalid accessibility progress instead of passing NaN into camera math. */
internal fun accessibleProgress(enabled: Boolean, requested: Float, range: ClosedFloatingPointRange<Double>): Double? {
    if (!enabled || !requested.isFinite()) return null
    return requested.toDouble().coerceIn(range)
}
