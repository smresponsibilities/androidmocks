package com.androidmocks.studio.device

import java.util.Collections
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Code-authored, unbranded phone geometry; scene coordinates use 10 units per meter. */
object DeviceLibrary {
    const val DEFAULT_DEVICE_ID = "built-in-soft-corner"
    const val MAX_IMPORTED_DEVICES = 8
    const val MAX_IMPORTED_GEOMETRY_BYTES = 32L * 1024L * 1024L

    const val SCENE_UNITS_PER_METER = 10f
    private const val SCREEN_PROTRUSION_METERS = 0.0003f

    private val builtIns = listOf(
        createPhone(
            id = "built-in-compact",
            name = "Compact slab",
            dimensions = DeviceDimensions(0.070f, 0.148f, 0.009f),
            screenWidthMeters = 0.062f,
            screenHeightMeters = 0.128f,
            cornerRadiusMeters = 0.010f,
        ),
        createPhone(
            id = DEFAULT_DEVICE_ID,
            name = "Soft corner",
            dimensions = DeviceDimensions(0.080f, 0.166f, 0.011f),
            screenWidthMeters = 0.067f,
            screenHeightMeters = 0.134f,
            cornerRadiusMeters = 0.015f,
        ),
        createPhone(
            id = "built-in-tall-frame",
            name = "Tall frame",
            dimensions = DeviceDimensions(0.075f, 0.174f, 0.009f),
            screenWidthMeters = 0.070f,
            screenHeightMeters = 0.145f,
            cornerRadiusMeters = 0.012f,
        ),
    )

    fun builtIns(): List<DeviceDefinition> = Collections.unmodifiableList(builtIns)

    fun find(id: String): DeviceDefinition? = builtIns.firstOrNull { it.id == id }

    fun defaultDevice(): DeviceDefinition = builtIns.first { it.id == DEFAULT_DEVICE_ID }

    private fun createPhone(
        id: String,
        name: String,
        dimensions: DeviceDimensions,
        screenWidthMeters: Float,
        screenHeightMeters: Float,
        cornerRadiusMeters: Float,
    ): DeviceDefinition {
        require(dimensions.widthMeters > 0f && dimensions.heightMeters > 0f && dimensions.depthMeters > 0f)
        require(cornerRadiusMeters in 0f..(minOf(dimensions.widthMeters, dimensions.heightMeters) / 2f))
        require(screenWidthMeters > 0f && screenWidthMeters <= dimensions.widthMeters)
        require(screenHeightMeters > 0f && screenHeightMeters <= dimensions.heightMeters)
        require(screenWidthMeters / screenHeightMeters in 0.3f..0.85f)
        return DeviceDefinition(
            id = id,
            displayName = name,
            dimensions = dimensions,
            screenAspect = screenWidthMeters / screenHeightMeters,
            bodyMeshes = listOf(
                roundedBody(
                    dimensions.widthMeters * SCENE_UNITS_PER_METER,
                    dimensions.heightMeters * SCENE_UNITS_PER_METER,
                    dimensions.depthMeters * SCENE_UNITS_PER_METER,
                    cornerRadiusMeters * SCENE_UNITS_PER_METER,
                ),
                cameraModule(
                    dimensions.widthMeters * SCENE_UNITS_PER_METER,
                    dimensions.heightMeters * SCENE_UNITS_PER_METER,
                    dimensions.depthMeters * SCENE_UNITS_PER_METER,
                ),
            ),
            screenMesh = screenPlane(
                screenWidthMeters * SCENE_UNITS_PER_METER,
                screenHeightMeters * SCENE_UNITS_PER_METER,
                (dimensions.depthMeters / 2f + SCREEN_PROTRUSION_METERS) * SCENE_UNITS_PER_METER,
            ),
        )
    }

