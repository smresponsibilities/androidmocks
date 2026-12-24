package com.androidmocks.studio.model

import java.util.Collections

/** A camera pose recorded at a nonnegative integer microsecond offset. */
data class CameraKeyframe(val timeUs: Long, val camera: CameraState) {
    init {
        require(timeUs in 0L..CameraTimeline.MAX_DURATION_US) { "Keyframe time is outside the supported timeline." }
    }
}

/** Immutable, deterministically sampled camera track with sorted unique timestamps. */
data class CameraTimeline private constructor(val keyframes: List<CameraKeyframe>) {
    fun upsert(timeUs: Long, camera: CameraState): CameraTimeline {
        require(timeUs in 0L..MAX_DURATION_US) { "Keyframe time is outside the supported timeline." }
        require(camera.isValidForTimeline()) { "Camera values must be finite and within the supported range." }
        val existingIndex = keyframes.indexOfFirst { it.timeUs == timeUs }
        val next = keyframes.toMutableList()
        val frame = CameraKeyframe(timeUs, camera)
        if (existingIndex >= 0) {
            next[existingIndex] = frame
        } else {
            require(next.size < MAX_KEYFRAMES) { "The timeline has reached its keyframe limit." }
            next += frame
        }
        return of(next)
    }

    fun removeAt(timeUs: Long): CameraTimeline = of(keyframes.filterNot { it.timeUs == timeUs })

    fun sampleAt(timeUs: Long): CameraState {
        if (keyframes.isEmpty()) return CameraState.DEFAULT
        val boundedTime = timeUs.coerceIn(0L, MAX_DURATION_US)
        val left = keyframes.lastOrNull { it.timeUs <= boundedTime } ?: keyframes.first()
        val right = keyframes.firstOrNull { it.timeUs >= boundedTime } ?: keyframes.last()
        if (left.timeUs == right.timeUs) return left.camera

        val amount = ((boundedTime - left.timeUs).toDouble() / (right.timeUs - left.timeUs).toDouble()).toFloat()
        val yawDelta = shortestAngleDelta(left.camera.yawDegrees, right.camera.yawDegrees)
        return CameraState(
            yawDegrees = normalizeDegrees(left.camera.yawDegrees + yawDelta * amount),
            pitchDegrees = lerp(left.camera.pitchDegrees, right.camera.pitchDegrees, amount),
            distance = lerp(left.camera.distance, right.camera.distance, amount),
        )
    }

    companion object {
        const val MAX_DURATION_US = 60_000_000L
        const val MAX_KEYFRAMES = 120

        val EMPTY = CameraTimeline(emptyList())

        fun of(keyframes: List<CameraKeyframe>): CameraTimeline {
            require(keyframes.size <= MAX_KEYFRAMES) { "The timeline has too many keyframes." }
            require(keyframes.all { it.camera.isValidForTimeline() }) {
                "Camera values must be finite and within the supported range."
            }
            val sorted = keyframes.sortedBy { it.timeUs }
            require(sorted.zipWithNext().none { (first, second) -> first.timeUs == second.timeUs }) {
                "Keyframe times must be unique."
            }
            return CameraTimeline(Collections.unmodifiableList(sorted))
        }

        private fun lerp(first: Float, second: Float, amount: Float): Float =
            first + (second - first) * amount

        private fun shortestAngleDelta(first: Float, second: Float): Float = normalizeDegrees(second - first)

        private fun normalizeDegrees(value: Float): Float =
            ((value + 180f) % 360f + 360f) % 360f - 180f
    }
}

internal fun CameraState.isValidForTimeline(): Boolean =
    yawDegrees.isFinite() && yawDegrees in -180f..180f &&
        pitchDegrees.isFinite() && pitchDegrees in -32f..32f &&
        distance.isFinite() && distance in CameraState.MIN_DISTANCE..CameraState.MAX_DISTANCE
