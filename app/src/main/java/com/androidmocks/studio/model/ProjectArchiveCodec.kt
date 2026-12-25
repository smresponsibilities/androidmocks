package com.androidmocks.studio.model

import com.androidmocks.studio.util.StrictJsonParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Portable `.androidmocks` project archive (a bounded ZIP). Encode/decode are pure JVM and
 * synchronous; run them on an IO worker. Decode rejects absolute paths, `..` segments, duplicate or
 * unknown entries, oversized or truncated content, and any entry whose SHA-256 or size does not
 * match the archive manifest, so a hostile archive cannot escape the expected files or exhaust
 * memory.
 */
object ProjectArchiveCodec {
    const val ARCHIVE_SCHEMA_VERSION = 1
    const val PROJECT_ENTRY = "project.json"
    const val MANIFEST_ENTRY = "manifest.json"
    const val MAX_ENTRIES = 8
    const val MAX_PROJECT_BYTES = 256 * 1024
    const val MAX_MEDIA_BYTES = 32 * 1024 * 1024
    const val MAX_MANIFEST_BYTES = 64 * 1024
    const val MAX_TOTAL_BYTES = 64L * 1024L * 1024L

    /** One decoded archive: the project JSON document and optional screenshot PNG bytes. */
    class Decoded(val projectJson: String, val mediaBytes: ByteArray?)

    /** Raw inputs for encoding an archive: the stored project JSON and optional screenshot PNG. */
    data class Inputs(val projectJson: String, val mediaBytes: ByteArray?)

    data class ManifestEntry(val path: String, val sha256: String, val size: Long)