    private fun roundedBody(width: Float, height: Float, depth: Float, radius: Float): FloatArray {
        val halfWidth = width / 2f
        val halfHeight = height / 2f
        val halfDepth = depth / 2f
        val safeRadius = radius.coerceAtMost(minOf(halfWidth, halfHeight))
        val contour = mutableListOf<Pair<Float, Float>>()
        val corners = listOf(
            Triple(halfWidth - safeRadius, halfHeight - safeRadius, 0f),
            Triple(-halfWidth + safeRadius, halfHeight - safeRadius, 90f),
            Triple(-halfWidth + safeRadius, -halfHeight + safeRadius, 180f),
            Triple(halfWidth - safeRadius, -halfHeight + safeRadius, 270f),
        )
        val segments = 8
        corners.forEach { (centerX, centerY, startDegrees) ->
            for (step in 0..segments) {
                val radians = Math.toRadians((startDegrees + 90f * step / segments).toDouble())
                contour += (centerX + safeRadius * cos(radians).toFloat()) to
                    (centerY + safeRadius * sin(radians).toFloat())
            }
        }

        val vertices = ArrayList<Float>(contour.size * 12 * FLOATS_PER_VERTEX)
        val center = Vertex(0f, 0f, halfDepth, 0f, 0f, 1f)
        for (index in contour.indices) {
            val next = (index + 1) % contour.size
            val first = Vertex(contour[index].first, contour[index].second, halfDepth, 0f, 0f, 1f)
            val second = Vertex(contour[next].first, contour[next].second, halfDepth, 0f, 0f, 1f)
            appendTriangle(vertices, center, first, second)

            val backCenter = Vertex(0f, 0f, -halfDepth, 0f, 0f, -1f)
            appendTriangle(
                vertices,
                backCenter,
                Vertex(second.x, second.y, -halfDepth, 0f, 0f, -1f),
                Vertex(first.x, first.y, -halfDepth, 0f, 0f, -1f),
            )

            val middleX = (first.x + second.x) / 2f
            val middleY = (first.y + second.y) / 2f
            val length = sqrt(middleX * middleX + middleY * middleY).coerceAtLeast(0.001f)
            val normalX = middleX / length
            val normalY = middleY / length
            val frontA = Vertex(first.x, first.y, halfDepth, normalX, normalY, 0f)
            val frontB = Vertex(second.x, second.y, halfDepth, normalX, normalY, 0f)
            val backA = Vertex(first.x, first.y, -halfDepth, normalX, normalY, 0f)
            val backB = Vertex(second.x, second.y, -halfDepth, normalX, normalY, 0f)
            appendTriangle(vertices, frontA, backA, backB)
            appendTriangle(vertices, frontA, backB, frontB)
        }
        return vertices.toFloatArray()
    }

    /**
     * Raised camera module with two lens rings on the device's back face, in scene units. The body
     * spans z from -halfDepth (back) to +halfDepth (screen side); the bump and lenses protrude in
     * the -z direction. Geometry-only: normals drive the existing lighting, no materials.
     */
    private fun cameraModule(width: Float, height: Float, depth: Float): FloatArray {
        val halfWidth = width / 2f
        val halfHeight = height / 2f
        val halfDepth = depth / 2f
        val bumpHalfWidth = width * 0.22f
        val bumpHalfHeight = height * 0.07f
        val centerX = -halfWidth + bumpHalfWidth + width * 0.06f
        val centerY = halfHeight - bumpHalfHeight - height * 0.05f
        val bumpDepth = depth * 0.35f
        val vertices = ArrayList<Float>(4096)
        appendExtrudedContour(
            vertices,
            roundedRectContour(centerX, centerY, bumpHalfWidth, bumpHalfHeight, bumpHalfWidth * 0.55f),
            -halfDepth,
            -halfDepth - bumpDepth,
        )
        val lensRadius = bumpHalfWidth * 0.30f
        val lensDepth = depth * 0.25f
        val lensZ = -halfDepth - bumpDepth
        appendExtrudedCircle(vertices, centerX - bumpHalfWidth * 0.40f, centerY + bumpHalfHeight * 0.30f, lensZ, lensZ - lensDepth, lensRadius, 16)
        appendExtrudedCircle(vertices, centerX + bumpHalfWidth * 0.40f, centerY - bumpHalfHeight * 0.20f, lensZ, lensZ - lensDepth, lensRadius, 16)
        return vertices.toFloatArray()
    }

    private fun roundedRectContour(
        centerX: Float,
        centerY: Float,
        halfWidth: Float,
        halfHeight: Float,
        radius: Float,
    ): List<Pair<Float, Float>> {
        val safeRadius = radius.coerceAtMost(minOf(halfWidth, halfHeight))
        val contour = mutableListOf<Pair<Float, Float>>()
        val corners = listOf(
            Triple(centerX + halfWidth - safeRadius, centerY + halfHeight - safeRadius, 0f),
            Triple(centerX - halfWidth + safeRadius, centerY + halfHeight - safeRadius, 90f),
            Triple(centerX - halfWidth + safeRadius, centerY - halfHeight + safeRadius, 180f),
            Triple(centerX + halfWidth - safeRadius, centerY - halfHeight + safeRadius, 270f),
        )
        val segments = 6
        corners.forEach { (cornerX, cornerY, startDegrees) ->
            for (step in 0..segments) {
                val radians = Math.toRadians((startDegrees + 90f * step / segments).toDouble())
                contour += (cornerX + safeRadius * cos(radians).toFloat()) to
                    (cornerY + safeRadius * sin(radians).toFloat())
            }
        }
        return contour
    }

