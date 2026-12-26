package com.androidmocks.app

import java.io.File
import java.io.IOException
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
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
            SEALS_DIR to { n: String -> n.endsWith(SEAL_SUFFIX) && isSharedFile(n.removeSuffix(SEAL_SUFFIX)) },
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
        val seals = requireNotNull(directory(SEALS_DIR, create = true))
        val token = UUID.randomUUID().toString().replace("-", "")
        val complete = File(ready, "AndroidMocks-$token.${format.extension}")
        val receipt = File(seals,complete.name+SEAL_SUFFIX)
        val seal = StillShareSeal(now,bytes.size.toLong(),StillShareSeal.digest(bytes))
        val temp = Files.createTempFile(staging.toPath(), "write-", ".part").toFile()
        var stagedSeal: File?=null
        var movedImage=false
        var movedReceipt=false
        var committed=false
        try {
            if (Files.exists(complete.toPath(),NOFOLLOW_LINKS) || Files.exists(receipt.toPath(),NOFOLLOW_LINKS)) {
                throw IOException("Existing sharing identity")
            }
            sync(temp,bytes)
            if (!temp.setLastModified(now)) throw IOException("Cannot prepare sharing copy")
            stagedSeal=Files.createTempFile(staging.toPath(),"write-",".part").toFile()
            sync(stagedSeal,seal.encode())
            if (!stagedSeal.setLastModified(now)) throw IOException("Cannot publish sharing receipt")
            Files.move(temp.toPath(),complete.toPath(),ATOMIC_MOVE)
            movedImage=true
            Files.move(stagedSeal.toPath(),receipt.toPath(),ATOMIC_MOVE)
            movedReceipt=true
            if (lookup(complete.name,now)==null) throw IOException("Cannot verify sharing copy")
            committed=true
            return complete
        } finally {
            if(!committed) {
                if(movedReceipt) receipt.delete()
                if(movedImage) complete.delete()
            }
            stagedSeal?.delete()
            temp.delete()
        }
    }

    private fun sync(file:File,bytes:ByteArray) {
        FileOutputStream(file).use { output ->
            output.write(bytes)
            output.fd.sync()
        }
    }

    /** Full verification for a private path; the Android provider instead
     * verifies the very descriptor it hands off. */
    fun lookup(name: String,now: Long): StillShareFile? {
        val candidate=metadata(name,now) ?: return null
        val same=try {
            Files.newInputStream(candidate.data.file.toPath(),READ,NOFOLLOW_LINKS).use(candidate.seal::confirms)
        } catch (_: IOException) { false }
        return candidate.data.takeIf { same }
    }

    /** The small receipt is in a private sibling folder, not the provider root. */
    fun metadata(name: String,now: Long): StillShareCandidate? {
        if (!isSharedFile(name)) return null
        val ready=try { directory(READY_DIR,create=false) } catch (_: IOException) { null } ?: return null
        val seals=try { directory(SEALS_DIR,create=false) } catch (_: IOException) { null } ?: return null
        val item=readableFile(File(ready,name),now) ?: return null
        val seal=StillShareSeal.read(File(seals,name+SEAL_SUFFIX)) ?: return null
        if(seal.bytes!=item.bytes || !isFresh(seal.writtenAt,now)) return null
        return StillShareCandidate(item,seal)
    }

    @Synchronized fun discard(file: File) {
        val dir = directory(READY_DIR, create = false) ?: return
        if (file.absoluteFile.parentFile!=dir || !isSharedFile(file.name)) return
        if (Files.isRegularFile(file.toPath(),NOFOLLOW_LINKS)) file.delete()
        val receipts=directory(SEALS_DIR,create=false) ?: return
        val receipt=File(receipts,file.name+SEAL_SUFFIX)
        if (Files.isRegularFile(receipt.toPath(),NOFOLLOW_LINKS)) receipt.delete()
    }

    companion object {
        const val READY_DIR = "outgoing-stills"
        const val STAGING_DIR = "still-share-staging"
        const val SEALS_DIR = "still-share-receipts"
        private const val SEAL_SUFFIX = ".seal"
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

internal data class StillShareCandidate(val data: StillShareFile,val seal: StillShareSeal)

internal data class StillShareSeal(val writtenAt: Long,val bytes: Long,private val sha: String) {
    fun encode(): ByteArray = "1\n$writtenAt\n$bytes\n$sha\n".toByteArray(Charsets.US_ASCII)

    fun confirms(input: InputStream): Boolean {
        val digest=MessageDigest.getInstance("SHA-256")
        val buffer=ByteArray(minOf(64*1024L,bytes).toInt())
        var remaining=bytes
        while (remaining>0) {
            if (Thread.currentThread().isInterrupted) return false
            val n=input.read(buffer,0,minOf(buffer.size.toLong(),remaining).toInt())
            if(n<=0) return false
            digest.update(buffer,0,n)
            remaining-=n
        }
        return !Thread.currentThread().isInterrupted && input.read()==-1 && hex(digest.digest())==sha
    }

    companion object {
        private const val MAX_SEAL=128
        private val HEX=Regex("[a-f0-9]{64}")

        fun digest(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

        fun read(file: File): StillShareSeal? = try {
            if (!Files.isRegularFile(file.toPath(),NOFOLLOW_LINKS)) null
            else Files.newInputStream(file.toPath(),READ,NOFOLLOW_LINKS).use { input ->
                val result=ByteArray(MAX_SEAL+1)
                var size=0
                while (size<result.size) {
                    val n=input.read(result,size,result.size-size)
                    if(n<0) break
                    if(n==0) return@use null
                    size+=n
                }
                if(size>MAX_SEAL) return@use null
                val fields=String(result,0,size,Charsets.US_ASCII).split('\n')
                if(fields.size!=5 || fields[0]!="1" || fields[4].isNotEmpty()) return@use null
                val at=fields[1].toLongOrNull()?.takeIf { it>=0 } ?: return@use null
                val bytes=fields[2].toLongOrNull()?.takeIf { it in 1L..StillShareCache.MAX_FILE_BYTES } ?: return@use null
                val sha=fields[3].takeIf(HEX::matches) ?: return@use null
                StillShareSeal(at,bytes,sha)
            }
        } catch (_: IOException) { null }
    }
}

/** A retained reference to an immutable file. The discard callback never retains an Activity. */
internal class PreparedStillShare(
    val file: File,
    val format: StillFormat,
    val preparedAt: Long,
    private val expectedBytes: Long = file.length(),
    private val onDiscard: (File) -> Unit,
) {
    fun availableAt(now: Long): Boolean = StillShareCache.isFresh(preparedAt, now)
    fun readyForChooser(now: Long): Boolean {
        if (!availableAt(now)) return false
        val root=file.absoluteFile.parentFile?.parentFile ?: return false
        val candidate=StillShareCache(root).metadata(file.name,now) ?: return false
        return candidate.data.file==file.absoluteFile && candidate.data.bytes==expectedBytes &&
            candidate.data.format==format && candidate.seal.writtenAt==preparedAt
    }
    fun discard() = onDiscard(file)
}
