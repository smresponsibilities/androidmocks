package com.androidmocks.app

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Private storage only. All calls must run off the Android UI thread.
 * One application-scoped instance serializes imports, saves, deletes and collection. */
internal class ProjectStorage<T>(private val root: File, private val codec: Codec<T>) {
    interface Codec<T> {
        fun encode(value: T): ByteArray
        fun decode(bytes: ByteArray): T
        fun id(value: T): String
        fun revision(value: T): Long
        fun media(value: T): Set<String>
        /** Must compare the whole stored identity, not only its digest. Strict unless a codec opts in. */
        fun retainsSameMedia(previous: T, next: T, hash: String): Boolean = false
        /** A new failed edit can only journal an exact, bounded app-owned payload. */
        fun recoveryMediaLength(value:T,hash:String):Long? = null
        /** Archive both old generations before an explicit, durable schema transition. */
        fun archivesPreviousGeneration(previous:T,next:T):Boolean = false
        /** A renderer/editor with only the older shape must not erase new data. */
        fun allowsReplacement(previous:T,next:T):Boolean = true
    }
    class FutureSchema(val version: Int): IOException("Unsupported project schema: $version")
    class OriginalMediaMismatch: IOException("Image does not match the stored original")
    sealed interface Loaded<out T> {
        data class Found<T>(val value: T, val recovered: Boolean): Loaded<T>
        data object Missing: Loaded<Nothing>
        data class Unsupported(val version: Int): Loaded<Nothing>
        data class Corrupt(val reason: String): Loaded<Nothing>
    }
    data class RecoveryDraft<T>(val value:T,val mediaAvailable:Boolean)
    data class Imported(val hash: String, val bytes: Long, val lease: AutoCloseable): AutoCloseable {
        override fun close() = lease.close()
    }
    data class Collection(val deleted: Int, val blocked: Boolean)
    data class MediaStamp(val bytes: Long,val modified: Long)
    class CleanupPlan internal constructor(internal val candidates: Map<String,MediaStamp>,val blocked: Boolean) {
        val count: Int get() = candidates.size
        val bytes: Long get() = candidates.values.sumOf { it.bytes }
    }
    data class CleanupResult(val removed: Int,val bytes: Long,val kept: Int,val blocked: Boolean)
    private val projects = File(root,"projects")
    private val media = File(root,"media")
    private val staging = File(media,".staging")
    private val pins = mutableMapOf<String,Int>()
    private val idPattern = Regex("[A-Za-z0-9_-]{1,64}")
    private val hashPattern = Regex("[0-9a-f]{64}")
    private val maxManifestBytes = 512 * 1024

