package com.androidmocks.studio.device

import java.io.IOException
import java.io.InputStream
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Manifest metadata needed to validate one locally supplied generic-device GLB. Dimensions are meters. */
data class DeviceAssetManifest(
    val id: String,
    val displayName: String,
    val sha256: String,
    val dimensions: DeviceDimensions,
    val screenAspect: Float,
)

data class GlbValidationReport(
    val sha256: String,
    val triangleCount: Long,
    val sourceGeometryBytes: Long,
    val geometryBytes: Long,
    val decodedTextureBytes: Long,
    val dimensions: DeviceDimensions,
    val screenAspect: Float,
    val deviceDefinition: DeviceDefinition,
)

/**
 * Bounded, renderer-independent GLB 2.0 validation and geometry conversion. It creates no Android or
 * GPU objects. Returned [DeviceDefinition] geometry is copied and bounded; the caller owns [input]
 * and should invoke this synchronous work on an IO worker.
 */
object GlbDeviceValidator {
    const val MAX_FILE_BYTES = 50 * 1024 * 1024
    const val MAX_JSON_BYTES = 4 * 1024 * 1024
    const val MAX_TRIANGLES = 200_000L
    const val MAX_GEOMETRY_BYTES = DeviceLibrary.MAX_IMPORTED_GEOMETRY_BYTES
    const val MAX_TEXTURE_EDGE = 4096
    const val MAX_DECODED_TEXTURE_BYTES = 32L * 1024L * 1024L

    private const val GLB_MAGIC = 0x46546C67L
    private const val JSON_CHUNK = 0x4E4F534AL
    private const val BIN_CHUNK = 0x004E4942L
    private const val MAX_MANIFEST_JSON_CHARS = 64 * 1024
    private const val MAX_JSON_DEPTH = 32
    private const val MAX_JSON_VALUES = 100_000
    private const val MAX_JSON_STRING_CHARS = 1_000_000
    private const val MAX_MESHES = 128
    private const val MAX_NODES = 512
    private const val MAX_ACCESSORS = 8192
    private const val MAX_BUFFER_VIEWS = 8192
    private const val MAX_PRIMITIVES = 512
    private const val DIMENSION_TOLERANCE = 0.01f
    private const val MIN_DIMENSION_TOLERANCE_METERS = 0.00001f

    /** Reads no more than [MAX_FILE_BYTES] plus one detection byte and leaves [input] open. */
    @Throws(IllegalArgumentException::class, IOException::class)
    fun validate(input: InputStream, manifest: DeviceAssetManifest): GlbValidationReport {
        validateManifest(manifest)
        val bounded = readBounded(input)
        return validateBytes(bounded.bytes, bounded.size, manifest)
    }

    fun validate(bytes: ByteArray, manifest: DeviceAssetManifest): GlbValidationReport =
        validateBytes(bytes, bytes.size, manifest)

    fun parseManifest(json: String): DeviceAssetManifest {
        require(json.length in 1..MAX_MANIFEST_JSON_CHARS) { "Device manifest is empty or exceeds the 64 KiB text limit." }
        val root = GlbJsonParser(json).parse().asObject("device manifest")
        require(root.requiredInt("schemaVersion") == 1) { "Unsupported device manifest schema version." }
        val dimensions = root.requiredObject("dimensionsMeters")
        val manifest = DeviceAssetManifest(
            id = root.requiredString("id"),
            displayName = root.requiredString("displayName"),
            sha256 = root.requiredString("sha256"),
            dimensions = DeviceDimensions(
                widthMeters = dimensions.requiredFloat("width"),
                heightMeters = dimensions.requiredFloat("height"),
                depthMeters = dimensions.requiredFloat("depth"),
            ),
            screenAspect = root.requiredFloat("screenAspect"),
        )
        validateManifest(manifest)
        return manifest
    }

