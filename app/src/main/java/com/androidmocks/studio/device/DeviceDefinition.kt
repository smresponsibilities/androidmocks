package com.androidmocks.studio.device

import java.util.Collections

data class DeviceDimensions(
    val widthMeters: Float,
    val heightMeters: Float,
    val depthMeters: Float,
)

/** Mesh coordinates use scene units; input and returned geometry are defensive snapshots. */
class DeviceDefinition(
    val id: String,
    val displayName: String,
    val dimensions: DeviceDimensions,
    val screenAspect: Float,
    bodyMeshes: List<FloatArray>,
    screenMesh: FloatArray,
    val centerXSceneUnits: Float = 0f,
    val centerYSceneUnits: Float = 0f,
    val centerZSceneUnits: Float = 0f,
    val renderScale: Float = 1f,
    val imported: Boolean = false,
    val sha256: String? = null,
) {
    private val storedBodyMeshes = Collections.unmodifiableList(bodyMeshes.map { it.copyOf() })
    private val storedScreenMesh = screenMesh.copyOf()

    val bodyMeshes: List<FloatArray>
        get() = Collections.unmodifiableList(storedBodyMeshes.map { it.copyOf() })

    val screenMesh: FloatArray
        get() = storedScreenMesh.copyOf()

    val geometryBytes: Long
        get() = (storedBodyMeshes.sumOf { it.size.toLong() } + storedScreenMesh.size) * Float.SIZE_BYTES
}
