package com.androidmocks.app

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/** Moves only complete images into the FileProvider root. The staging directory is not shared. */
internal class StillShareCache(private val root: File) {
    private fun directory(name: String, create: Boolean): File? {
        val dir = File(root.canonicalFile, name)
        if (!Files.exists(dir.toPath(), NOFOLLOW_LINKS) && !create) return null
        if (!dir.isDirectory && create && !dir.mkdir()) throw IOException("Cannot prepare sharing cache")
        if (!Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)) throw IOException("Invalid sharing cache")
        return dir
    }

    private fun files(dir: File, accepts: (String) -> Boolean): List<File> =
        (dir.listFiles() ?: throw IOException("Cannot list sharing cache")).filter {
            accepts(it.name) && Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS)
        }

    @Synchronized fun prune(now: Long) {
        require(now >= 0)
        for ((name, recognizes) in listOf(
            READY_DIR to ::isSharedFile,
            STAGING_DIR to { n: String -> n.startsWith("write-") && n.endsWith(".part") },
        )) {
            val dir = directory(name, create = false) ?: continue
            for (file in files(dir, recognizes)) {
                val written = file.lastModified()
                // Treat clock rollback as expired rather than holding a copy indefinitely.
                if (!isFresh(written, now)) file.delete()
            }
        }
    }

    @Synchronized fun stage(format: StillFormat, bytes: ByteArray, now: Long): File {
        require(now >= 0 && bytes.isNotEmpty() && bytes.size <= MAX_FILE_BYTES)
        prune(now)
        val ready = requireNotNull(directory(READY_DIR, create = true))
        val active = files(ready, ::isSharedFile)
        if (active.size >= MAX_FILES || active.sumOf { it.length() } + bytes.size > MAX_TOTAL_BYTES) {
            // Do not invalidate a recent recipient's URI to make room for another request.
            throw IOException("Sharing cache is full")
        }
        val staging = requireNotNull(directory(STAGING_DIR, create = true))
        val temp = Files.createTempFile(staging.toPath(), "write-", ".part").toFile()
        val token = UUID.randomUUID().toString().replace("-", "")
        val complete = File(ready, "AndroidMocks-$token.${format.extension}")
        try {
            temp.outputStream().buffered().use { it.write(bytes) }
            if (!temp.setLastModified(now) || complete.exists()) throw IOException("Cannot publish sharing copy")
            Files.move(temp.toPath(), complete.toPath(), ATOMIC_MOVE)
            return complete
        } finally {
            temp.delete()
        }
    }

    /** A single metadata/read eligibility rule for the chooser and provider. */
    fun lookup(name: String,now: Long): StillShareFile? {
        if (!isSharedFile(name)) return null
        val ready=try { directory(READY_DIR,create=false) } catch (_: IOException) { null } ?: return null
        return readableFile(File(ready,name),now)
    }

    @Synchronized fun discard(file: File) {
        val dir = directory(READY_DIR, create = false) ?: return
        if (file.absoluteFile.parentFile == dir && isSharedFile(file.name) &&
            Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) {
            file.delete()
        }
    }

    companion object {
        const val READY_DIR = "outgoing-stills"
        const val STAGING_DIR = "still-share-staging"
        const val TTL_MS = 15 * 60_000L
        const val MAX_FILES = 8
        const val MAX_FILE_BYTES = 20 * 1024 * 1024
        const val MAX_TOTAL_BYTES = 64L * 1024 * 1024
        private val SHARED_NAME = Regex("AndroidMocks-[a-f0-9]{32}\\.(png|jpg)")
        fun isSharedFile(name: String): Boolean = SHARED_NAME.matches(name)
        fun isFresh(written: Long, now: Long): Boolean = written >= 0 && now >= written && now - written < TTL_MS

        fun readableFile(file: File,now: Long): StillShareFile? {
            val parent=file.absoluteFile.parentFile ?: return null
            if (parent.name!=READY_DIR || !isSharedFile(file.name) || !Files.isDirectory(parent.toPath(),NOFOLLOW_LINKS)) return null
            val attrs=try { Files.readAttributes(file.toPath(),BasicFileAttributes::class.java,NOFOLLOW_LINKS) }
                catch (_: IOException) { return null }
            if (!attrs.isRegularFile || attrs.size() !in 1L..MAX_FILE_BYTES.toLong() ||
                !isFresh(attrs.lastModifiedTime().toMillis(),now)) return null
            val format=if (file.extension==StillFormat.PNG.extension) StillFormat.PNG else StillFormat.JPEG
            return StillShareFile(file,format,attrs.size())
        }
    }
}

internal data class StillShareFile(val file: File,val format: StillFormat,val bytes: Long)

/** A retained reference to an immutable file. The discard callback never retains an Activity. */
internal class PreparedStillShare(
    val file: File,
    val format: StillFormat,
    val preparedAt: Long,
    private val expectedBytes: Long = file.length(),
    private val onDiscard: (File) -> Unit,
) {
    fun availableAt(now: Long): Boolean = StillShareCache.isFresh(preparedAt, now)
    fun readyForChooser(now: Long): Boolean = availableAt(now) &&
        StillShareCache.readableFile(file,now)?.let { it.bytes==expectedBytes && it.format==format }==true
    fun discard() = onDiscard(file)
}