    private fun validateBytes(bytes: ByteArray, size: Int, manifest: DeviceAssetManifest): GlbValidationReport {
        require(size in 1..MAX_FILE_BYTES) { "Device asset exceeds the 50 MiB GLB file limit or is empty." }
        validateManifest(manifest)
        val actualHash = sha256(bytes, size)
        require(actualHash == manifest.sha256) { "Device asset SHA-256 does not match its manifest." }

        val container = readContainer(bytes, size)
        val jsonText = decodeJson(bytes, container.jsonOffset, container.jsonLength)
        val root = GlbJsonParser(jsonText).parse().asObject("GLB JSON")
        validateNoExternalUrisOrExtensions(root)
        listOf("animations", "skins").forEach { field ->
            require(root.optionalArray(field).orEmpty().isEmpty()) { "Animated and skinned device GLBs are not supported." }
        }

        val asset = root.requiredObject("asset")
        require(asset.requiredString("version") == "2.0") { "Only glTF 2.0 GLB assets are supported." }

        val buffers = root.requiredArray("buffers")
        require(buffers.size == 1) { "GLB must contain exactly one embedded binary buffer." }
        val buffer = buffers.single().asObject("buffer")
        val bufferLength = buffer.requiredInt("byteLength")
        require(bufferLength > 0) { "GLB binary buffer is empty." }
        require(container.binLength >= bufferLength && container.binLength - bufferLength <= 3) {
            "GLB binary chunk length does not match its declared buffer. Re-export as a valid GLB 2.0 file."
        }

        val bufferViews = readBufferViews(root.requiredArray("bufferViews"), bufferLength)
        val accessors = readAccessors(root.requiredArray("accessors"), bufferViews)
        val sourceGeometryBytes = accessors.sumOf { it.elementSize.toLong() * it.count }
        require(sourceGeometryBytes <= MAX_GEOMETRY_BYTES) { "GLB accessor data exceeds the 32 MiB geometry input limit." }

        val meshes = root.requiredArray("meshes")
        require(meshes.isNotEmpty() && meshes.size <= MAX_MESHES) { "GLB mesh count is empty or exceeds the supported limit." }
        val meshBounds = ArrayList<Bounds3>(meshes.size)
        var triangleCount = 0L
        var primitiveCount = 0
        meshes.forEachIndexed { meshIndex, rawMesh ->
            val primitives = rawMesh.asObject("mesh $meshIndex").requiredArray("primitives")
            require(primitives.isNotEmpty()) { "GLB mesh $meshIndex has no primitives." }
            val bounds = Bounds3.empty()
            primitives.forEach { rawPrimitive ->
                primitiveCount++
                require(primitiveCount <= MAX_PRIMITIVES) { "GLB has too many mesh primitives." }
                val primitive = rawPrimitive.asObject("mesh primitive")
                require("targets" !in primitive) { "Morph-target device geometry is not supported." }
                require((primitive.optionalInt("mode") ?: 4) == 4) {
                    "Only triangle-list device geometry is supported. Re-export the model using triangles."
                }
                val attributes = primitive.requiredObject("attributes")
                val positionIndex = attributes.requiredInt("POSITION")
                val position = accessors.getOrNull(positionIndex)
                    ?: throw IllegalArgumentException("GLB position accessor is out of range.")
                require(position.componentType == 5126 && position.type == "VEC3" && !position.normalized) {
                    "GLB positions must use non-normalized float VEC3 coordinates in meters."
                }
                val positionBounds = readVec3Bounds(bytes, container.binOffset, bufferViews, position)
                bounds.include(positionBounds)

                attributes.forEach { (semantic, rawAccessorIndex) ->
                    require(semantic in setOf("POSITION", "NORMAL", "TEXCOORD_0")) {
                        "GLB uses unsupported vertex attribute '$semantic'."
                    }
                    val accessorIndex = rawAccessorIndex.asInt("vertex attribute accessor")
                    val accessor = accessors.getOrNull(accessorIndex)
                        ?: throw IllegalArgumentException("GLB vertex attribute accessor is out of range.")
                    if (semantic != "POSITION") {
                        val expectedType = if (semantic == "NORMAL") "VEC3" else "VEC2"
                        require(accessor.componentType == 5126 && accessor.type == expectedType && !accessor.normalized) {
                            "GLB $semantic values must use non-normalized float $expectedType data."
                        }
                        require(accessor.count == position.count) { "GLB vertex attributes have inconsistent vertex counts." }
                        if (semantic == "NORMAL") {
                            validateVec3Values(bytes, container.binOffset, bufferViews, accessor, "normal")
                        }
                    }
                }

                val indicesIndex = primitive.optionalInt("indices")
                val elementCount = if (indicesIndex == null) {
                    position.count
                } else {
                    val indices = accessors.getOrNull(indicesIndex)
                        ?: throw IllegalArgumentException("GLB index accessor is out of range.")
                    require(indices.type == "SCALAR" && indices.componentType in setOf(5121, 5123, 5125) && !indices.normalized) {
                        "GLB indices must use unsigned byte, short or int scalar data."
                    }
                    validateIndices(bytes, container.binOffset, bufferViews, indices, position.count)
                    indices.count
                }
                require(elementCount % 3 == 0) { "GLB triangle data must contain complete groups of three vertices or indices." }
                triangleCount += elementCount / 3L
                require(triangleCount <= MAX_TRIANGLES) { "Device geometry exceeds the 200,000 triangle limit." }
            }
            meshBounds += bounds
        }

        val nodes = root.requiredArray("nodes")
        require(nodes.isNotEmpty() && nodes.size <= MAX_NODES) { "GLB node count is empty or exceeds the supported limit." }
        nodes.forEachIndexed { nodeIndex, rawNode ->
            val node = rawNode.asObject("node $nodeIndex")
            node.optionalInt("mesh")?.let { meshIndex ->
                require(meshIndex in meshes.indices) { "GLB node $nodeIndex references a missing mesh." }
            }
            node.optionalArray("children")?.forEach { child ->
                require(child.asInt("node child") in nodes.indices) { "GLB node $nodeIndex references a missing child." }
            }
            require("skin" !in node) { "Skinned device nodes are not supported." }
        }
        val bodyNodeIndex = uniqueNodeIndex(nodes, "body")
        val screenNodeIndex = uniqueNodeIndex(nodes, "screen")
        require(bodyNodeIndex != screenNodeIndex) { "GLB body and screen must be separate nodes." }
        val bodyMeshIndex = meshForNode(nodes[bodyNodeIndex], meshes.size, "body")
        val screenMeshIndex = meshForNode(nodes[screenNodeIndex], meshes.size, "screen")
        require(bodyMeshIndex != screenMeshIndex) { "GLB body and screen must use separate meshes." }
        validateNodeTransform(nodes[bodyNodeIndex], "body")
        validateNodeTransform(nodes[screenNodeIndex], "screen")
        validateDefaultScene(root, bodyNodeIndex, screenNodeIndex, nodes.size)

        val actualDimensions = meshBounds[bodyMeshIndex].dimensions()
        require(matchesDimension(actualDimensions.widthMeters, manifest.dimensions.widthMeters) &&
            matchesDimension(actualDimensions.heightMeters, manifest.dimensions.heightMeters) &&
            matchesDimension(actualDimensions.depthMeters, manifest.dimensions.depthMeters)
        ) {
            "GLB body bounds differ from the manifest by more than 1%. Confirm dimensions are in meters and apply model transforms."
        }
        val bodyBounds = meshBounds[bodyMeshIndex]
        require(isCentered(bodyBounds.minX, bodyBounds.maxX, manifest.dimensions.widthMeters) &&
            isCentered(bodyBounds.minY, bodyBounds.maxY, manifest.dimensions.heightMeters) &&
            isCentered(bodyBounds.minZ, bodyBounds.maxZ, manifest.dimensions.depthMeters)
        ) { "GLB body origin must be at the center of its bounds." }

        val screenBounds = meshBounds[screenMeshIndex]
        val actualScreenAspect = screenBounds.width() / screenBounds.height()
        require(actualScreenAspect.isFinite() && matchesDimension(actualScreenAspect, manifest.screenAspect)) {
            "GLB screen geometry does not match the screen aspect in its manifest."
        }
        require(isCentered(screenBounds.minX, screenBounds.maxX, manifest.dimensions.widthMeters) &&
            isCentered(screenBounds.minY, screenBounds.maxY, manifest.dimensions.heightMeters)
        ) { "GLB screen surface must be centered on the device body." }
        require(screenBounds.minZ >= bodyBounds.maxZ - max(manifest.dimensions.depthMeters * DIMENSION_TOLERANCE, MIN_DIMENSION_TOLERANCE_METERS)) {
            "GLB screen surface must face the positive-Z side of the device body."
        }
        validateScreenUvs(bytes, container.binOffset, meshes[screenMeshIndex], accessors, bufferViews)

        val decodedTextureBytes = validateImages(root, bytes, container.binOffset, bufferViews)
        validateTextureReferences(root, decodedTextureBytes.imageCount)

        val converted = convertDevice(
            bytes,
            container.binOffset,
            meshes,
            bodyMeshIndex,
            screenMeshIndex,
            accessors,
            bufferViews,
            manifest,
            actualDimensions,
            actualScreenAspect,
            actualHash,
        )

        return GlbValidationReport(
            sha256 = actualHash,
            triangleCount = triangleCount,
            sourceGeometryBytes = sourceGeometryBytes,
            geometryBytes = converted.geometryBytes,
            decodedTextureBytes = decodedTextureBytes.bytes,
            dimensions = actualDimensions,
            screenAspect = actualScreenAspect,
            deviceDefinition = converted,
        )
    }

