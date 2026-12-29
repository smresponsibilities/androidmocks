package com.androidmocks.app

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** Bounded private recovery hints, never proof of publication and never an image cache. */
internal class GalleryStillCheckpoint(directory:File, private val clock:()->Long=System::currentTimeMillis) {
    data class Entry(val projectId:String,val uri:String,val name:String,val format:StillFormat,val proof:PublishedStillBytes)
    private data class Timed(val created:Long,val entry:Entry)

    // Existing installs have a version-1 record at this stable path.
    private val receipt=File(directory,"last-gallery-still-v1")
    private val staging=File(directory,"last-gallery-still-v1-staging")
    private val removing=File(directory,"last-gallery-still-v1-removing")

    private var staged:Prepared?=null
    private var installedRevision=0L

    /** Fsync the bounded draft without replacing any installed project hint.
     * Only a winning publication claim may expose it to the next Studio. */
    internal inner class Prepared internal constructor(internal val revision:Long):AutoCloseable {
        fun install() = installStaged(this)
        override fun close() = discardStaged(this)
    }

    @Synchronized fun remember(entry:Entry) = stage(entry).use { it.install() }

    @Synchronized fun stage(entry:Entry):Prepared {
        require(valid(entry.projectId,entry.uri,entry.name,entry.format))
        val now=clock()
        require(now>0)
        val previous=read(now).filterNot { it.entry.projectId==entry.projectId }
        val next=(listOf(Timed(now,entry))+previous).take(MAX_PROJECTS)
        staged=null // Supersede the draft, never the installed journal.
        try {
            write(staging,next)
        } catch (failure:Exception) {
            runCatching { Files.deleteIfExists(staging.toPath()) }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        return Prepared(installedRevision).also { staged=it }
    }

    @Synchronized private fun installStaged(expected:Prepared) {
        if(staged!==expected || expected.revision!=installedRevision) throw IOException("Gallery recovery draft was superseded")
        install(staging)
        staged=null
    }

    @Synchronized private fun discardStaged(expected:Prepared) {
        if(staged!==expected) return
        staged=null
        Files.deleteIfExists(staging.toPath())
    }

    @Synchronized fun forProject(projectId:String):Entry? =
        read(clock()).firstOrNull { it.entry.projectId==projectId }?.entry

    /** Delete only the matching private hint, never MediaStore or a newer export.
     * Invalidate drafts of the previous revision so they cannot resurrect it. */
    @Synchronized fun forgetIfCurrent(entry:Entry) {
        val current=read(clock())
        if(current.none { sameIdentity(it.entry,entry) }) return
        try {
            write(removing,current.filterNot { sameIdentity(it.entry,entry) })
            install(removing)
        } catch(failure:Exception) {
            runCatching { Files.deleteIfExists(removing.toPath()) }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    private fun sameIdentity(a:Entry,b:Entry):Boolean =
        a.projectId==b.projectId && a.uri==b.uri && a.name==b.name && a.format==b.format &&
            a.proof.size==b.proof.size && a.proof.checkpointDigest()==b.proof.checkpointDigest()

    private fun install(source:File) {
        Files.move(source.toPath(),receipt.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
        installedRevision++
    }

    private fun write(target:File,rows:List<Timed>) {
        val data=buildString {
            append("2\n")
            for((created,entry) in rows) {
                append(listOf(created.toString(),entry.projectId,entry.uri,entry.name,entry.format.name,
                    entry.proof.size.toString(),entry.proof.checkpointDigest()).joinToString("\t"))
                append('\n')
            }
        }.toByteArray(Charsets.US_ASCII)
        require(rows.size<=MAX_PROJECTS && data.size<=MAX_BYTES)
        FileChannel.open(target.toPath(),StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS).use { output ->
            val buffer=ByteBuffer.wrap(data)
            while(buffer.hasRemaining()) if(output.write(buffer)<=0) throw IOException("Incomplete Gallery recovery draft")
            output.force(true)
        }
    }

    private fun read(now:Long):List<Timed> {
        return try {
            Files.newInputStream(receipt.toPath(),LinkOption.NOFOLLOW_LINKS).use { input ->
                val bytes=ByteArray(MAX_BYTES+1)
                var count=0
                while(count<bytes.size) {
                    val n=input.read(bytes,count,bytes.size-count)
                    if(n==-1) break
                    if(n==0) return emptyList()
                    count+=n
                }
                if(count>MAX_BYTES) return emptyList()
                val lines=String(bytes,0,count,Charsets.US_ASCII).split('\n')
                if(lines.size<2 || lines.last().isNotEmpty()) return emptyList()
                val rows=when(lines.first()) {
                    "1" -> {
                        if(lines.size!=9 || count>MAX_LEGACY_BYTES) return emptyList()
                        listOf(parse(lines.subList(1,8)))
                    }
                    "2" -> {
                        if(lines.size>MAX_PROJECTS+2) return emptyList()
                        lines.subList(1,lines.lastIndex).map { parse(it.split('\t')) }
                    }
                    else -> return emptyList()
                }
                if(rows.map { it.entry.projectId }.toSet().size!=rows.size) return emptyList()
                rows.filter { it.created<=now && now-it.created<=MAX_AGE_MS }
            }
        } catch (_:Exception) { emptyList() }
    }

    private fun parse(fields:List<String>):Timed {
        require(fields.size==7)
        val created=fields[0].toLong()
        require(created>0)
        val format=StillFormat.valueOf(fields[4])
        require(valid(fields[1],fields[2],fields[3],format))
        return Timed(created,Entry(fields[1],fields[2],fields[3],format,
            PublishedStillBytes.restore(fields[5].toInt(),fields[6])))
    }

    private fun valid(project:String,uri:String,name:String,format:StillFormat):Boolean =
        PROJECT.matches(project) && ITEM.matches(uri) && NAME.matches(name) && name.endsWith(".${format.extension}")

    companion object {
        private const val MAX_PROJECTS=8
        private const val MAX_BYTES=4096
        private const val MAX_LEGACY_BYTES=512
        private const val MAX_AGE_MS=24*60*60*1000L
        private val PROJECT=Regex("[A-Za-z0-9_-]{1,64}")
        private val ITEM=Regex("content://media/(external|external_primary)/images/media/[1-9][0-9]{0,18}")
        private val NAME=Regex("AndroidMocks-[A-Za-z0-9_-]{1,64}\\.(png|jpg)")
    }
}
