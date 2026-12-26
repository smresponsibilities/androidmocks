package com.androidmocks.app

import java.io.File
import java.nio.file.Files
import org.junit.Test

class ProjectCleanupTest {
    private data class Doc(val id: String,val rev: Long,val images: Set<String>)
    private object Codec: ProjectStorage.Codec<Doc> {
        override fun id(value: Doc)=value.id
        override fun revision(value: Doc)=value.rev
        override fun media(value: Doc)=value.images
        override fun encode(value: Doc)="1|${value.id}|${value.rev}|${value.images.sorted().joinToString(",")}".toByteArray()
        override fun decode(bytes: ByteArray): Doc {
            val columns=bytes.decodeToString().split('|')
            val vers=columns.first().toInt()
            if(vers>1) throw ProjectStorage.FutureSchema(vers)
            require(vers==1 && columns.size==4)
            return Doc(columns[1],columns[2].toLong(),columns[3].split(',').filter(String::isNotEmpty).toSet())
        }
    }

    @Test fun reviewIsReadOnlyAndConfirmationCannotExpandBeyondThatReview() = withStore { root,store ->
        val offered=blob(root,store,"offered")
        val used=blob(root,store,"now-in-use")
        val replaced=blob(root,store,"changed-after-review")
        val young=blob(root,store,"too-young-at-preview",modified=2_000)
        val preview=store.previewCleanup(1_000,100)
        check(!preview.blocked && preview.count==3)
        check(preview.bytes==offered.length()+used.length()+replaced.length())
        check(listOf(offered,used,replaced,young).all(File::exists))
        val originalOfferedSize=offered.length()
        store.createNew(Doc("relinked",0,setOf(used.nameWithoutExtension)))
        replaced.appendText("-no-longer-the-confirmed-copy")
        check(replaced.setLastModified(5))
        val receipt=store.applyCleanup(preview,4_000,100)
        check(!receipt.blocked && receipt.removed==1 && receipt.bytes==originalOfferedSize && receipt.kept==2)
        check(!offered.exists() && used.exists() && replaced.exists() && young.exists())
        check(store.applyCleanup(preview,4_000,100).removed==0)
    }

    @Test fun committedBackupsAndInFlightPinsAreExcludedBeforeAndDuringConfirmation() = withStore { root,store ->
        val backupImage=blob(root,store,"rollback-source")
        val saved=Doc("rollback",0,setOf(backupImage.nameWithoutExtension))
        store.createNew(saved)
        store.save(saved.copy(rev=1,images=emptySet()))
        val pinned=blob(root,store,"in-flight")
        val newlyPinned=blob(root,store,"pin-after-review")
        store.lease(setOf(pinned.nameWithoutExtension)).use {
            val review=store.previewCleanup(1_000,100)
            check(!review.blocked && review.count==1 && review.bytes==newlyPinned.length())
            store.lease(setOf(newlyPinned.nameWithoutExtension)).use {
                check(store.applyCleanup(review,1_000,100)==ProjectStorage.CleanupResult(0,0,1,false))
            }
            check(backupImage.exists() && pinned.exists() && newlyPinned.exists())
        }
    }

    @Test fun unreadableOrFutureManifestsAndNonregularPathsBlockDeletionEntirely() = withStore { root,store ->
        val orphan=blob(root,store,"unreferenced-drive-image")
        store.createNew(Doc("control",0,emptySet()))
        val preview=store.previewCleanup(1_000,100)
        check(!preview.blocked && preview.count==1)
        val primary=File(root,"projects/control/project.json")
        val original=primary.readBytes()
        val backup=File(root,"projects/control/project.json.bak").apply { writeText("99|future") }
        check(store.previewCleanup(1_000,100).blocked)
        check(store.applyCleanup(preview,1_000,100).blocked && orphan.exists())
        check(backup.delete());primary.writeText("damaged")
        check(store.applyCleanup(preview,1_000,100).blocked && orphan.exists())
        primary.writeBytes(original)
        val external=File(root,"outside-media").apply { writeText("never touch") }
        Files.createSymbolicLink(File(root,"media/${"a".repeat(64)}.bin").toPath(),external.toPath())
        check(store.previewCleanup(1_000,100).blocked)
        check(store.applyCleanup(preview,1_000,100).blocked && orphan.exists())
        check(external.readText()=="never touch")
    }

    @Test fun replacingMediaDirectoryWithAnAliasCannotDeleteTheOutsideCopy() = withStore { root,store ->
        val orphan=blob(root,store,"outside-media-scope")
        val review=store.previewCleanup(1_000,100)
        check(review.count==1)
        val alias=File(root,"media").toPath()
        val outside=Files.createTempDirectory("not-studio-media").toFile()
        try {
            val moved=File(outside,"moved-library").toPath()
            Files.move(alias,moved)
            Files.createSymbolicLink(alias,moved)
            val receipt=store.applyCleanup(review,1_000,100)
            check(receipt.blocked && receipt.removed==0) { "A replaced media directory escaped the cleanup scope: $receipt" }
            check(moved.resolve(orphan.name).toFile().readText()=="outside-media-scope")
        } finally {
            Files.deleteIfExists(alias)
            outside.deleteRecursively()
        }
    }

    private fun blob(root:File,store:ProjectStorage<Doc>,value:String,modified:Long=1): File =
        store.ingest(value.byteInputStream(),100) {}.use { image ->
            File(root,"media/${image.hash}.bin").also { check(it.setLastModified(modified)) }
        }

    private fun withStore(test: (File,ProjectStorage<Doc>)->Unit) {
        val root=Files.createTempDirectory("studio-private-cleanup").toFile()
        try { test(root,ProjectStorage(root,Codec)) }
        finally { root.deleteRecursively() }
    }
}
