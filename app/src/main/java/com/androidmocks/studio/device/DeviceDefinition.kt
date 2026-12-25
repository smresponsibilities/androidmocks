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
    bodyMeshHasUvs: List<Boolean> = bodyMeshes.map { false },
    val centerXSceneUnits: Float = 0f,
    val centerYSceneUnits: Float = 0f,
    val centerZSceneUnits: Float = 0f,
    val renderScale: Float = 1f,
    val imported: Boolean = false,
    val sha256: String? = null,
    val bodyTextureBytes: ByteArray? = null,
) {
    private val storedBodyMeshes = Collections.unmodifiableList(bodyMeshes.map { it.copyOf() })
    private val storedScreenMesh = screenMesh.copyOf()
    private val storedBodyMeshHasUvs = Collections.unmodifiableList(bodyMeshHasUvs.toList())
    private val storedBodyTextureBytes = bodyTextureBytes?.copyOf()

    val bodyMeshes: List<FloatArray>
        get() = Collections.unmodifiableList(storedBodyMeshes.map { it.copyOf() })

    val screenMesh: FloatArray
        get() = storedScreenMesh.copyOf()

    /** Parallel to [bodyMeshes]: which body meshes carry texture coordinates and can be textured. */
    val bodyMeshHasUvs: List<Boolean>
        get() = storedBodyMeshHasUvs

    /** Encoded PNG or JPEG body texture bytes, validated and bounded by the GLB preflight. */
    val bodyTexture: ByteArray?
        get() = storedBodyTextureBytes?.copyOf()

    val geometryBytes: Long
        get() = (storedBodyMeshes.sumOf { it.size.toLong() } + storedScreenMesh.size) * Float.SIZE_BYTES +
            (storedBodyTextureBytes?.size?.toLong() ?: 0L)
}