    /** Extrudes one contour between two z planes with outward radial sides and both caps. */
    private fun appendExtrudedContour(
        output: MutableList<Float>,
        contour: List<Pair<Float, Float>>,
        zFront: Float,
        zBack: Float,
    ) {
        val center = Vertex(0f, 0f, zFront, 0f, 0f, 1f)
        for (index in contour.indices) {
            val next = (index + 1) % contour.size
            val first = contour[index]
            val second = contour[next]
            val middleX = (first.first + second.first) / 2f
            val middleY = (first.second + second.second) / 2f
            val length = sqrt(middleX * middleX + middleY * middleY).coerceAtLeast(0.001f)
            val normalX = middleX / length
            val normalY = middleY / length
            val frontA = Vertex(first.first, first.second, zFront, normalX, normalY, 0f)
            val frontB = Vertex(second.first, second.second, zFront, normalX, normalY, 0f)
            val backA = Vertex(first.first, first.second, zBack, normalX, normalY, 0f)
            val backB = Vertex(second.first, second.second, zBack, normalX, normalY, 0f)
            appendTriangle(output, frontA, backA, backB)
            appendTriangle(output, frontA, backB, frontB)
        }
        // Front cap (toward the body interior) and back cap (outward from the device).
        val backCenter = Vertex(0f, 0f, zBack, 0f, 0f, -1f)
        for (index in contour.indices) {
            val next = (index + 1) % contour.size
            appendTriangle(
                output,
                center,
                Vertex(contour[index].first, contour[index].second, zFront, 0f, 0f, 1f),
                Vertex(contour[next].first, contour[next].second, zFront, 0f, 0f, 1f),
            )
            appendTriangle(
                output,
                backCenter,
                Vertex(contour[next].first, contour[next].second, zBack, 0f, 0f, -1f),
                Vertex(contour[index].first, contour[index].second, zBack, 0f, 0f, -1f),
            )
        }
    }

    /** Extrudes a cylinder between two z planes; zTo is the protruding, outward-facing cap. */
    private fun appendExtrudedCircle(
        output: MutableList<Float>,
        centerX: Float,
        centerY: Float,
        zFrom: Float,
        zTo: Float,
        radius: Float,
        segments: Int,
    ) {
        val contour = mutableListOf<Pair<Float, Float>>()
        for (index in 0 until segments) {
            val radians = Math.toRadians((360f * index / segments).toDouble())
            contour += (centerX + radius * cos(radians).toFloat()) to
                (centerY + radius * sin(radians).toFloat())
        }
        val centerFront = Vertex(centerX, centerY, zFrom, 0f, 0f, 1f)
        val centerBack = Vertex(centerX, centerY, zTo, 0f, 0f, -1f)
        for (index in contour.indices) {
            val next = (index + 1) % contour.size
            val first = contour[index]
            val second = contour[next]
            val middleX = (first.first + second.first) / 2f - centerX
            val middleY = (first.second + second.second) / 2f - centerY
            val length = sqrt(middleX * middleX + middleY * middleY).coerceAtLeast(0.001f)
            val normalX = middleX / length
            val normalY = middleY / length
            appendTriangle(
                output,
                Vertex(first.first, first.second, zFrom, normalX, normalY, 0f),
                Vertex(first.first, first.second, zTo, normalX, normalY, 0f),
                Vertex(second.first, second.second, zTo, normalX, normalY, 0f),
            )
            appendTriangle(
                output,
                Vertex(first.first, first.second, zFrom, normalX, normalY, 0f),
                Vertex(second.first, second.second, zTo, normalX, normalY, 0f),
                Vertex(second.first, second.second, zFrom, normalX, normalY, 0f),
            )
            appendTriangle(
                output,
                centerFront,
                Vertex(first.first, first.second, zFrom, 0f, 0f, 1f),
                Vertex(second.first, second.second, zFrom, 0f, 0f, 1f),
            )
            appendTriangle(
                output,
                centerBack,
                Vertex(second.first, second.second, zTo, 0f, 0f, -1f),
                Vertex(first.first, first.second, zTo, 0f, 0f, -1f),
            )
        }
    }

    private fun screenPlane(width: Float, height: Float, z: Float): FloatArray {        val left = -width / 2f
        val right = width / 2f
        val bottom = -height / 2f
        val top = height / 2f
        val topLeft = Vertex(left, top, z, 0f, 0f, 1f, 0f, 0f)
        val bottomLeft = Vertex(left, bottom, z, 0f, 0f, 1f, 0f, 1f)
        val bottomRight = Vertex(right, bottom, z, 0f, 0f, 1f, 1f, 1f)
        val topRight = Vertex(right, top, z, 0f, 0f, 1f, 1f, 0f)
        val vertices = ArrayList<Float>(6 * FLOATS_PER_VERTEX)
        appendTriangle(vertices, topLeft, bottomLeft, bottomRight)
        appendTriangle(vertices, topLeft, bottomRight, topRight)
        return vertices.toFloatArray()
    }

    private data class Vertex(
        val x: Float,
        val y: Float,
        val z: Float,
        val nx: Float,
        val ny: Float,
        val nz: Float,
        val u: Float = 0f,
        val v: Float = 0f,
    )

    private fun appendTriangle(output: MutableList<Float>, first: Vertex, second: Vertex, third: Vertex) {
        listOf(first, second, third).forEach { vertex ->
            output += vertex.x
            output += vertex.y
            output += vertex.z
            output += vertex.nx
            output += vertex.ny
            output += vertex.nz
            output += vertex.u
            output += vertex.v
        }
    }

    private const val FLOATS_PER_VERTEX = 8
}
