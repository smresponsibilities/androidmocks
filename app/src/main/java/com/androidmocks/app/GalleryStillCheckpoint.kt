package com.androidmocks.app

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

/** One bounded private recovery hint, never proof of publication, never an image cache. */
internal class GalleryStillCheckpoint(private val directory:File, private val clock:()->Long=System::currentTimeMillis) {
    data class Entry(val projectId:String,val uri:String,val name:String,val format:StillFormat,val proof:PublishedStillBytes)

    private val receipt=File(directory,"last-gallery-still-v1")
    private val staging=File(directory,"last-gallery-still-v1-staging")

    private var staged:Prepared?=null

    /** A bounded draft is fsynced before the UI loses its cancellation window.
     * Until install succeeds a fresh reader can still recover the prior still. */
    internal inner class Prepared internal constructor():AutoCloseable {
        fun install() = installStaged(this)
        override fun close() = discardStaged(this)
    }

    @Synchronized fun remember(entry:Entry) = stage(entry).use { it.install() }

    @Synchronized fun stage(entry:Entry):Prepared {
        require(valid(entry.projectId,entry.uri,entry.name,entry.format))
        val now=clock()
        require(now>0)
        val data=listOf("1",now.toString(),entry.projectId,entry.uri,entry.name,entry.format.name,
            entry.proof.size.toString(),entry.proof.checkpointDigest()).joinToString("\n",postfix="\n").toByteArray(Charsets.US_ASCII)
        require(data.size<=MAX_BYTES)
        staged=null // Supersede the private draft, never the installed receipt.
        try {
            FileOutputStream(staging).use { output -> output.write(data); output.fd.sync() }
        } catch (error:Exception) {
            staging.delete()
            throw error
        }
        return Prepared().also { staged=it }
    }

    @Synchronized private fun installStaged(expected:Prepared) {
        if(staged!==expected) throw IOException("Gallery recovery draft was superseded")
        Files.move(staging.toPath(),receipt.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
        staged=null
    }

    @Synchronized private fun discardStaged(expected:Prepared) {
        if(staged!==expected) return
        staged=null
        staging.delete()
    }

    @Synchronized fun forProject(projectId:String):Entry? = read()?.takeIf { it.projectId==projectId }

    /** Declined before visibility: don't leave a hint for a known-unpublished attempt.
     * Never delete a newer checkpoint, and never call a MediaStore mutation here. */
    @Synchronized fun forgetIfCurrent(entry:Entry) {
        val current=read() ?: return
        if(current.projectId==entry.projectId && current.uri==entry.uri && current.name==entry.name &&
            current.format==entry.format && current.proof.size==entry.proof.size &&
            current.proof.checkpointDigest()==entry.proof.checkpointDigest()) receipt.delete()
    }

    private fun read():Entry? {
        return try {
            Files.newInputStream(receipt.toPath(),LinkOption.NOFOLLOW_LINKS).use { input ->
                val bytes=ByteArray(MAX_BYTES+1)
                var count=0
                while(count<bytes.size) {
                    val n=input.read(bytes,count,bytes.size-count)
                    if(n==-1) break
                    if(n==0) return null
                    count+=n
                }
                if(count>MAX_BYTES) return null
                val fields=String(bytes,0,count,Charsets.US_ASCII).split('\n')
                if(fields.size!=9||fields.first()!="1"||fields.last().isNotEmpty()) return null
                val created=fields[1].toLongOrNull() ?: return null
                val now=clock()
                if(created<=0||created>now||now-created>MAX_AGE_MS) return null
                val format=StillFormat.valueOf(fields[5])
                if(!valid(fields[2],fields[3],fields[4],format)) return null
                val size=fields[6].toIntOrNull() ?: return null
                Entry(fields[2],fields[3],fields[4],format,PublishedStillBytes.restore(size,fields[7]))
            }
        } catch (_:Exception) { null }
    }

    private fun valid(project:String,uri:String,name:String,format:StillFormat):Boolean =
        PROJECT.matches(project) && ITEM.matches(uri) && NAME.matches(name) && name.endsWith(".${format.extension}")

    companion object {
        private const val MAX_BYTES=512
        private const val MAX_AGE_MS=24*60*60*1000L
        private val PROJECT=Regex("[A-Za-z0-9_-]{1,64}")
        private val ITEM=Regex("content://media/(external|external_primary)/images/media/[1-9][0-9]{0,18}")
        private val NAME=Regex("AndroidMocks-[A-Za-z0-9_-]{1,64}\\.(png|jpg)")
    }
}
