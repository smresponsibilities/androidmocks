package com.androidmocks.model

import kotlin.math.*

/**
 * Camera-to-world orientation (xyzw); local -Z forward, +Y up.
 * World is right-handed, metres; orbit inputs degrees; pan inputs metres.
 * No Euler reconstruction or world-up singularity at either pole.
 */
data class CameraRig(
    val target: Vec3 = Vec3(0.0, 0.0, 0.0),
    val orientation: Rotation = Rotation.Identity,
    val distanceMeters: Double = 0.4,
    val verticalFovDegrees: Double = 45.0,
) {
    init {
        require(target.bounded())
        require(distanceMeters in MIN_DISTANCE..MAX_DISTANCE)
        require(verticalFovDegrees in 1.0..179.0)
    }

    companion object {
        const val MIN_DISTANCE = 0.001
        const val MAX_DISTANCE = 1000.0
        private const val WORLD_LIMIT = 10000.0
        private fun Vec3.bounded() = maxOf(abs(x), abs(y), abs(z)) <= WORLD_LIMIT
        val Default = CameraRig()
    }

    val position: Vec3 get() = target + orientation.rotate(Vec3(0.0, 0.0, distanceMeters))
    val up: Vec3 get() = orientation.rotate(Vec3(0.0, 1.0, 0.0))

    /** World-Y yaw followed by local-X pitch. Roll is preserved; poles are traversable. */
    fun orbit(yawDegrees: Double, pitchDegrees: Double): CameraRig {
        val yaw = axisRotation(Vec3(0.0, 1.0, 0.0), yawDegrees)
        val pitch = axisRotation(Vec3(1.0, 0.0, 0.0), pitchDegrees)
        return copy(orientation = yaw * orientation * pitch)
    }

    /** Rotate the image plane about camera-local +Z; eye and orbit target stay fixed. */
    fun roll(degrees: Double): CameraRig = copy(
        orientation = orientation * axisRotation(Vec3(0.0, 0.0, 1.0), degrees),
    )

    /** Move the target and eye together in the camera's local image plane. */
    fun pan(rightMeters: Double, upMeters: Double): CameraRig {
        require(rightMeters.isFinite() && upMeters.isFinite())
        require(abs(rightMeters) <= WORLD_LIMIT && abs(upMeters) <= WORLD_LIMIT)
        return copy(target = target + orientation.rotate(Vec3(rightMeters, upMeters, 0.0)))
    }

    /** Multiplicative distance change, saturating without overflowing. */
    fun dolly(factor: Double): CameraRig {
        require(factor.isFinite() && factor > 0.0)
        val distance = when {
            factor >= MAX_DISTANCE / distanceMeters -> MAX_DISTANCE
            factor <= MIN_DISTANCE / distanceMeters -> MIN_DISTANCE
            else -> distanceMeters * factor
        }
        return copy(distanceMeters = distance)
    }

    fun reset(): CameraRig = Default

    fun cameraSpace(point: Vec3): Vec3 {
        require(point.bounded())
        return orientation.conjugate().rotate(point - position)
    }

    /**
     * Compute clipping from all eight camera-space AABB corners.
     * Reject bounds crossing the eye or too close to the supported near floor;
     * callers must reframe rather than silently promise visible geometry.
     */
    fun cameraFor(bounds: WorldBounds): Camera {
        val depths = bounds.corners().map { -cameraSpace(it).z }
        val min = depths.minOrNull()!!
        val max = depths.maxOrNull()!!
        require(min > 0.0001) { "Bounds cross or approach the camera eye; reframe first" }
        val margin = maxOf(0.0001, (max - min) * 0.05)
        val near = maxOf(0.0001, min - margin).coerceAtMost(min * 0.999999)
        val far = max + margin
        return Camera(position, orientation, verticalFovDegrees, near, far)
    }

    /** Normalized device coordinates, X right, Y up; null for points at/behind eye. */
    fun project(point: Vec3, canvas: CanvasSize): ProjectedPoint? {
        val p = cameraSpace(point)
        val depth = -p.z
        if (depth <= 0.0001) return null
        val halfHeight = depth * tan(verticalFovDegrees * PI / 360.0)
        return ProjectedPoint(p.x / (halfHeight * canvas.aspectRatio), p.y / halfHeight, depth)
    }
}

data class ProjectedPoint(val x: Double, val y: Double, val depthMeters: Double) {
    init { require(x.isFinite() && y.isFinite() && depthMeters.isFinite() && depthMeters > 0) }
    val inFrame: Boolean get() = abs(x) <= 1.0 && abs(y) <= 1.0
}

data class WorldBounds(val min: Vec3, val max: Vec3) {
    init {
        require(min.x <= max.x && min.y <= max.y && min.z <= max.z)
        require(listOf(min, max).all { maxOf(abs(it.x), abs(it.y), abs(it.z)) <= 10000.0 })
    }
    internal fun corners(): List<Vec3> = buildList {
        for (x in listOf(min.x, max.x)) for (y in listOf(min.y, max.y)) for (z in listOf(min.z, max.z)) {
            add(Vec3(x, y, z))
        }
    }
}

private operator fun Vec3.plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)
private operator fun Vec3.minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)
private fun Vec3.cross(other: Vec3) = Vec3(y * other.z - z * other.y,
    z * other.x - x * other.z, x * other.y - y * other.x)
private operator fun Vec3.times(scale: Double) = Vec3(x * scale, y * scale, z * scale)

private fun Rotation.conjugate() = Rotation(-x, -y, -z, w)
private fun Rotation.rotate(v: Vec3): Vec3 {
    // Normalize the accepted near-unit input to avoid projection drift.
    val q = normalized(x, y, z, w)
    val u = Vec3(q.x, q.y, q.z)
    val t = u.cross(v) * 2.0
    return v + t * q.w + u.cross(t)
}

private fun normalized(x: Double, y: Double, z: Double, w: Double): Rotation {
    val n = sqrt(x*x + y*y + z*z + w*w)
    require(n.isFinite() && n > 0)
    return Rotation(x/n, y/n, z/n, w/n)
}

private operator fun Rotation.times(other: Rotation): Rotation = normalized(
    w*other.x + x*other.w + y*other.z - z*other.y,
    w*other.y - x*other.z + y*other.w + z*other.x,
    w*other.z + x*other.y - y*other.x + z*other.w,
    w*other.w - x*other.x - y*other.y - z*other.z,
)

private fun axisRotation(axis: Vec3, degrees: Double): Rotation {
    require(degrees.isFinite())
    val half = (degrees % 360.0) * PI / 360.0
    val s = sin(half)
    return normalized(axis.x*s, axis.y*s, axis.z*s, cos(half))
}
