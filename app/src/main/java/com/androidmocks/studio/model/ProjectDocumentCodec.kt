package com.androidmocks.studio.model

import com.androidmocks.studio.device.DeviceLibrary
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.util.UUID

class UnsupportedProjectVersionException(val version: Long) :
    IllegalArgumentException("This project uses a newer schema version ($version).")

/** Small strict JSON codec kept in the pure Kotlin/JVM domain layer; no Android JSON APIs required. */
object ProjectDocumentCodec {
    fun encode(document: ProjectDocument): String {
        val frames = document.timeline.keyframes.joinToString(",") { frame ->
            "{\"timeUs\":${frame.timeUs},\"camera\":${cameraJson(frame.camera)}}"
        }
        return buildString {
            append("{\"schemaVersion\":${ProjectDocument.SCHEMA_VERSION},")
            append("\"projectId\":${quote(document.projectId)},\"title\":${quote(document.title)},")
            append("\"deviceId\":${quote(document.deviceId)},")
            append("\"camera\":${cameraJson(document.camera)},\"settings\":${settingsJson(document.settings)},")
            append("\"exportFrame\":${quote(document.exportFrame.name)},")
            append("\"timeline\":{\"durationUs\":${CameraTimeline.MAX_DURATION_US},\"keyframes\":[${frames}]},")
            append("\"playheadUs\":${document.playheadUs},\"motionEnabled\":${document.motionEnabled},")
            append("\"mediaSha256\":${document.mediaSha256?.let(::quote) ?: "null"},")
            append("\"videoSha256\":${document.videoSha256?.let(::quote) ?: "null"},")
            append("\"videoTrim\":${document.videoTrim?.let(::videoTrimJson) ?: "null"}}")
        }
    }

    private fun videoTrimJson(trim: VideoTrimTimeline): String =
        "{\"sourceDurationUs\":${trim.sourceDurationUs},\"startUs\":${trim.startUs}," +
            "\"endUs\":${trim.endUs},\"exportFps\":${trim.exportFps}}"

    fun decode(json: String): ProjectDocument {
        val root = JsonParser(json).parse().asObject("project")
        val schemaVersion = root.requiredLong("schemaVersion")
        require(schemaVersion >= 0L) { "Project schema version must be nonnegative." }
        return when (schemaVersion) {
            0L -> migrateVersionZero(root, json)
            1L -> decodeStructured(root, deviceId = null, exportFrame = null, video = false)
            2L -> decodeStructured(root, deviceId = root.requiredString("deviceId"), exportFrame = readExportFrame(root.requiredString("exportFrame")), video = false)
            ProjectDocument.SCHEMA_VERSION.toLong() -> decodeStructured(
                root,
                deviceId = root.requiredString("deviceId"),
                exportFrame = readExportFrame(root.requiredString("exportFrame")),
                video = true,
            )
            else -> throw UnsupportedProjectVersionException(schemaVersion)
        }
    }