    private fun validateManifest(manifest: DeviceAssetManifest) {
        require(manifest.id.isNotBlank() && manifest.id.length <= 80) { "Device manifest ID must be 1–80 characters." }
        require(manifest.displayName.isNotBlank() && manifest.displayName.length <= 120) {
            "Device manifest name must be 1–120 characters."
        }
        require(manifest.sha256.matches(Regex("[0-9a-f]{64}"))) { "Device manifest SHA-256 must be 64 lowercase hexadecimal characters." }
        val dimensions = manifest.dimensions
        require(dimensions.widthMeters.isFinite() && dimensions.widthMeters > 0f &&
            dimensions.heightMeters.isFinite() && dimensions.heightMeters > 0f &&
            dimensions.depthMeters.isFinite() && dimensions.depthMeters > 0f
        ) { "Device manifest dimensions must be positive finite meters." }
        require(manifest.screenAspect.isFinite() && manifest.screenAspect > 0f) {
            "Device manifest screen aspect must be positive and finite."
        }
    }

    private fun readContainer(bytes: ByteArray, size: Int): GlbContainer {
        require(size >= 20) { "File is too short to be a GLB 2.0 asset." }
        require(readU32(bytes, 0) == GLB_MAGIC) { "File header is not a GLB asset." }
        require(readU32(bytes, 4) == 2L) { "Only GLB version 2 is supported." }
        require(readU32(bytes, 8) == size.toLong()) { "GLB declared length does not match the file size." }
        val jsonLength = readU32(bytes, 12)
        require(jsonLength >= 4L && jsonLength <= MAX_JSON_BYTES.toLong() && jsonLength % 4L == 0L) {
            "GLB JSON chunk is empty, oversized or not four-byte aligned."
        }
        require(readU32(bytes, 16) == JSON_CHUNK) { "GLB must start with a JSON chunk." }
        val jsonOffset = 20
        val afterJson = jsonOffset.toLong() + jsonLength
        require(afterJson + 8L <= size.toLong()) { "GLB JSON chunk length exceeds the file." }
        val binLength = readU32(bytes, afterJson.toInt())
        require(binLength % 4L == 0L && readU32(bytes, afterJson.toInt() + 4) == BIN_CHUNK) {
            "GLB must contain one aligned binary chunk after JSON."
        }
        val binOffset = afterJson + 8L
        require(binOffset + binLength == size.toLong()) { "GLB contains truncated or unsupported extra chunks." }
        return GlbContainer(jsonOffset, jsonLength.toInt(), binOffset.toInt(), binLength.toInt())
    }