    fun encode(projectJson: String, mediaBytes: ByteArray?): ByteArray {
        val projectBytes = projectJson.toByteArray(StandardCharsets.UTF_8)
        require(projectBytes.size in 1..MAX_PROJECT_BYTES) {
            "Project data exceeds the ${MAX_PROJECT_BYTES / 1024} KiB archive limit or is empty."
        }
        val media = mediaBytes?.also {
            require(it.isNotEmpty() && it.size <= MAX_MEDIA_BYTES) {
                "Screenshot data exceeds the 32 MiB archive limit or is empty."
            }
        }
        val entries = buildList {
            add(ManifestEntry(PROJECT_ENTRY, sha256(projectBytes), projectBytes.size.toLong()))
            media?.let { add(ManifestEntry(mediaEntryName(sha256(it)), sha256(it), it.size.toLong())) }
        }
        val manifest = manifestJson(entries)
        val manifestBytes = manifest.toByteArray(StandardCharsets.UTF_8)
        val output = ByteArrayOutputStream(projectBytes.size + (media?.size ?: 0) + manifestBytes.size + 1024)
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(PROJECT_ENTRY))
            zip.write(projectBytes)
            zip.closeEntry()
            media?.let { bytes ->
                zip.putNextEntry(ZipEntry(mediaEntryName(sha256(bytes))))
                zip.write(bytes)
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zip.write(manifestBytes)
            zip.closeEntry()
        }
        val archive = output.toByteArray()
        require(archive.size <= MAX_TOTAL_BYTES) { "Archive exceeds the 64 MiB limit." }
        return archive
    }

    fun decode(bytes: ByteArray): Decoded {
        require(bytes.isNotEmpty() && bytes.size <= MAX_TOTAL_BYTES) {
            "Archive exceeds the 64 MiB limit or is empty."
        }
        val contents = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                require(name !in contents) { "Archive contains duplicate entry '$name'." }
                requireSafeEntryName(name)
                val limit = contentLimit(name)
                contents[name] = readBounded(zip, limit, "${labelFor(name)} exceeds the archive limit.")
                zip.closeEntry()
            }
        }
        require(contents.size <= MAX_ENTRIES) { "Archive contains too many entries." }
        val manifestBytes = contents[MANIFEST_ENTRY]
            ?: throw IllegalArgumentException("Archive is missing its manifest.json.")
        require(manifestBytes.size <= MAX_MANIFEST_BYTES) { "Archive manifest is oversized." }
        val manifest = ManifestParser(String(manifestBytes, StandardCharsets.UTF_8)).parse()
        checkDeclaredEntries(manifest)

        val projectBytes = contents[PROJECT_ENTRY]
            ?: throw IllegalArgumentException("Archive is missing its project.json.")
        verifyManifest(manifest, contents)

        val mediaEntry = manifest.filter { it.path != PROJECT_ENTRY }
        require(mediaEntry.size <= 1) { "Archive declares more than one media entry." }
        val mediaBytes = if (mediaEntry.isEmpty()) {
            null
        } else {
            val entry = mediaEntry.single()
            require(entry.path.startsWith(MEDIA_PREFIX)) { "Archive media entry has an unexpected path." }
            contents[entry.path] ?: throw IllegalArgumentException("Archive media entry is missing its content.")
        }
        return Decoded(String(projectBytes, StandardCharsets.UTF_8), mediaBytes)
    }

    private fun verifyManifest(entries: List<ManifestEntry>, contents: Map<String, ByteArray>) {
        val declared = entries.map { it.path }.toSet()
        val present = contents.keys - MANIFEST_ENTRY
        require(declared == present) { "Archive entries do not match its manifest." }
        entries.forEach { entry ->
            val content = contents.getValue(entry.path)
            require(content.size.toLong() == entry.size) {
                "Archive entry '${entry.path}' does not match its manifest size."
            }
            require(sha256(content) == entry.sha256) {
                "Archive entry '${entry.path}' does not match its manifest SHA-256."
            }
        }
    }

    private fun checkDeclaredEntries(entries: List<ManifestEntry>) {
        require(entries.map { it.path }.distinct().size == entries.size) {
            "Archive manifest declares duplicate entries."
        }
        require(entries.isNotEmpty()) { "Archive manifest declares no entries." }
        require(entries.all { entry ->
            entry.path == PROJECT_ENTRY || (entry.path.startsWith(MEDIA_PREFIX) &&
                entry.path.endsWith(".png") &&
                entry.path.removePrefix(MEDIA_PREFIX).removeSuffix(".png").matches(Regex("[0-9a-f]{64}")) &&
                entry.sha256.matches(Regex("[0-9a-f]{64}")) &&
                entry.size in 1..MAX_MEDIA_BYTES)
        }) { "Archive manifest is malformed." }
    }

    private fun requireSafeEntryName(name: String) {
        require(!name.startsWith("/") && !name.contains('\\') && !name.contains(":")) {
            "Archive entry '$name' has an unsafe path."
        }
        require(!name.endsWith("/")) { "Archive directory entries are not supported." }
        name.split('/').forEach { segment ->
            require(segment !in setOf("..", ".")) { "Archive entry '$name' has an unsafe path." }
            require(segment.matches(Regex("[A-Za-z0-9._-]+"))) { "Archive entry '$name' has an unsafe path." }
        }
    }

    private fun contentLimit(name: String): Int = when {
        name == MANIFEST_ENTRY -> MAX_MANIFEST_BYTES
        name == PROJECT_ENTRY -> MAX_PROJECT_BYTES
        name.startsWith(MEDIA_PREFIX) -> MAX_MEDIA_BYTES
        else -> throw IllegalArgumentException("Archive contains an unexpected entry '$name'.")
    }

    private fun labelFor(name: String): String = when (name) {
        MANIFEST_ENTRY -> "Archive manifest"
        PROJECT_ENTRY -> "Archive project data"
        else -> "Archive media"
    }

    private fun mediaEntryName(hash: String): String = "$MEDIA_PREFIX$hash.png"

    private fun manifestJson(entries: List<ManifestEntry>): String =
        buildString {
            append("{\"schemaVersion\":$ARCHIVE_SCHEMA_VERSION,\"entries\":[")
            entries.forEachIndexed { index, entry ->
                if (index > 0) append(',')
                append("{\"path\":${quote(entry.path)},\"sha256\":${quote(entry.sha256)},\"size\":${entry.size}}")
            }
            append("]}")
        }

    private fun quote(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }

    private fun readBounded(source: java.io.InputStream, limit: Int, message: String): ByteArray {
        var data = ByteArray(8192)
        var size = 0
        while (true) {
            if (size > limit) throw IllegalArgumentException(message)
            if (size == data.size) {
                data = data.copyOf(minOf(limit + 1, maxOf(data.size * 2, data.size + 8192)))
            }
            val count = source.read(data, size, data.size - size)
            if (count < 0) return data.copyOf(size)
            size += count
        }
    }

    private const val MEDIA_PREFIX = "media/"

    private class ManifestParser(input: String) {
        private val root = StrictJsonParser(input, "Archive manifest JSON", 8, 1_000, 4_096).parse()
            .asObject("archive manifest")

        fun parse(): List<ManifestEntry> {
            val schemaVersion = root.requiredLong("schemaVersion")
            require(schemaVersion == ARCHIVE_SCHEMA_VERSION.toLong()) {
                "Unsupported archive manifest schema version."
            }
            return root.requiredArray("entries").map { value ->
                val entry = value.asObject("archive manifest entry")
                ManifestEntry(
                    path = entry.requiredString("path"),
                    sha256 = entry.requiredString("sha256"),
                    size = entry.requiredLong("size"),
                )
            }
        }

        private fun Map<String, Any?>.requiredString(name: String): String =
            this[name] as? String ?: throw IllegalArgumentException("Archive manifest field '$name' must be a string.")

        private fun Map<String, Any?>.requiredLong(name: String): Long =
            (this[name] as? java.math.BigDecimal)?.let { runCatching { it.longValueExact() }.getOrNull() }
                ?: throw IllegalArgumentException("Archive manifest field '$name' must be an integer.")

        private fun Map<String, Any?>.requiredArray(name: String): List<Any?> =
            this[name] as? List<Any?> ?: throw IllegalArgumentException("Archive manifest field '$name' must be an array.")

        private fun Any?.asObject(label: String): Map<String, Any?> =
            this as? Map<String, Any?> ?: throw IllegalArgumentException("Archive $label must be an object.")
    }
}
