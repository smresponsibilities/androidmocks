package com.androidmocks.studio.device

data class DeviceDimensions(
    val widthMeters: Float,
    val heightMeters: Float,
    val depthMeters: Float,
)

data class DeviceDefinition(
    val id: String,
    val displayName: String,
    val dimensions: DeviceDimensions,
    val screenAspect: Float,
    val bodyMeshes: List<FloatArray>,
    val screenMesh: FloatArray,
    val centerXSceneUnits: Float = 0f,
    val centerYSceneUnits: Float = 0f,
    val centerZSceneUnits: Float = 0f,
    val renderScale: Float = 1f,
    val imported: Boolean = false,
    val sha256: String? = null,
) {
    val geometryBytes: Long
        get() = (bodyMeshes.sumOf { it.size.toLong() } + screenMesh.size) * Float.SIZE_BYTES
}