    private fun decodeJson(bytes: ByteArray, offset: Int, length: Int): String = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, offset, length).slice())
            .toString()
    } catch (error: Exception) {
        throw IllegalArgumentException("GLB JSON chunk is not valid UTF-8.", error)
    }

    private fun validateNoExternalUrisOrExtensions(root: Any?) {
        when (root) {
            is Map<*, *> -> {
                if ("uri" in root) throw IllegalArgumentException("External and data URI references are not allowed in device GLBs.")
                if ("extensions" in root) {
                    val extensions = root["extensions"] as? Map<*, *>
                        ?: throw IllegalArgumentException("GLB extensions must be an object.")
                    require(extensions.isEmpty()) { "GLB material or geometry extensions are not supported by this validator." }
                }
                root.forEach { (_, value) -> validateNoExternalUrisOrExtensions(value) }
            }
            is List<*> -> root.forEach(::validateNoExternalUrisOrExtensions)
        }
        val objectRoot = root as? Map<*, *> ?: return
        listOf("extensionsUsed", "extensionsRequired").forEach { key ->
            if (key !in objectRoot) return@forEach
            val value = objectRoot[key]
            require((value as? List<*>)?.isEmpty() == true) { "GLB declares unsupported $key." }
        }
    }

    private fun readBufferViews(rawViews: List<Any?>, bufferLength: Int): List<BufferView> {
        require(rawViews.isNotEmpty() && rawViews.size <= MAX_BUFFER_VIEWS) { "GLB buffer view count is empty or exceeds the supported limit." }
        return rawViews.mapIndexed { index, value ->
            val view = value.asObject("buffer view $index")
            require(view.requiredInt("buffer") == 0) { "GLB buffer views must reference the embedded buffer." }
            val offset = view.optionalInt("byteOffset") ?: 0
            val length = view.requiredInt("byteLength")
            require(offset >= 0 && length > 0 && offset.toLong() + length <= bufferLength.toLong()) {
                "GLB buffer view $index extends beyond the embedded buffer."
            }
            val stride = view.optionalInt("byteStride")
            require(stride == null || stride in 4..252 && stride % 4 == 0) {
                "GLB buffer view $index has an invalid byte stride."
            }
            view.optionalInt("target")?.let { target ->
                require(target == 34962 || target == 34963) { "GLB buffer view $index has an unsupported target." }
            }
            BufferView(offset, length, stride)
        }
    }

    private fun readAccessors(rawAccessors: List<Any?>, views: List<BufferView>): List<Accessor> {
        require(rawAccessors.isNotEmpty() && rawAccessors.size <= MAX_ACCESSORS) {
            "GLB accessor count is empty or exceeds the supported limit."
        }
        return rawAccessors.mapIndexed { index, value ->
            val accessor = value.asObject("accessor $index")
            require("sparse" !in accessor) { "Sparse GLB accessors are not supported." }
            val viewIndex = accessor.requiredInt("bufferView")
            val view = views.getOrNull(viewIndex) ?: throw IllegalArgumentException("GLB accessor $index references a missing buffer view.")
            val componentType = accessor.requiredInt("componentType")
            val componentBytes = when (componentType) {
                5120, 5121 -> 1
                5122, 5123 -> 2
                5125, 5126 -> 4
                else -> throw IllegalArgumentException("GLB accessor $index uses an unsupported component type.")
            }
            val components = when (accessor.requiredString("type")) {
                "SCALAR" -> 1
                "VEC2" -> 2
                "VEC3" -> 3
                "VEC4" -> 4
                else -> throw IllegalArgumentException("GLB accessor $index uses an unsupported accessor type.")
            }
            val count = accessor.requiredInt("count")
            require(count > 0) { "GLB accessor $index has no elements." }
            val byteOffset = accessor.optionalInt("byteOffset") ?: 0
            require(byteOffset >= 0 && (view.offset.toLong() + byteOffset) % componentBytes == 0L) {
                "GLB accessor $index has a negative or misaligned byte offset."
            }
            val elementSize = componentBytes * components
            val stride = view.stride ?: elementSize
            require(stride >= elementSize) { "GLB accessor $index byte stride is smaller than its element." }
            val end = byteOffset.toLong() + (count - 1L) * stride + elementSize
            require(end <= view.length.toLong()) { "GLB accessor $index extends beyond its buffer view." }
            val normalized = accessor.optionalBoolean("normalized") ?: false
            if (componentType == 5126) require(!normalized) { "Float GLB accessors cannot be marked normalized." }
            Accessor(viewIndex, byteOffset, componentType, count, accessor.requiredString("type"), elementSize, stride, normalized)
        }
    }

    private fun validateIndices(
        bytes: ByteArray,
        binOffset: Int,
        views: List<BufferView>,
        indices: Accessor,
        vertexCount: Int,
    ) {
        val componentBytes = componentSize(indices.componentType)
        val view = views[indices.bufferView]
        val start = binOffset + view.offset + indices.byteOffset
        repeat(indices.count) { index ->
            val value = readUnsigned(bytes, start + index * indices.stride, componentBytes)
            require(value < vertexCount.toLong()) { "GLB index references a vertex outside its position accessor." }
        }
    }

    private fun readVec3Bounds(
        bytes: ByteArray,
        binOffset: Int,
        views: List<BufferView>,
        accessor: Accessor,
    ): Bounds3 {
        val view = views[accessor.bufferView]
        val start = binOffset + view.offset + accessor.byteOffset
        val bounds = Bounds3.empty()
        repeat(accessor.count) { index ->
            val offset = start + index * accessor.stride
            val x = readFloat(bytes, offset)
            val y = readFloat(bytes, offset + 4)
            val z = readFloat(bytes, offset + 8)
            require(x.isFinite() && y.isFinite() && z.isFinite()) { "GLB positions and normals must contain only finite values." }
            bounds.include(x, y, z)
        }
        return bounds
    }

    private fun validateVec3Values(
        bytes: ByteArray,
        binOffset: Int,
        views: List<BufferView>,
        accessor: Accessor,
        label: String,
    ) {
        val view = views[accessor.bufferView]
        val start = binOffset + view.offset + accessor.byteOffset
        repeat(accessor.count) { index ->
            val offset = start + index * accessor.stride
            require(readFloat(bytes, offset).isFinite() && readFloat(bytes, offset + 4).isFinite() && readFloat(bytes, offset + 8).isFinite()) {
                "GLB $label values must be finite."
            }
        }
    }

    private fun validateScreenUvs(
        bytes: ByteArray,
        binOffset: Int,
        rawMesh: Any?,
        accessors: List<Accessor>,
        views: List<BufferView>,
    ) {
        val primitives = rawMesh.asObject("screen mesh").requiredArray("primitives")
        primitives.forEach { rawPrimitive ->
            val primitive = rawPrimitive.asObject("screen primitive")
            val attributes = primitive.requiredObject("attributes")
            val uvIndex = attributes.requiredInt("TEXCOORD_0")
            val accessor = accessors.getOrNull(uvIndex)
                ?: throw IllegalArgumentException("GLB screen UV accessor is out of range.")
            require(accessor.componentType == 5126 && accessor.type == "VEC2" && !accessor.normalized) {
                "GLB screen UVs must use non-normalized float VEC2 data."
            }
            val view = views[accessor.bufferView]
            val start = binOffset + view.offset + accessor.byteOffset
            repeat(accessor.count) { index ->
                val offset = start + index * accessor.stride
                val u = readFloat(bytes, offset)
                val v = readFloat(bytes, offset + 4)
                require(u.isFinite() && v.isFinite() && u in 0f..1f && v in 0f..1f) {
                    "GLB screen UV coordinates must be finite and normalized to 0–1."
                }
            }
        }
    }

    private fun uniqueNodeIndex(nodes: List<Any?>, expectedName: String): Int {
        val matches = nodes.indices.filter { nodes[it].asObject("node")["name"] == expectedName }
        require(matches.size == 1) { "GLB must contain exactly one '$expectedName' node." }
        return matches.single()
    }

    private fun meshForNode(rawNode: Any?, meshCount: Int, label: String): Int {
        val node = rawNode.asObject("$label node")
        val mesh = node.requiredInt("mesh")
        require(mesh in 0 until meshCount) { "GLB $label node references a missing mesh." }
        val children = node.optionalArray("children") ?: emptyList()
        require(children.isEmpty()) { "GLB $label node cannot have child transforms." }
        return mesh
    }

    private fun validateNodeTransform(rawNode: Any?, label: String) {
        val node = rawNode.asObject("$label node")
        node["matrix"]?.let { values ->
            val matrix = values.asFloatArray("$label node matrix", 16)
            val identity = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
            require(matrix.indices.all { abs(matrix[it] - identity[it]) <= 0.000001f }) {
                "GLB $label node transform must be applied to its mesh before export."
            }
        }
        node["translation"]?.let { values ->
            require(values.asFloatArray("$label node translation", 3).all { abs(it) <= 0.000001f }) {
                "GLB $label node transform must be applied to its mesh before export."
            }
        }
        node["rotation"]?.let { values ->
            val rotation = values.asFloatArray("$label node rotation", 4)
            require(rotation.indices.all { abs(rotation[it] - floatArrayOf(0f, 0f, 0f, 1f)[it]) <= 0.000001f }) {
                "GLB $label node transform must be applied to its mesh before export."
            }
        }
        node["scale"]?.let { values ->
            require(values.asFloatArray("$label node scale", 3).all { abs(it - 1f) <= 0.000001f }) {
                "GLB $label node transform must be applied to its mesh before export."
            }
        }
    }

    private fun validateDefaultScene(root: Map<String, Any?>, bodyNode: Int, screenNode: Int, nodeCount: Int) {
        val scenes = root.requiredArray("scenes")
        require(scenes.isNotEmpty()) { "GLB has no scene." }
        val sceneIndex = root.optionalInt("scene") ?: 0
        val scene = scenes.getOrNull(sceneIndex)?.asObject("default scene")
            ?: throw IllegalArgumentException("GLB default scene index is out of range.")
        val roots = scene.requiredArray("nodes").map { it.asInt("scene node") }
        require(roots.all { it in 0 until nodeCount }) { "GLB default scene references a missing node." }
        require(bodyNode in roots && screenNode in roots) { "GLB body and screen nodes must be roots in the default scene." }
    }

    private fun validateImages(root: Map<String, Any?>, bytes: ByteArray, binOffset: Int, views: List<BufferView>): TextureSummary {
        val images = root.optionalArray("images") ?: return TextureSummary(0L, 0)
        var decodedBytes = 0L
        images.forEachIndexed { index, rawImage ->
            val image = rawImage.asObject("image $index")
            val viewIndex = image.requiredInt("bufferView")
            val view = views.getOrNull(viewIndex) ?: throw IllegalArgumentException("GLB image $index references a missing buffer view.")
            val mimeType = image.requiredString("mimeType")
            val start = binOffset + view.offset
            val dimensions = when (mimeType) {
                "image/png" -> readPngDimensions(bytes, start, view.length)
                "image/jpeg" -> readJpegDimensions(bytes, start, view.length)
                else -> throw IllegalArgumentException("GLB image $index must be an embedded PNG or JPEG texture.")
            }
            require(dimensions.first in 1..MAX_TEXTURE_EDGE && dimensions.second in 1..MAX_TEXTURE_EDGE) {
                "GLB texture edge exceeds the $MAX_TEXTURE_EDGE pixel limit."
            }
            decodedBytes += dimensions.first.toLong() * dimensions.second * 4L
            require(decodedBytes <= MAX_DECODED_TEXTURE_BYTES) { "GLB decoded textures exceed the 32 MiB memory budget." }
        }
        return TextureSummary(decodedBytes, images.size)
    }

    private fun validateTextureReferences(root: Map<String, Any?>, imageCount: Int) {
        val textures = root.optionalArray("textures") ?: return
        textures.forEachIndexed { index, rawTexture ->
            val texture = rawTexture.asObject("texture $index")
            val source = texture.requiredInt("source")
            require(source in 0 until imageCount) { "GLB texture $index references a missing image." }
            texture.optionalInt("sampler")?.let { sampler ->
                val samplers = root.optionalArray("samplers") ?: emptyList()
                require(sampler in samplers.indices) { "GLB texture $index references a missing sampler." }
            }
        }
    }

    /**
     * Converts the validated body and screen meshes into renderer vertex data. Coordinates are
     * scaled to scene units ([DeviceLibrary.SCENE_UNITS_PER_METER] per meter); vertices use the
     * renderer's 8-float layout (x, y, z, nx, ny, nz, u, v). Meshes missing NORMAL attributes get
     * flat face normals; UVs are passed through unchanged because glTF and the screen plane share
     * a top-left UV origin.
     */
    private fun convertDevice(
        bytes: ByteArray,
        binOffset: Int,
        meshes: List<Any?>,
        bodyMeshIndex: Int,
        screenMeshIndex: Int,
        accessors: List<Accessor>,
        views: List<BufferView>,
        manifest: DeviceAssetManifest,
        actualDimensions: DeviceDimensions,
        actualScreenAspect: Float,
        actualHash: String,
    ): DeviceDefinition = DeviceDefinition(
        id = manifest.id,
        displayName = manifest.displayName,
        dimensions = actualDimensions,
        screenAspect = actualScreenAspect,
        bodyMeshes = listOf(convertMesh(bytes, binOffset, meshes[bodyMeshIndex], accessors, views)),
        screenMesh = convertMesh(bytes, binOffset, meshes[screenMeshIndex], accessors, views),
        imported = true,
        sha256 = actualHash,
    )

    private fun convertMesh(
        bytes: ByteArray,
        binOffset: Int,
        rawMesh: Any?,
        accessors: List<Accessor>,
        views: List<BufferView>,
    ): FloatArray {
        val primitives = rawMesh.asObject("device mesh").requiredArray("primitives")
        val sources = primitives.map { primitive -> primitiveSources(binOffset, views, primitive, accessors) }
        val output = FloatArray(sources.sumOf { it.elementCount * FLOATS_PER_OUTPUT_VERTEX })
        var cursor = 0
        sources.forEach { source -> cursor = appendPrimitive(bytes, source, output, cursor) }
        return output
    }

    private fun primitiveSources(
        binOffset: Int,
        views: List<BufferView>,
        rawPrimitive: Any?,
        accessors: List<Accessor>,
    ): PrimitiveSources {
        val primitive = rawPrimitive.asObject("device primitive")
        val attributes = primitive.requiredObject("attributes")
        val position = accessors[attributes.requiredInt("POSITION")]
        val normal = attributes.optionalInt("NORMAL")?.let { accessors[it] }
        val uv = attributes.optionalInt("TEXCOORD_0")?.let { accessors[it] }
        val indices = primitive.optionalInt("indices")?.let { accessors[it] }
        fun start(accessor: Accessor): Int = binOffset + views[accessor.bufferView].offset + accessor.byteOffset
        return PrimitiveSources(
            positionStart = start(position),
            positionStride = position.stride,
            normalStart = normal?.let { start(it) } ?: -1,
            normalStride = normal?.stride ?: 0,
            uvStart = uv?.let { start(it) } ?: -1,
            uvStride = uv?.stride ?: 0,
            indexStart = indices?.let { start(it) } ?: -1,
            indexStride = indices?.stride ?: 0,
            indexBytes = indices?.let { componentSize(it.componentType) } ?: 0,
            elementCount = indices?.count ?: position.count,
        )
    }

    private fun appendPrimitive(bytes: ByteArray, source: PrimitiveSources, output: FloatArray, cursor: Int): Int {
        fun vertexIndex(offset: Int): Int =
            if (source.indexBytes == 0) offset
            else readUnsigned(bytes, source.indexStart + offset * source.indexStride, source.indexBytes).toInt()

        var out = cursor
        var triangle = 0
        while (triangle < source.elementCount / 3) {
            val indices = intArrayOf(
                vertexIndex(triangle * 3),
                vertexIndex(triangle * 3 + 1),
                vertexIndex(triangle * 3 + 2),
            )
            val xs = FloatArray(3)
            val ys = FloatArray(3)
            val zs = FloatArray(3)
            indices.forEachIndexed { slot, index ->
                val offset = source.positionStart + index * source.positionStride
                xs[slot] = readFloat(bytes, offset)
                ys[slot] = readFloat(bytes, offset + 4)
                zs[slot] = readFloat(bytes, offset + 8)
            }
            var normalX = 0f
            var normalY = 0f
            var normalZ = 1f
            if (source.normalStart < 0) {
                val ax = xs[1] - xs[0]
                val ay = ys[1] - ys[0]
                val az = zs[1] - zs[0]
                val bx = xs[2] - xs[0]
                val by = ys[2] - ys[0]
                val bz = zs[2] - zs[0]
                val crossX = ay * bz - az * by
                val crossY = az * bx - ax * bz
                val crossZ = ax * by - ay * bx
                val length = sqrt(crossX * crossX + crossY * crossY + crossZ * crossZ)
                if (length > 1e-12f) {
                    normalX = crossX / length
                    normalY = crossY / length
                    normalZ = crossZ / length
                }
            }
            indices.forEachIndexed { slot, index ->
                if (source.normalStart >= 0) {
                    val offset = source.normalStart + index * source.normalStride
                    normalX = readFloat(bytes, offset)
                    normalY = readFloat(bytes, offset + 4)
                    normalZ = readFloat(bytes, offset + 8)
                }
                val u = if (source.uvStart < 0) 0f else readFloat(bytes, source.uvStart + index * source.uvStride)
                val v = if (source.uvStart < 0) 0f else readFloat(bytes, source.uvStart + index * source.uvStride + 4)
                output[out++] = xs[slot] * DeviceLibrary.SCENE_UNITS_PER_METER
                output[out++] = ys[slot] * DeviceLibrary.SCENE_UNITS_PER_METER
                output[out++] = zs[slot] * DeviceLibrary.SCENE_UNITS_PER_METER
                output[out++] = normalX
                output[out++] = normalY
                output[out++] = normalZ
                output[out++] = u
                output[out++] = v
            }
            triangle++
        }
        return out
    }

    private const val FLOATS_PER_OUTPUT_VERTEX = 8

    private class PrimitiveSources(
        val positionStart: Int,
        val positionStride: Int,
        val normalStart: Int,
        val normalStride: Int,
        val uvStart: Int,
        val uvStride: Int,
        val indexStart: Int,
        val indexStride: Int,
        val indexBytes: Int,
        val elementCount: Int,
    )

    private fun readPngDimensions(bytes: ByteArray, offset: Int, length: Int): Pair<Int, Int> {
        val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        require(length >= 29 && signature.indices.all { bytes[offset + it] == signature[it] }) {
            "Embedded GLB PNG texture has an invalid header."
        }
        require(readU32BigEndian(bytes, offset + 8) == 13L && readAscii(bytes, offset + 12, 4) == "IHDR") {
            "Embedded GLB PNG texture is missing its IHDR header."
        }
        val width = readU32BigEndian(bytes, offset + 16)
        val height = readU32BigEndian(bytes, offset + 20)
        require(width > 0L && width <= Int.MAX_VALUE.toLong() && height > 0L && height <= Int.MAX_VALUE.toLong()) {
            "Embedded GLB PNG texture has invalid dimensions."
        }
        return width.toInt() to height.toInt()
    }

    private fun readJpegDimensions(bytes: ByteArray, offset: Int, length: Int): Pair<Int, Int> {
        val end = offset + length
        require(length >= 4 && byteAt(bytes, offset) == 0xFF && byteAt(bytes, offset + 1) == 0xD8) {
            "Embedded GLB JPEG texture has an invalid header."
        }
        var index = offset + 2
        while (index < end) {
            require(byteAt(bytes, index) == 0xFF) { "Embedded GLB JPEG texture has a malformed marker." }
            while (index < end && byteAt(bytes, index) == 0xFF) index++
            require(index < end) { "Embedded GLB JPEG texture ends inside a marker." }
            val marker = byteAt(bytes, index++)
            if (marker == 0xD9 || marker == 0xDA) break
            if (marker == 0x01 || marker in 0xD0..0xD7) continue
            require(index + 2 <= end) { "Embedded GLB JPEG texture has a truncated segment." }
            val segmentLength = byteAt(bytes, index) * 256 + byteAt(bytes, index + 1)
            require(segmentLength >= 2 && index + segmentLength <= end) { "Embedded GLB JPEG texture has an invalid segment length." }
            if (marker in setOf(0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF)) {
                require(segmentLength >= 7) { "Embedded GLB JPEG frame header is truncated." }
                val height = byteAt(bytes, index + 3) * 256 + byteAt(bytes, index + 4)
                val width = byteAt(bytes, index + 5) * 256 + byteAt(bytes, index + 6)
                require(width > 0 && height > 0) { "Embedded GLB JPEG texture has invalid dimensions." }
                return width to height
            }
            index += segmentLength
        }
        throw IllegalArgumentException("Embedded GLB JPEG texture has no supported frame header.")
    }

    private fun matchesDimension(actual: Float, expected: Float): Boolean =
        actual.isFinite() && abs(actual - expected) <= max(expected * DIMENSION_TOLERANCE, MIN_DIMENSION_TOLERANCE_METERS)

    private fun isCentered(minimum: Float, maximum: Float, expectedExtent: Float): Boolean =
        abs((minimum + maximum) / 2f) <= max(expectedExtent * DIMENSION_TOLERANCE, MIN_DIMENSION_TOLERANCE_METERS)

    private fun readFloat(bytes: ByteArray, offset: Int): Float = Float.fromBits(readU32(bytes, offset).toInt())

    private fun readUnsigned(bytes: ByteArray, offset: Int, byteCount: Int): Long = when (byteCount) {
        1 -> byteAt(bytes, offset).toLong()
        2 -> (byteAt(bytes, offset) or (byteAt(bytes, offset + 1) shl 8)).toLong()
        4 -> readU32(bytes, offset)
        else -> throw IllegalArgumentException("Unsupported GLB integer width.")
    }

    private fun componentSize(componentType: Int): Int = when (componentType) {
        5121 -> 1
        5123 -> 2
        5125 -> 4
        else -> throw IllegalArgumentException("Unsupported GLB index component type.")
    }

    private fun readU32(bytes: ByteArray, offset: Int): Long =
        byteAt(bytes, offset).toLong() or
            (byteAt(bytes, offset + 1).toLong() shl 8) or
            (byteAt(bytes, offset + 2).toLong() shl 16) or
            (byteAt(bytes, offset + 3).toLong() shl 24)

    private fun readU32BigEndian(bytes: ByteArray, offset: Int): Long =
        (byteAt(bytes, offset).toLong() shl 24) or
            (byteAt(bytes, offset + 1).toLong() shl 16) or
            (byteAt(bytes, offset + 2).toLong() shl 8) or
            byteAt(bytes, offset + 3).toLong()

    private fun readAscii(bytes: ByteArray, offset: Int, length: Int): String =
        String(bytes, offset, length, StandardCharsets.US_ASCII)

    private fun byteAt(bytes: ByteArray, offset: Int): Int {
        require(offset in bytes.indices) { "GLB binary data is truncated." }
        return bytes[offset].toInt() and 0xFF
    }

    private fun sha256(bytes: ByteArray, size: Int): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(bytes, 0, size)
        return digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
    }

    private fun readBounded(input: InputStream): BoundedBytes {
        var data = ByteArray(8192)
        var size = 0
        while (true) {
            if (size == MAX_FILE_BYTES) {
                require(input.read() == -1) { "Device asset exceeds the 50 MiB GLB file limit." }
                return BoundedBytes(data, size)
            }
            if (size == data.size) {
                val capacity = minOf(MAX_FILE_BYTES, max(data.size * 2, data.size + 8192))
                data = data.copyOf(capacity)
            }
            val count = input.read(data, size, minOf(data.size - size, MAX_FILE_BYTES - size))
            when {
                count < 0 -> return BoundedBytes(data, size)
                count > 0 -> size += count
                else -> {
                    val oneByte = input.read()
                    if (oneByte < 0) return BoundedBytes(data, size)
                    require(size < MAX_FILE_BYTES) { "Device asset exceeds the 50 MiB GLB file limit." }
                    if (size == data.size) data = data.copyOf(minOf(MAX_FILE_BYTES, max(data.size * 2, data.size + 8192)))
                    data[size++] = oneByte.toByte()
                }
            }
        }
    }

    private data class GlbContainer(val jsonOffset: Int, val jsonLength: Int, val binOffset: Int, val binLength: Int)
    private data class BoundedBytes(val bytes: ByteArray, val size: Int)
    private data class BufferView(val offset: Int, val length: Int, val stride: Int?)
    private data class Accessor(
        val bufferView: Int,
        val byteOffset: Int,
        val componentType: Int,
        val count: Int,
        val type: String,
        val elementSize: Int,
        val stride: Int,
        val normalized: Boolean,
    )
    private data class TextureSummary(val bytes: Long, val imageCount: Int)

    private data class Bounds3(
        var minX: Float,
        var minY: Float,
        var minZ: Float,
        var maxX: Float,
        var maxY: Float,
        var maxZ: Float,
    ) {
        fun include(x: Float, y: Float, z: Float) {
            minX = minOf(minX, x); minY = minOf(minY, y); minZ = minOf(minZ, z)
            maxX = maxOf(maxX, x); maxY = maxOf(maxY, y); maxZ = maxOf(maxZ, z)
        }

        fun include(other: Bounds3) {
            include(other.minX, other.minY, other.minZ)
            include(other.maxX, other.maxY, other.maxZ)
        }

        fun width(): Float = maxX - minX
        fun height(): Float = maxY - minY
        fun dimensions(): DeviceDimensions = DeviceDimensions(width(), height(), maxZ - minZ)

        companion object {
            fun empty() = Bounds3(
                Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY,
            )
        }
    }

    private class GlbJsonParser(private val input: String) {
        private var index = 0
        private var values = 0

        fun parse(): Any? {
            val value = parseValue(0)
            skipWhitespace()
            require(index == input.length) { "Unexpected content after GLB JSON." }
            return value
        }

        private fun parseValue(depth: Int): Any? {
            require(depth <= GlbDeviceValidator.MAX_JSON_DEPTH) { "GLB JSON is nested too deeply." }
            require(++values <= GlbDeviceValidator.MAX_JSON_VALUES) { "GLB JSON contains too many values." }
            skipWhitespace()
            require(index < input.length) { "Unexpected end of GLB JSON." }
            return when (input[index]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> parseString()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Invalid GLB JSON value at character $index.")
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?> {
            index++
            skipWhitespace()
            val result = linkedMapOf<String, Any?>()
            if (take('}')) return result
            while (true) {
                skipWhitespace()
                require(index < input.length && input[index] == '"') { "GLB JSON object keys must be strings." }
                val key = parseString()
                require(key !in result) { "Duplicate GLB JSON field '$key'." }
                skipWhitespace()
                require(take(':')) { "Expected ':' in GLB JSON object." }
                result[key] = parseValue(depth)
                skipWhitespace()
                if (take('}')) return result
                require(take(',')) { "Expected ',' in GLB JSON object." }
            }
        }

        private fun parseArray(depth: Int): List<Any?> {
            index++
            skipWhitespace()
            val result = mutableListOf<Any?>()
            if (take(']')) return result
            while (true) {
                result += parseValue(depth)
                skipWhitespace()
                if (take(']')) return result
                require(take(',')) { "Expected ',' in GLB JSON array." }
            }
        }

        private fun parseString(): String {
            require(take('"')) { "Expected a quoted GLB JSON string." }
            val result = StringBuilder()
            while (index < input.length) {
                val char = input[index++]
                when {
                    char == '"' -> {
                        require(result.length <= GlbDeviceValidator.MAX_JSON_STRING_CHARS) { "GLB JSON string is too long." }
                        return result.toString()
                    }
                    char == '\\' -> {
                        require(index < input.length) { "Incomplete GLB JSON escape." }
                        when (val escaped = input[index++]) {
                            '"', '\\', '/' -> result.append(escaped)
                            'b' -> result.append('\b')
                            'f' -> result.append('\u000C')
                            'n' -> result.append('\n')
                            'r' -> result.append('\r')
                            't' -> result.append('\t')
                            'u' -> {
                                require(index + 4 <= input.length) { "Incomplete Unicode escape in GLB JSON." }
                                val code = input.substring(index, index + 4).toIntOrNull(16)
                                    ?: throw IllegalArgumentException("Invalid Unicode escape in GLB JSON.")
                                result.append(code.toChar())
                                index += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape in GLB JSON.")
                        }
                    }
                    char.code < 0x20 -> throw IllegalArgumentException("Control character in GLB JSON string.")
                    else -> result.append(char)
                }
                require(result.length <= GlbDeviceValidator.MAX_JSON_STRING_CHARS) { "GLB JSON string is too long." }
            }
            throw IllegalArgumentException("Unterminated GLB JSON string.")
        }

        private fun parseNumber(): BigDecimal {
            val start = index
            if (input[index] == '-') index++
            require(index < input.length) { "Invalid GLB JSON number." }
            if (input[index] == '0') {
                index++
            } else {
                require(input[index] in '1'..'9') { "Invalid GLB JSON number." }
                while (index < input.length && input[index] in '0'..'9') index++
            }
            if (index < input.length && input[index] == '.') {
                index++
                val fractionStart = index
                while (index < input.length && input[index] in '0'..'9') index++
                require(index > fractionStart) { "Invalid GLB JSON fraction." }
            }
            if (index < input.length && input[index] in "eE") {
                index++
                if (index < input.length && input[index] in "+-") index++
                val exponentStart = index
                while (index < input.length && input[index] in '0'..'9') index++
                require(index > exponentStart) { "Invalid GLB JSON exponent." }
            }
            require(index - start <= 128) { "GLB JSON number is too long." }
            return input.substring(start, index).toBigDecimalOrNull()
                ?: throw IllegalArgumentException("Invalid GLB JSON number.")
        }

        private fun <T> literal(text: String, value: T): T {
            require(input.startsWith(text, index)) { "Invalid GLB JSON literal." }
            index += text.length
            return value
        }

        private fun take(char: Char): Boolean {
            if (index >= input.length || input[index] != char) return false
            index++
            return true
        }

        private fun skipWhitespace() {
            while (index < input.length && input[index] in " \n\r\t") index++
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun Any?.asObject(label: String): Map<String, Any?> =
        this as? Map<String, Any?> ?: throw IllegalArgumentException("GLB $label must be an object.")

    private fun Map<String, Any?>.requiredObject(name: String): Map<String, Any?> = this[name].asObject(name)

    private fun Map<String, Any?>.requiredArray(name: String): List<Any?> =
        this[name] as? List<Any?> ?: throw IllegalArgumentException("GLB field '$name' must be an array.")

    private fun Map<String, Any?>.optionalArray(name: String): List<Any?>? {
        if (name !in this) return null
        return this[name] as? List<Any?> ?: throw IllegalArgumentException("GLB field '$name' must be an array.")
    }

    private fun Map<String, Any?>.requiredString(name: String): String =
        this[name] as? String ?: throw IllegalArgumentException("GLB field '$name' must be a string.")

    private fun Map<String, Any?>.requiredFloat(name: String): Float {
        val number = this[name] as? BigDecimal ?: throw IllegalArgumentException("GLB field '$name' must be a number.")
        return number.toFloat().also { require(it.isFinite()) { "GLB field '$name' must be finite." } }
    }

    private fun Map<String, Any?>.requiredInt(name: String): Int = this[name].asInt("field '$name'")

    private fun Map<String, Any?>.optionalInt(name: String): Int? {
        if (name !in this) return null
        return this[name].asInt("field '$name'")
    }

    private fun Map<String, Any?>.optionalBoolean(name: String): Boolean? {
        if (name !in this) return null
        return this[name] as? Boolean ?: throw IllegalArgumentException("GLB field '$name' must be a boolean.")
    }

    private fun Any?.asInt(label: String): Int {
        val number = this as? BigDecimal ?: throw IllegalArgumentException("GLB $label must be an integer.")
        val result = runCatching { number.intValueExact() }.getOrNull()
            ?: throw IllegalArgumentException("GLB $label is outside the supported integer range.")
        return result
    }

    private fun Any?.asFloatArray(label: String, expectedSize: Int): FloatArray {
        val values = this as? List<*> ?: throw IllegalArgumentException("GLB $label must be an array.")
        require(values.size == expectedSize) { "GLB $label must contain $expectedSize numbers." }
        return values.map { value ->
            val number = value as? BigDecimal ?: throw IllegalArgumentException("GLB $label must contain numbers.")
            number.toFloat().also { require(it.isFinite()) { "GLB $label values must be finite." } }
        }.toFloatArray()
    }
}
