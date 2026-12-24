package com.androidmocks.studio.model

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.sqrt

/** Unit quaternion in w, x, y, z order, independent of Android sensor and renderer APIs. */
data class MotionQuaternion(val w: Float, val x: Float, val y: Float, val z: Float) {
    fun normalized(): MotionQuaternion {
        val magnitude = sqrt(
            w.toDouble() * w.toDouble() + x.toDouble() * x.toDouble() +
                y.toDouble() * y.toDouble() + z.toDouble() * z.toDouble(),
        ).toFloat()
        require(magnitude.isFinite() && magnitude > 1e-6f) { "Motion orientation quaternion is invalid." }
        return MotionQuaternion(w / magnitude, x / magnitude, y / magnitude, z / magnitude)
    }

    fun conjugate(): MotionQuaternion = MotionQuaternion(w, -x, -y, -z)

    operator fun times(other: MotionQuaternion): MotionQuaternion = MotionQuaternion(
        w = w * other.w - x * other.x - y * other.y - z * other.z,
        x = w * other.x + x * other.w + y * other.z - z * other.y,
        y = w * other.y - x * other.z + y * other.w + z * other.x,
        z = w * other.z + x * other.y - y * other.x + z * other.w,
    )

    companion object {
        val IDENTITY = MotionQuaternion(1f, 0f, 0f, 0f)

        /** Converts Android's row-major 3×3 rotation matrix into a normalized quaternion. */
        fun fromRotationMatrix(matrix: FloatArray): MotionQuaternion {
            require(matrix.size >= 9 && matrix.take(9).all { it.isFinite() }) {
                "Motion rotation matrix is invalid."
            }
            val trace = matrix[0] + matrix[4] + matrix[8]
            val quaternion = when {
                trace > 0f -> {
                    val scale = (sqrt((trace + 1f).toDouble()) * 2.0).toFloat()
                    MotionQuaternion(
                        w = 0.25f * scale,
                        x = (matrix[7] - matrix[5]) / scale,
                        y = (matrix[2] - matrix[6]) / scale,
                        z = (matrix[3] - matrix[1]) / scale,
                    )
                }
                matrix[0] > matrix[4] && matrix[0] > matrix[8] -> {
                    val scale = (sqrt((1f + matrix[0] - matrix[4] - matrix[8]).toDouble()) * 2.0).toFloat()
                    MotionQuaternion(
                        w = (matrix[7] - matrix[5]) / scale,
                        x = 0.25f * scale,
                        y = (matrix[1] + matrix[3]) / scale,
                        z = (matrix[2] + matrix[6]) / scale,
                    )
                }
                matrix[4] > matrix[8] -> {
                    val scale = (sqrt((1f + matrix[4] - matrix[0] - matrix[8]).toDouble()) * 2.0).toFloat()
                    MotionQuaternion(
                        w = (matrix[2] - matrix[6]) / scale,
                        x = (matrix[1] + matrix[3]) / scale,
                        y = 0.25f * scale,
                        z = (matrix[5] + matrix[7]) / scale,
                    )
                }
                else -> {
                    val scale = (sqrt((1f + matrix[8] - matrix[0] - matrix[4]).toDouble()) * 2.0).toFloat()
                    MotionQuaternion(
                        w = (matrix[3] - matrix[1]) / scale,
                        x = (matrix[2] + matrix[6]) / scale,
                        y = (matrix[5] + matrix[7]) / scale,
                        z = 0.25f * scale,
                    )
                }
            }
            return quaternion.normalized()
        }
    }
}

/** Re-centers a calibrated orientation and smooths relative yaw/pitch using sensor timestamps. */
class CameraMotionFilter(private val smoothingTimeSeconds: Float = DEFAULT_SMOOTHING_SECONDS) {
    private var reference = MotionQuaternion.IDENTITY
    private var referenceCamera = CameraState.DEFAULT
    private var filteredYaw = 0f
    private var filteredPitch = 0f
    private var lastTimestampNanos: Long? = null

    init {
        require(smoothingTimeSeconds.isFinite() && smoothingTimeSeconds > 0f)
    }

    fun recenter(orientation: MotionQuaternion, camera: CameraState) {
        reference = orientation.normalized()
        referenceCamera = camera
        filteredYaw = 0f
        filteredPitch = 0f
        lastTimestampNanos = null
    }

    fun update(orientation: MotionQuaternion, timestampNanos: Long): CameraState {
        require(timestampNanos >= 0L) { "Sensor timestamp must be nonnegative." }
        val relative = (reference.conjugate() * orientation.normalized()).normalized()
        val targetYaw = Math.toDegrees(atan2(
            (2f * (relative.w * relative.z + relative.x * relative.y)).toDouble(),
            (1f - 2f * (relative.y * relative.y + relative.z * relative.z)).toDouble(),
        )).toFloat()
        val targetPitch = Math.toDegrees(
            asin((2f * (relative.w * relative.y - relative.z * relative.x)).coerceIn(-1f, 1f).toDouble()),
        ).toFloat()
        val previous = lastTimestampNanos
        val deltaSeconds = previous?.let { ((timestampNanos - it).coerceAtLeast(0L) / 1_000_000_000f).coerceAtMost(1f) }
        val amount = if (deltaSeconds == null) 1f else {
            (1.0 - exp(-deltaSeconds.toDouble() / smoothingTimeSeconds)).toFloat()
        }
        filteredYaw = normalizeDegrees(filteredYaw + normalizeDegrees(targetYaw - filteredYaw) * amount)
        filteredPitch += (targetPitch - filteredPitch) * amount
        lastTimestampNanos = timestampNanos
        return referenceCamera
            .withYaw(referenceCamera.yawDegrees + filteredYaw)
            .withPitch(referenceCamera.pitchDegrees + filteredPitch)
    }

    private fun normalizeDegrees(value: Float): Float = ((value + 180f) % 360f + 360f) % 360f - 180f

    companion object {
        const val DEFAULT_SMOOTHING_SECONDS = 0.12f
    }
}