    private fun readVideoFields(root: Map<String, Any?>): Pair<String?, VideoTrimTimeline?> {
        val hash = root["videoSha256"]?.let { value ->
            when (value) {
                null -> null
                is String -> value
                else -> throw IllegalArgumentException("Project recording hash must be a string or null.")
            }
        }
        val trim = when (val value = root["videoTrim"]) {
            null -> null
            is Map<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                val trimRoot = value as Map<String, Any?>
                VideoTrimTimeline(
                    sourceDurationUs = trimRoot.requiredLong("sourceDurationUs"),
                    startUs = trimRoot.requiredLong("startUs"),
                    endUs = trimRoot.requiredLong("endUs"),
                    exportFps = trimRoot.requiredLong("exportFps").toInt(),
                )
            }
            else -> throw IllegalArgumentException("Project recording trim must be an object or null.")
        }
        return hash to trim
    }

    private fun decodeStructured(
        root: Map<String, Any?>,
        deviceId: String?,
        exportFrame: ExportFrame?,
        video: Boolean,
    ): ProjectDocument {
        val projectId = root.requiredString("projectId")
        val title = root.requiredString("title")
        val camera = readCamera(root.requiredObject("camera"))
        val settings = readSettings(root.requiredObject("settings"))
        val timelineObject = root.requiredObject("timeline")
        require(timelineObject.requiredLong("durationUs") == CameraTimeline.MAX_DURATION_US) {
            "Unsupported timeline duration."
        }
        val frames = timelineObject.requiredArray("keyframes").map { value ->
            val frame = value.asObject("keyframe")
            CameraKeyframe(frame.requiredLong("timeUs"), readCamera(frame.requiredObject("camera")))
        }
        val timeline = CameraTimeline.of(frames)
        require("mediaSha256" in root) { "Project field 'mediaSha256' is required." }
        val mediaHash = root["mediaSha256"].let { value ->
            when (value) {
                null -> null
                is String -> value
                else -> throw IllegalArgumentException("Project media hash must be a string or null.")
            }
        }
        val (videoHash, videoTrim) = if (video) readVideoFields(root) else null to null
        return ProjectDocument(
            projectId = projectId,
            title = title,
            deviceId = deviceId ?: DeviceLibrary.DEFAULT_DEVICE_ID,
            camera = camera,
            settings = settings,
            exportFrame = exportFrame ?: ExportFrame.PORTRAIT_9_16,
            timeline = timeline,
            playheadUs = root.requiredLong("playheadUs"),
            motionEnabled = root.requiredBoolean("motionEnabled"),
            mediaSha256 = mediaHash,
            videoSha256 = videoHash,
            videoTrim = videoTrim,
        )
    }

    private fun migrateVersionZero(root: Map<String, Any?>, source: String): ProjectDocument {
        val id = when (val value = root["projectId"]) {
            null -> UUID.nameUUIDFromBytes(source.toByteArray(StandardCharsets.UTF_8)).toString()
            is String -> value
            else -> throw IllegalArgumentException("Project field 'projectId' must be a string.")
        }
        val title = when (val value = root["title"]) {
            null -> ProjectDocument.DEFAULT_TITLE
            is String -> value
            else -> throw IllegalArgumentException("Project field 'title' must be a string.")
        }
        val camera = root["camera"]?.let { readCamera(it.asObject("camera")) } ?: CameraState.DEFAULT
        val settings = root["settings"]?.let { readSettings(it.asObject("settings"), defaultsForMissingValues = true) }
            ?: StudioSettings.DEFAULT
        val hash = when (val value = root["mediaSha256"]) {
            null -> null
            is String -> value
            else -> throw IllegalArgumentException("Project media hash must be a string or null.")
        }
        return ProjectDocument(
            projectId = id,
            title = title,
            camera = camera,
            settings = settings,
            mediaSha256 = hash,
        )
    }

    private fun cameraJson(camera: CameraState): String =
        "{\"yawDegrees\":${camera.yawDegrees},\"pitchDegrees\":${camera.pitchDegrees},\"distance\":${camera.distance}}"

    private fun settingsJson(settings: StudioSettings): String = buildString {
        append("{\"background\":${quote(settings.background.name)},")
        append("\"lightIntensity\":${settings.lightIntensity},\"lightAzimuthDegrees\":${settings.lightAzimuthDegrees},")
        append("\"lightElevationDegrees\":${settings.lightElevationDegrees},")
        append("\"focusDistanceMeters\":${settings.focusDistanceMeters},\"blurAmount\":${settings.blurAmount},")
        append("\"blurRange\":${settings.blurRange}}")
    }

    private fun readCamera(value: Map<String, Any?>): CameraState = CameraState(
        yawDegrees = value.requiredFloat("yawDegrees"),
        pitchDegrees = value.requiredFloat("pitchDegrees"),
        distance = value.requiredFloat("distance"),
    )

    private fun readExportFrame(value: String): ExportFrame =
        runCatching { ExportFrame.valueOf(value) }
            .getOrElse { throw IllegalArgumentException("Unknown export frame.", it) }

    private fun readSettings(value: Map<String, Any?>, defaultsForMissingValues: Boolean = false): StudioSettings {
        fun float(name: String, default: Float): Float =
            if (defaultsForMissingValues && name !in value) default else value.requiredFloat(name)
        val background = if (defaultsForMissingValues && "background" !in value) {
            BackgroundPreset.GRAPHITE
        } else {
            runCatching { BackgroundPreset.valueOf(value.requiredString("background")) }
                .getOrElse { throw IllegalArgumentException("Unknown background preset.", it) }
        }
        return StudioSettings(
            background = background,
            lightIntensity = float("lightIntensity", StudioSettings.DEFAULT_LIGHT_INTENSITY),
            lightAzimuthDegrees = float("lightAzimuthDegrees", StudioSettings.DEFAULT_LIGHT_AZIMUTH_DEGREES),
            lightElevationDegrees = float("lightElevationDegrees", StudioSettings.DEFAULT_LIGHT_ELEVATION_DEGREES),
            focusDistanceMeters = float("focusDistanceMeters", StudioSettings.DEFAULT_FOCUS_DISTANCE_METERS),
            blurAmount = float("blurAmount", StudioSettings.DEFAULT_BLUR_AMOUNT),
            // Additive field: documents written before blurRange existed keep decoding with the
            // historical ramp unchanged.
            blurRange = if ("blurRange" in value) {
                value.requiredFloat("blurRange")
            } else {
                StudioSettings.DEFAULT_BLUR_RANGE
            },
        )
    }

    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach { char ->
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (char.code < 0x20) append("\\u%04x".format(char.code)) else append(char)
            }
        }
        append('"')
    }

    private fun Map<String, Any?>.requiredString(name: String): String =
        this[name] as? String ?: throw IllegalArgumentException("Project field '$name' must be a string.")

    private fun Map<String, Any?>.requiredBoolean(name: String): Boolean =
        this[name] as? Boolean ?: throw IllegalArgumentException("Project field '$name' must be a boolean.")

    private fun Map<String, Any?>.requiredLong(name: String): Long =
        (this[name] as? BigDecimal)?.let { runCatching { it.longValueExact() }.getOrNull() }
            ?: throw IllegalArgumentException("Project field '$name' must be an integer.")

    private fun Map<String, Any?>.requiredFloat(name: String): Float {
        val number = this[name] as? BigDecimal
            ?: throw IllegalArgumentException("Project field '$name' must be a number.")
        val result = number.toFloat()
        require(result.isFinite()) { "Project field '$name' must be finite." }
        return result
    }

    private fun Map<String, Any?>.requiredObject(name: String): Map<String, Any?> =
        this[name].asObject(name)

    private fun Map<String, Any?>.requiredArray(name: String): List<Any?> =
        this[name] as? List<Any?> ?: throw IllegalArgumentException("Project field '$name' must be an array.")

    private fun Any?.asObject(label: String): Map<String, Any?> =
        this as? Map<String, Any?> ?: throw IllegalArgumentException("Project $label must be an object.")

    private class JsonParser(private val input: String) {
        private var index = 0

        private companion object {
            const val MAX_JSON_DEPTH = 32
        }

        fun parse(): Any? {
            val value = parseValue(0)
            skipWhitespace()
            require(index == input.length) { "Unexpected content after project JSON." }
            return value
        }

        private fun parseValue(depth: Int): Any? {
            require(depth <= MAX_JSON_DEPTH) { "Project JSON is nested too deeply." }
            skipWhitespace()
            require(index < input.length) { "Unexpected end of project JSON." }
            return when (input[index]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> parseString()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Invalid project JSON value at character $index.")
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?> {
            index++
            skipWhitespace()
            val result = linkedMapOf<String, Any?>()
            if (take('}')) return result
            while (true) {
                skipWhitespace()
                require(index < input.length && input[index] == '"') { "Project JSON object keys must be strings." }
                val key = parseString()
                require(key !in result) { "Duplicate project JSON field '$key'." }
                skipWhitespace()
                require(take(':')) { "Expected ':' in project JSON object." }
                result[key] = parseValue(depth)
                skipWhitespace()
                if (take('}')) return result
                require(take(',')) { "Expected ',' in project JSON object." }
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
                require(take(',')) { "Expected ',' in project JSON array." }
            }
        }

        private fun parseString(): String {
            require(take('"')) { "Expected a quoted project JSON string." }
            val result = StringBuilder()
            while (index < input.length) {
                val char = input[index++]
                when {
                    char == '"' -> return result.toString()
                    char == '\\' -> {
                        require(index < input.length) { "Incomplete project JSON escape." }
                        when (val escaped = input[index++]) {
                            '"', '\\', '/' -> result.append(escaped)
                            'b' -> result.append('\b')
                            'f' -> result.append('\u000C')
                            'n' -> result.append('\n')
                            'r' -> result.append('\r')
                            't' -> result.append('\t')
                            'u' -> {
                                require(index + 4 <= input.length) { "Incomplete Unicode escape in project JSON." }
                                val code = input.substring(index, index + 4).toIntOrNull(16)
                                    ?: throw IllegalArgumentException("Invalid Unicode escape in project JSON.")
                                result.append(code.toChar())
                                index += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape in project JSON.")
                        }
                    }
                    char.code < 0x20 -> throw IllegalArgumentException("Control character in project JSON string.")
                    else -> result.append(char)
                }
            }
            throw IllegalArgumentException("Unterminated project JSON string.")
        }

        private fun parseNumber(): BigDecimal {
            val start = index
            if (input[index] == '-') index++
            require(index < input.length) { "Invalid project JSON number." }
            if (input[index] == '0') {
                index++
            } else {
                require(input[index] in '1'..'9') { "Invalid project JSON number." }
                while (index < input.length && input[index].isDigit()) index++
            }
            if (index < input.length && input[index] == '.') {
                index++
                val fractionStart = index
                while (index < input.length && input[index].isDigit()) index++
                require(index > fractionStart) { "Invalid project JSON fraction." }
            }
            if (index < input.length && input[index] in "eE") {
                index++
                if (index < input.length && input[index] in "+-") index++
                val exponentStart = index
                while (index < input.length && input[index].isDigit()) index++
                require(index > exponentStart) { "Invalid project JSON exponent." }
            }
            return input.substring(start, index).toBigDecimalOrNull()
                ?: throw IllegalArgumentException("Invalid project JSON number.")
        }

        private fun <T> literal(text: String, value: T): T {
            require(input.startsWith(text, index)) { "Invalid project JSON literal." }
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
}