    init { directory(root); directory(projects); directory(media); directory(staging) }
    private fun directory(dir: File) {
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Cannot create private directory")
        if (!Files.isDirectory(dir.toPath(),NOFOLLOW_LINKS)) throw IOException("Invalid private directory")
    }
    private fun path(id: String): File { require(idPattern.matches(id)); return File(projects,id) }
    private fun blob(hash: String): File { require(hashPattern.matches(hash)); return File(media,"$hash.bin") }
    private fun present(file: File) = Files.exists(file.toPath(),NOFOLLOW_LINKS)
    private fun regular(file: File) = Files.isRegularFile(file.toPath(),NOFOLLOW_LINKS)
    private fun digest(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun hash(file: File): String {
        require(regular(file))
        val md=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer=ByteArray(64*1024)
            while(true) {
                val n=input.read(buffer)
                if(n<0) break
                if(n==0) throw IOException("Empty stream read")
                md.update(buffer,0,n)
            }
        }
        return digest(md.digest())
    }
    private fun manifestBytes(file: File): ByteArray {
        if (!regular(file) || file.length() !in 1..maxManifestBytes.toLong()) throw IOException("Invalid manifest file")
        return file.readBytes().also { if(it.size !in 1..maxManifestBytes) throw IOException("Invalid manifest size") }
    }
    private fun decodeManifest(bytes: ByteArray,id: String): T {
        val value=codec.decode(bytes)
        validate(value,id)
        return value
    }
    private fun read(file: File,id: String): T = decodeManifest(manifestBytes(file),id)
    private fun generationArchive(dir:File) = File(dir,"before-stage-v1")
    private data class ArchivedGeneration<T>(val bytes:ByteArray,val value:T)
    private fun readArchivedGeneration(file:File,id:String):List<ArchivedGeneration<T>> {
        require(regular(file) && file.length() in 9L..(8L+2L*maxManifestBytes))
        return java.io.DataInputStream(file.inputStream()).use { input ->
            fun payload(required:Boolean):ArchivedGeneration<T>? {
                val size=input.readInt()
                if(!required && size==0) return null
                require(size in 1..maxManifestBytes)
                val bytes=ByteArray(size).also(input::readFully)
                return ArchivedGeneration(bytes,decodeManifest(bytes,id))
            }
            val primary=requireNotNull(payload(true))
            val backup=payload(false)
            require(input.read()==-1)
            listOfNotNull(primary,backup)
        }
    }
    private fun archiveGeneration(file:File,id:String,primary:ByteArray,backup:File) {
        val previousBackup=if(present(backup)) manifestBytes(backup) else byteArrayOf()
        if(previousBackup.isNotEmpty()) decodeManifest(previousBackup,id)
        if(present(file)) {
            val archived=readArchivedGeneration(file,id)
            val archivedBackup=archived.getOrNull(1)?.bytes ?: byteArrayOf()
            // A restart may find an archive from an incomplete migration. It
            // applies only to this exact primary. A matching current backup is
            // either the original or the primary written during backup rotation.
            // In the latter case retain the true pre-attempt backup bytes.
            if(archived.first().bytes.contentEquals(primary) &&
                (previousBackup.contentEquals(archivedBackup) || previousBackup.contentEquals(primary))) return
        }
        val bytes=java.nio.ByteBuffer.allocate(8+primary.size+previousBackup.size)
            .putInt(primary.size).put(primary).putInt(previousBackup.size).put(previousBackup).array()
        atomicWrite(file,bytes)
    }
    private fun validate(value: T,id: String) {
        require(codec.id(value)==id && idPattern.matches(id))
        require(codec.revision(value)>=0)
        require(codec.media(value).all(hashPattern::matches))
    }
    /** Enumerate only validated IDs. Corrupt/future-schema projects remain visible for recovery. */
    @Synchronized fun listIds(): List<String> {
        val dirs=projects.listFiles() ?: throw IOException("Cannot enumerate projects")
        require(dirs.all { Files.isDirectory(it.toPath(),NOFOLLOW_LINKS) && idPattern.matches(it.name) })
        return dirs.map { it.name }.sorted()
    }
    @Synchronized fun load(id: String): Loaded<T> {
        val dir=path(id)
        if(!present(dir)) return Loaded.Missing
        if(!Files.isDirectory(dir.toPath(),NOFOLLOW_LINKS)) return Loaded.Corrupt("Invalid project directory")
        val primary=File(dir,"project.json")
        val backup=File(dir,"project.json.bak")
        // Never silently downgrade a future schema, including a future backup.
        try { if(present(primary)) return Loaded.Found(read(primary,id),false) }
        catch(e: FutureSchema){ return Loaded.Unsupported(e.version) }
        catch(_: Exception) { /* recover only from a separately validated backup */ }
        try { if(present(backup)) return Loaded.Found(read(backup,id),true) }
        catch(e: FutureSchema){ return Loaded.Unsupported(e.version) }
        catch(_: Exception) { }
        return Loaded.Corrupt("No valid committed manifest")
    }
    private fun atomicWrite(destination: File,bytes: ByteArray) {
        val temp=File.createTempFile("manifest-",".tmp",destination.parentFile)
        try {
            FileOutputStream(temp).use { out -> out.write(bytes); out.fd.sync() }
            Files.move(temp.toPath(),destination.toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
        } finally { temp.delete() }
    }
    /** A failed autosave may leave one private recovery draft beside an unchanged
     * primary. It is evidence for an explicit copy, not a replacement primary.
     * Only already promoted, still-pinned media can enter a new draft. */
    @Synchronized fun stageFailedEdit(base:T,draft:T) {
        val id=codec.id(base)
        val committed=load(id) as? Loaded.Found ?: return
        if(committed.recovered || committed.value!=base ||
            !failedEditMatches(base,draft,requireNewPin=true) || !recoveryMediaAvailable(draft)) return
        val file=File(path(id),"failed-edit-v1")
        if(present(file) && !regular(file)) return
        val prior=readRecoveryDraft(base)?.value
        if(prior!=null && codec.revision(prior)>=codec.revision(draft)) return
        val encoded=codec.encode(draft)
        if(encoded.size !in 1..maxManifestBytes || codec.decode(encoded)!=draft) return
        atomicWrite(file,byteArrayOf(1)+manifestDigest(codec.encode(base))+manifestDigest(encoded)+encoded)
    }

    @Synchronized fun readFailedEdit(base:T):T? = readRecoveryDraft(base)?.takeIf { it.mediaAvailable }?.value

    /** A missing or damaged image does not invalidate a separately proven layout.
     * The caller must explicitly choose a copy without that image. */
    @Synchronized fun readRecoveryDraft(base:T):RecoveryDraft<T>? = try {
        val id=codec.id(base)
        val file=File(path(id),"failed-edit-v1")
        val current=if(regular(file)) load(id) as? Loaded.Found else null
        if(current==null || current.recovered || current.value!=base) null
        else {
            val size=file.length()
            if(size !in 66L..(65L+maxManifestBytes)) null
            else java.io.DataInputStream(file.inputStream()).use { input ->
                val source=ByteArray(32)
                val proof=ByteArray(32)
                val payload=ByteArray(size.toInt()-65)
                val version=input.readUnsignedByte()
                input.readFully(source); input.readFully(proof); input.readFully(payload)
                if(version!=1 || input.read()!=-1 || !MessageDigest.isEqual(source,manifestDigest(codec.encode(base))) ||
                    !MessageDigest.isEqual(proof,manifestDigest(payload))) null
                else codec.decode(payload).takeIf { failedEditMatches(base,it) }?.let {
                    RecoveryDraft(it,recoveryMediaAvailable(it))
                }
            }
        }
    } catch (_:Exception) { null }

    @Synchronized fun clearFailedEdit(base:T,draft:T?=null) {
        val id=codec.id(base)
        val file=File(path(id),"failed-edit-v1")
        if(!regular(file)) return
        val current=load(id) as? Loaded.Found ?: return
        if(current.recovered || current.value!=base || draft!=null && readRecoveryDraft(base)?.value!=draft) return
        Files.deleteIfExists(file.toPath())
    }

    private fun failedEditMatches(base:T,draft:T,requireNewPin:Boolean=false):Boolean {
        val id=codec.id(base)
        validate(draft,id)
        return codec.revision(draft)>codec.revision(base) && codec.media(draft).all { hash ->
            if(hash in codec.media(base))
                codec.retainsSameMedia(base,draft,hash)
            else {
                // The live save queue holds the import lease when writing the
                // draft. After a restart the exact journal replaces that lease.
                val bytes=codec.recoveryMediaLength(draft,hash)
                bytes!=null && bytes in 1..PhotoImport.MAX_BYTES &&
                    (!requireNewPin || pins.containsKey(hash))
            }
        }
    }
    private fun recoveryMediaAvailable(draft:T):Boolean = try {
        codec.media(draft).all { hash ->
            val bytes=codec.recoveryMediaLength(draft,hash)
            val file=blob(hash)
            (bytes==null || regular(file) && file.length()==bytes) && resolve(hash)!=null
        }
    } catch (_:Exception) { false }

    private fun manifestDigest(bytes:ByteArray):ByteArray=MessageDigest.getInstance("SHA-256").digest(bytes)

    /** Local view state never mutates, recovers, or creates a project. */
    @Synchronized fun saveMotionBookmark(expected:T,bytes:ByteArray?) {
        require(bytes==null || bytes.size==MotionReviewResume.BOOKMARK_BYTES)
        val id=codec.id(expected)
        val dir=path(id)
        if(!Files.isDirectory(dir.toPath(),NOFOLLOW_LINKS)) return
        val bookmark=File(dir,"motion-review-v1")
        val exists=present(bookmark)
        if(exists && !regular(bookmark) || bytes==null && !exists) return
        val committed=load(id) as? Loaded.Found ?: return
        if(committed.recovered || committed.value!=expected) return
        if(bytes==null) {
            Files.deleteIfExists(bookmark.toPath())
        } else if(!bytes.contentEquals(readMotionBookmark(id))) atomicWrite(bookmark,bytes)
    }

    @Synchronized fun readMotionBookmark(id:String):ByteArray? {
        val dir=path(id)
        if(!Files.isDirectory(dir.toPath(),NOFOLLOW_LINKS)) return null
        val bookmark=File(dir,"motion-review-v1")
        val size=MotionReviewResume.BOOKMARK_BYTES
        if(!regular(bookmark) || bookmark.length()!=size.toLong()) return null
        // Off-canvas and bounded; refuse extra or incomplete bytes, even if
        // the file changes between the metadata check and opening the input.
        return bookmark.inputStream().use { input ->
            val bytes=ByteArray(size)
            var offset=0
            while(offset<size) {
                val count=input.read(bytes,offset,size-offset)
                if(count<=0) return null
                offset+=count
            }
            bytes.takeIf { input.read()==-1 }
        }
    }

    /** Selection is a UI pointer, not an authoritative media reference. */
    @Synchronized fun selectedId(): String = selectedIdOrNull() ?: "default"

    @Synchronized fun selectedIdOrNull(): String? {
        val file = File(root,"active-project")
        if (!present(file)) return null
        if (!regular(file) || file.length() !in 1L..64L) throw IOException("Invalid project selection")
        val id = file.readText(Charsets.US_ASCII)
        if (!idPattern.matches(id)) throw IOException("Invalid project selection")
        return id
    }

    @Synchronized fun rememberSelection(id: String) {
        require(idPattern.matches(id))
        if (load(id) !is Loaded.Found) throw IOException("Cannot select unreadable project")
        atomicWrite(File(root,"active-project"),id.toByteArray(Charsets.US_ASCII))
    }

    /** Never replace an existing, corrupt, or future-version destination when creating a fork. */
    @Synchronized fun createNew(value: T) {
        val id = codec.id(value)
        validate(value,id)
        if (load(id) != Loaded.Missing) throw IOException("Project already exists")
        save(value)
    }

    @Synchronized fun save(value: T, existingOnly: Boolean = false) {
        val id=codec.id(value); validate(value,id)
        val dir=path(id)
        val existing=load(id)
        // A late save from an editor that outlived a deletion must not resurrect it.
        if (existingOnly && existing == Loaded.Missing) throw IOException("Cannot save deleted project")
        val primary=File(dir,"project.json")
        val backup=File(dir,"project.json.bak")
        val encoded=codec.encode(value)
        require(encoded.size in 1..maxManifestBytes)
        val roundtrip=codec.decode(encoded)
        validate(roundtrip,id)
        require(codec.encode(roundtrip).contentEquals(encoded))
        require(codec.revision(roundtrip)==codec.revision(value) && codec.media(roundtrip)==codec.media(value))
        when(existing) {
            is Loaded.Found -> {
                if(!codec.allowsReplacement(existing.value,value)) throw IOException("Refusing project format downgrade")
                if(codec.revision(value)<codec.revision(existing.value)) throw IOException("Stale project revision")
                if(codec.revision(value)==codec.revision(existing.value)) {
                    if(!encoded.contentEquals(codec.encode(existing.value))) throw IOException("Conflicting project revision")
                    // Do not skip validation of media and the backup on an idempotent save.
                }
            }
            Loaded.Missing -> Unit
            else -> throw IOException("Refusing overwrite of unreadable or unsupported project")
        }
        // An unsupported backup must not be overwritten even if primary is readable.
        if(present(backup)) try { read(backup,id) } catch(e: FutureSchema) { throw e } catch(_: Exception) { }
        val archivesGeneration=existing is Loaded.Found && codec.archivesPreviousGeneration(existing.value,value)
        if(archivesGeneration && existing.recovered)
            throw IOException("Restore the committed project before changing its format")
        for (h in codec.media(value)) {
            val file = blob(h)
            val regularFile = regular(file)
            if (regularFile && hash(file)==h) {
                val bytes=codec.recoveryMediaLength(value,h)
                if(bytes!=null && bytes!=file.length()) throw IOException("Media size does not match manifest")
                continue
            }
            // Existing layout edits may carry forward the same unavailable original. A new
            // project/reference, changed media metadata, or an unexpected path still fails closed.
            val retainsOriginal = existingOnly && !archivesGeneration && existing is Loaded.Found &&
                codec.retainsSameMedia(existing.value,value,h)
            if (!retainsOriginal || !regularFile && !Files.notExists(file.toPath(),NOFOLLOW_LINKS))
                throw IOException("Missing or corrupt media")
        }
        if(existing is Loaded.Missing) {
            // Publish the first complete project atomically; a failed write must not create
            // an empty authoritative directory that permanently blocks collection.
            val newDir=Files.createTempDirectory(root.toPath(),"new-project-").toFile()
            try {
                atomicWrite(File(newDir,"project.json"),encoded)
                Files.move(newDir.toPath(),dir.toPath(),ATOMIC_MOVE)
            } finally {
                if(newDir.exists()) {
                    newDir.listFiles()?.forEach { if(regular(it)) it.delete() }
                    newDir.delete()
                }
            }
            return
        }
        if(existing is Loaded.Found && !existing.recovered && codec.revision(value)==codec.revision(existing.value)) return
        directory(dir)
        if(existing is Loaded.Found && !existing.recovered) {
            // Migration must retain raw prior-generation bytes, not re-encode them into a new format.
            val prior=manifestBytes(primary)
            if(!codec.encode(decodeManifest(prior,id)).contentEquals(codec.encode(existing.value)))
                throw IOException("Project changed before backup")
            if(archivesGeneration)
                archiveGeneration(generationArchive(dir),id,prior,backup)
            atomicWrite(backup,prior)
        }
        atomicWrite(primary,encoded)
    }
    /** Validates the staged bytes before promotion. Returned pin protects uncommitted media from GC. */
    @Synchronized fun ingest(input: InputStream,limit: Long,beforePromotion: ()->Unit = {},inspect: (File)->Unit): Imported =
        storeMedia(input,limit,null,beforePromotion,inspect)

    /** Only verified bytes for an already referenced original can replace a corrupt blob. */
    @Synchronized fun restoreOriginal(input: InputStream,hash: String,bytes: Long,beforePromotion: ()->Unit = {},inspect: (File)->Unit): Imported {
        require(hashPattern.matches(hash))
        return storeMedia(input,bytes,hash,beforePromotion,inspect)
    }

    private fun storeMedia(input: InputStream,limit: Long,expectedHash: String?,beforePromotion: ()->Unit,inspect: (File)->Unit): Imported {
        require(limit in 1..500L*1024*1024)
        val tmp=File.createTempFile("ingest-",".tmp",staging)
        try {
            val md=MessageDigest.getInstance("SHA-256")
            var total=0L
            FileOutputStream(tmp).use { out ->
                val buf=ByteArray(64*1024)
                while(true) {
                    if(Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
                    val n=input.read(buf)
                    if(n<0) break
                    if(n==0) throw IOException("Empty stream read")
                    total+=n
                    if (total>limit) {
                        if (expectedHash!=null) throw OriginalMediaMismatch()
                        throw IOException("Media exceeds byte limit")
                    }
                    md.update(buf,0,n); out.write(buf,0,n)
                }
                if (total==0L && expectedHash==null) throw IOException("Empty media")
                out.fd.sync()
            }
            val h=digest(md.digest())
            if (expectedHash!=null && (h!=expectedHash || total!=limit)) throw OriginalMediaMismatch()
            // Reject wrong candidates before decoding and leave no unreferenced blob.
            inspect(tmp)
            if(Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
            val dest=blob(h)
            if(tmp.length()!=total || hash(tmp)!=h) throw IOException("Staged media changed during inspection")
            val exists=present(dest)
            val replace=if (exists) {
                if (!regular(dest)) throw IOException("Existing media is not a regular file")
                (dest.length()!=total || hash(dest)!=h).also {
                    if (it && expectedHash==null) throw IOException("Existing media hash mismatch")
                }
            } else false
            beforePromotion()
            if (replace) Files.move(tmp.toPath(),dest.toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
            else if (!exists) Files.move(tmp.toPath(),dest.toPath(),ATOMIC_MOVE)
            return Imported(h,total,lease(setOf(h)))
        } finally { tmp.delete() }
    }
    @Synchronized fun resolve(key: String): File? = blob(key).takeIf { regular(it) && hash(it)==key }
    @Synchronized fun lease(hashes: Set<String>): AutoCloseable {
        val held=hashes.toSet()
        for(h in held) if(resolve(h)==null) throw IOException("Cannot pin missing media")
        for(h in held) pins[h]=(pins[h]?:0)+1
        val closed=AtomicBoolean()
        return AutoCloseable { if(closed.compareAndSet(false,true)) synchronized(this) {
            for(h in held) { val n=requireNotNull(pins[h]); if(n==1) pins.remove(h) else pins[h]=n-1 }
        } }
    }
    @Synchronized fun delete(id: String) {
        val dir=path(id)
        if(!present(dir)) return
        if(load(id) !is Loaded.Found) throw IOException("Refusing deletion of unreadable project")
        val backup=File(dir,"project.json.bak")
        if(present(backup)) try { read(backup,id) } catch(e: FutureSchema) { throw e } catch(_: Exception) { }
        // Atomically remove project from the authoritative namespace before cleaning its directory.
        val tomb=Files.createTempDirectory(root.toPath(),"deleted-").toFile()
        tomb.delete()
        Files.move(dir.toPath(),tomb.toPath(),ATOMIC_MOVE)
        // Delete known manifest files only; never traverse unexpected symlinks.
        tomb.listFiles()?.forEach { if(regular(it)) it.delete() }
        tomb.delete()
    }
    @Synchronized fun collect(now: Long=System.currentTimeMillis(),graceMs: Long=15*60*1000L): Collection {
        val plan=previewCleanup(now,graceMs)
        val result=applyCleanup(plan,now,graceMs)
        return Collection(result.removed,result.blocked)
    }

    /** Read-only, bounded to app-owned media. The UI receives totals, not filenames. */
    @Synchronized fun previewCleanup(now: Long=System.currentTimeMillis(),graceMs: Long=15*60*1000L): CleanupPlan =
        eligibleMedia(now,graceMs)?.let { CleanupPlan(it,false) } ?: CleanupPlan(emptyMap(),true)

    /** Re-scope the confirmed preview under the same owner lock, never deleting new candidates. */
    @Synchronized fun applyCleanup(plan: CleanupPlan,now: Long=System.currentTimeMillis(),graceMs: Long=15*60*1000L): CleanupResult {
        if (plan.blocked) return CleanupResult(0,0,0,true)
        val eligible=eligibleMedia(now,graceMs) ?: return CleanupResult(0,0,plan.count,true)
        var removed=0
        var bytes=0L
        for ((hash,stamp) in plan.candidates) {
            if (eligible[hash]==stamp && runCatching { blob(hash).delete() }.getOrDefault(false)) {
                removed++
                bytes+=stamp.bytes
            }
        }
        return CleanupResult(removed,bytes,plan.count-removed,false)
    }

    private fun eligibleMedia(now: Long,graceMs: Long): Map<String,MediaStamp>? {
        require(now>=0 && graceMs>=0)
        return try {
            // The private directory itself must not redirect an otherwise ordinary child.
            if (listOf(root,projects,media).any { !Files.isDirectory(it.toPath(),NOFOLLOW_LINKS) }) return null
            val live=pins.keys.toMutableSet()
            val dirs=projects.listFiles() ?: return null
            for(dir in dirs) {
                if(!Files.isDirectory(dir.toPath(),NOFOLLOW_LINKS) || !idPattern.matches(dir.name)) return null
                val primary=File(dir,"project.json"); val backup=File(dir,"project.json.bak")
                // More conservative than load: an unreadable authoritative generation blocks removal.
                if(!present(primary)) return null
                val committed=read(primary,dir.name)
                live.addAll(codec.media(committed))
                if(present(backup)) live.addAll(codec.media(read(backup,dir.name)))
                val archive=generationArchive(dir)
                if(present(archive)) readArchivedGeneration(archive,dir.name).forEach { live.addAll(codec.media(it.value)) }
                // A valid failed edit is a private reference even in a new
                // process. A stale/damaged draft never pins arbitrary media.
                // A damaged/missing blob cannot authorize a full copy, but don't throw away
                // other exact references from that same structurally valid recovery draft.
                readRecoveryDraft(committed)?.let { live.addAll(codec.media(it.value)) }
            }
            val files=media.listFiles() ?: return null
            val cutoff=now-graceMs.coerceAtMost(now)
            buildMap {
                for(file in files) {
                    if(file==staging) continue
                    val name=file.name.removeSuffix(".bin")
                    if(name==file.name || !hashPattern.matches(name)) return null
                    val meta=Files.readAttributes(file.toPath(),BasicFileAttributes::class.java,NOFOLLOW_LINKS)
                    if(!meta.isRegularFile) return null
                    val modified=meta.lastModifiedTime().toMillis()
                    if(name !in live && modified < cutoff) put(name,MediaStamp(meta.size(),modified))
                }
            }
        } catch(_: Exception) { null }
    }

}
