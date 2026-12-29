package com.androidmocks.app

import org.junit.Test

import java.io.File
import java.nio.file.Files

data class Doc(val id:String,val revision:Long,val hashes:Set<String>,val label:String="scene")
private object Codec:ProjectStorage.Codec<Doc> {
    override fun id(value:Doc)=value.id
    override fun revision(value:Doc)=value.revision
    override fun media(value:Doc)=value.hashes
    override fun encode(value:Doc)=listOf("1",value.id,value.revision.toString(),value.hashes.sorted().joinToString(","),value.label).joinToString("|").toByteArray()
    override fun decode(bytes:ByteArray):Doc {
        val p=bytes.decodeToString().split("|"); val v=p.first().toInt()
        if(v>1) throw ProjectStorage.FutureSchema(v)
        require(v==1 && p.size==5)
        return Doc(p[1],p[2].toLong(),p[3].split(",").filter(String::isNotEmpty).toSet(),p[4])
    }
}
class ProjectStorageTest {
    @Test fun interruptedMigrationRebindsArchiveToTheExactCurrentPrimaryAndBackup() {
        val root=Files.createTempDirectory("migration-generation").toFile()
        val versioned=object:ProjectStorage.Codec<Doc> by Codec {
            override fun archivesPreviousGeneration(previous:Doc,next:Doc)=
                previous.label!="dual" && next.label=="dual"
            override fun allowsReplacement(previous:Doc,next:Doc)=previous.label!="dual" || next.label=="dual"
        }
        try {
            fun entry(dir:File,name:String)=File(dir,name)
            fun archive(file:File,primary:ByteArray,backup:ByteArray) {
                java.io.DataOutputStream(file.outputStream()).use {
                    it.writeInt(primary.size); it.write(primary)
                    it.writeInt(backup.size); it.write(backup)
                }
            }
            fun assertArchive(file:File,primary:ByteArray,backup:ByteArray) {
                java.io.DataInputStream(file.inputStream()).use {
                    check(ByteArray(it.readInt()).also(it::readFully).contentEquals(primary))
                    check(ByteArray(it.readInt()).also(it::readFully).contentEquals(backup))
                    check(it.read()==-1)
                }
            }
            for(stagedBackup in listOf(false,true)) {
                for(editAfterInterrupt in listOf(false,true)) {
                    val id="case-$stagedBackup-$editAfterInterrupt"
                    val v1=Doc(id,1,emptySet())
                    val v2=v1.copy(revision=2,label="before-interrupted-migration")
                    val initialStore=ProjectStorage(root,versioned)
                    initialStore.createNew(v1)
                    initialStore.save(v2,existingOnly=true)
                    val dir=File(root,"projects/$id")
                    val primary=entry(dir,"project.json"); val backup=entry(dir,"project.json.bak")
                    val rollback=entry(dir,"before-stage-v1")
                    val firstPrimary=primary.readBytes(); val firstBackup=backup.readBytes()
                    // Materialize the exact persisted cut after archive rename, optionally
                    // after backup rename too, but never after the v8 primary rename.
                    archive(rollback,firstPrimary,firstBackup)
                    if(stagedBackup) backup.writeBytes(firstPrimary)
                    val reopened=ProjectStorage(root,versioned)
                    check(reopened.load(id)==ProjectStorage.Loaded.Found(v2,false))
                    val current=if(editAfterInterrupt) v2.copy(revision=3,label="newer-single-stage") else v2
                    if(editAfterInterrupt) reopened.save(current,existingOnly=true)
                    val currentPrimary=primary.readBytes()
                    val expectedBackup=if(editAfterInterrupt) firstPrimary else firstBackup
                    val migrated=current.copy(revision=current.revision+1,label="dual")
                    reopened.save(migrated,existingOnly=true)
                    assertArchive(rollback,currentPrimary,expectedBackup)
                    check(backup.readBytes().contentEquals(currentPrimary))
                    check(ProjectStorage(root,versioned).load(id)==ProjectStorage.Loaded.Found(migrated,false))
                    val migratedArchive=rollback.readBytes()
                    reopened.save(migrated.copy(revision=migrated.revision+1),existingOnly=true)
                    check(rollback.readBytes().contentEquals(migratedArchive))
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun motionBookmarkCannotRewriteOrResurrectProjectAndIsolatedCorruptionDoesNotBreakOpen() {
        val root=Files.createTempDirectory("motion-bookmark").toFile()
        try {
            val store=ProjectStorage(root,Codec)
            val initial=Doc("review-lane",3,emptySet())
            val other=Doc("other",2,emptySet())
            val cursor=ByteArray(MotionReviewResume.BOOKMARK_BYTES) { 5 }
            store.createNew(initial); store.createNew(other)
            store.rememberSelection(other.id)
            val manifest=File(root,"projects/review-lane/project.json")
            val unchanged=manifest.readBytes()
            store.saveMotionBookmark(initial.copy(label="different same-revision scene"),cursor)
            check(store.readMotionBookmark(initial.id)==null)
            store.saveMotionBookmark(initial,cursor)
            check(cursor.contentEquals(ProjectStorage(root,Codec).readMotionBookmark(initial.id)))
            check(store.readMotionBookmark(other.id)==null)
            check(store.selectedId()==other.id && unchanged.contentEquals(manifest.readBytes()))
            val sidecar=File(root,"projects/review-lane/motion-review-v1")
            sidecar.writeBytes(cursor+0.toByte())
            check(store.readMotionBookmark(initial.id)==null)
            check(store.load(initial.id)==ProjectStorage.Loaded.Found(initial,false))
            store.saveMotionBookmark(initial,cursor)
            store.saveMotionBookmark(initial,null)
            check(!sidecar.exists())
            store.delete(initial.id)
            store.saveMotionBookmark(initial,cursor)
            check(store.load(initial.id)==ProjectStorage.Loaded.Missing)
            check(store.selectedId()==other.id)
        } finally { root.deleteRecursively() }
    }

    @Test fun selectionIsAtomicValidatedAndSurvivesNewStore() {
        val root = Files.createTempDirectory("selection-check").toFile()
        try {
            val storage = ProjectStorage(root,Codec)
            check(storage.selectedId() == "default")
            storage.save(Doc("one",1,emptySet()))
            storage.save(Doc("two",1,emptySet()))
            storage.rememberSelection("one")
            check(ProjectStorage(root,Codec).selectedId() == "one")
            check(runCatching { storage.rememberSelection("../escape") }.isFailure)
            check(runCatching { storage.rememberSelection("missing") }.isFailure)
            check(storage.selectedId() == "one")
            storage.rememberSelection("two")
            check(ProjectStorage(root,Codec).selectedId() == "two")
            File(root,"active-project").writeText("invalid selection")
            check(runCatching { storage.selectedId() }.isFailure)
            check(storage.listIds() == listOf("one","two"))
        } finally { root.deleteRecursively() }
    }
    @Test fun newForkRefusesAllCollisionsAndKeepsSelectionAndSharedMedia() {
        val root = Files.createTempDirectory("fork-check").toFile()
        try {
            val s = ProjectStorage(root,Codec)
            val image = s.ingest("one-original".byteInputStream(),20) {}
            image.use {
                s.createNew(Doc("source",1,setOf(image.hash)))
                s.rememberSelection("source")
                val original = File(root,"projects/source/project.json").readBytes()
                s.createNew(Doc("duplicate",0,setOf(image.hash)))
                s.createNew(Doc("layout",0,emptySet()))
                val fork = s.load("duplicate") as ProjectStorage.Loaded.Found
                check(fork.value.hashes == setOf(image.hash))
                check(s.selectedId() == "source")
                check(original.contentEquals(File(root,"projects/source/project.json").readBytes()))
                check(runCatching { s.createNew(Doc("source",2,emptySet())) }.isFailure)
                check(runCatching { s.createNew(Doc("duplicate",0,setOf(image.hash))) }.isFailure)
                val badDir = File(root,"projects/invalid").apply { mkdir() }
                val badFile = File(badDir,"project.json").apply { writeText("broken") }
                check(runCatching { s.createNew(Doc("invalid",0,emptySet())) }.isFailure)
                check(badFile.readText() == "broken")
                val futureDir = File(root,"projects/unsupported").apply { mkdir() }
                File(futureDir,"project.json").writeText("99|unsupported|0||future")
                check(runCatching { s.createNew(Doc("unsupported",0,emptySet())) }.isFailure)
            }
            s.delete("source")
            requireNotNull(s.resolve(image.hash)).setLastModified(1)
            // The duplicate alone is sufficient to retain the content-addressed file.
            // The two intentionally corrupt controls block GC; remove only these fixtures.
            File(root,"projects/invalid").deleteRecursively()
            File(root,"projects/unsupported").deleteRecursively()
            val retained = s.collect(100,0)
            check(!retained.blocked && retained.deleted==0)
            s.delete("duplicate")
            check(s.collect(100,0).deleted==1)
            check(s.load("layout") is ProjectStorage.Loaded.Found)
        } finally { root.deleteRecursively() }
    }

    @Test fun missingMediaFailsBeforePublishButLayoutRecoveryStillCreatesAnIndependentProject() {
        val root = Files.createTempDirectory("fork-recovery").toFile()
        try {
            val s = ProjectStorage(root,Codec)
            val imported = s.ingest("previously valid".byteInputStream(),32) {}
            imported.use { s.createNew(Doc("original",2,setOf(it.hash),"valuable scene")) }
            s.rememberSelection("original")
            val original = File(root,"projects/original/project.json").readBytes()
            requireNotNull(s.resolve(imported.hash)).delete()
            val candidate = Doc("full-copy",0,setOf(imported.hash),"valuable scene")
            check(runCatching { s.createNew(candidate) }.isFailure)
            check(s.load("full-copy") == ProjectStorage.Loaded.Missing)
            s.createNew(candidate.copy(id="safe-layout",hashes=emptySet()))
            val restored = s.load("safe-layout") as ProjectStorage.Loaded.Found
            check(restored.value.label=="valuable scene" && restored.value.hashes.isEmpty())
            check(s.selectedId()=="original")
            check(original.contentEquals(File(root,"projects/original/project.json").readBytes()))
        } finally { root.deleteRecursively() }
    }

    @Test fun relinkAnOriginalAfterPrivateBlobDamage() {
        val root=Files.createTempDirectory("media-relink-repair").toFile()
        val original="original-project-source".toByteArray()
        try {
            val store=ProjectStorage(root,Codec)
            val hash=store.ingest(original.inputStream(),50){}.use { it.hash }
            val edited=Doc("study",2,setOf(hash),"camera and crop")
            store.createNew(edited.copy(revision=1))
            store.save(edited)
            store.createNew(Doc("variant",1,setOf(hash),"separate scene"))
            store.rememberSelection("study")
            val files=listOf("projects/study/project.json","projects/study/project.json.bak","projects/variant/project.json","active-project")
            val unchanged=files.associateWith { File(root,it).readBytes() }
            requireNotNull(store.resolve(hash)).writeText("damaged")
            check(store.resolve(hash)==null)
            store.restoreOriginal(original.inputStream(),hash,original.size.toLong()) { stage ->
                check(stage.readBytes().contentEquals(original))
                check(store.resolve(hash)==null) // Nothing published until inspection succeeds.
            }.use { relinked ->
                check(relinked.hash==hash && relinked.bytes==original.size.toLong())
                check(requireNotNull(store.resolve(hash)).readBytes().contentEquals(original))
            }
            check(unchanged.all { (path,content)->content.contentEquals(File(root,path).readBytes()) })
            check(store.load("study")==ProjectStorage.Loaded.Found(edited,false))
            check(File(root,"media/.staging").listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun wrongOrFailedRelinkNeverDecodesMismatchedBytesOrPublishesASecondBlob() {
        val root=Files.createTempDirectory("media-relink-reject").toFile()
        val original="stored".toByteArray()
        try {
            val store=ProjectStorage(root,Codec)
            val hash=store.ingest(original.inputStream(),20){}.use { it.hash }
            store.createNew(Doc("project",1,setOf(hash)))
            val blob=requireNotNull(store.resolve(hash)).apply { writeText("damaged") }
            for (wrong in listOf("", "short", "differ", "long content")) {
                var inspected=false
                val result=runCatching { store.restoreOriginal(wrong.byteInputStream(),hash,original.size.toLong()) { inspected=true } }
                check(!inspected && result.exceptionOrNull() is ProjectStorage.OriginalMediaMismatch)
            }
            check(runCatching { store.restoreOriginal(original.inputStream(),hash,original.size.toLong()) { error("decode rejected") } }.isFailure)
            check(runCatching { store.restoreOriginal(original.inputStream(),hash,original.size.toLong()) { it.writeText("forged") } }.isFailure)
            check(blob.readText()=="damaged")
            check(File(root,"media").listFiles()!!.filter { it.isFile } == listOf(blob))
            check(File(root,"media/.staging").listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun restoreAnAbsentBlobButNeverReplaceANonRegularPathOrRewriteValidBytes() {
        val root=Files.createTempDirectory("media-relink-absent").toFile()
        val original="no replacements".toByteArray()
        try {
            val store=ProjectStorage(root,Codec)
            val hash=store.ingest(original.inputStream(),20){}.use { it.hash }
            store.createNew(Doc("project",1,setOf(hash)))
            val blob=requireNotNull(store.resolve(hash))
            check(blob.delete() && blob.mkdir())
            val child=File(blob,"leave.txt").apply { writeText("keep") }
            check(runCatching { store.restoreOriginal(original.inputStream(),hash,original.size.toLong()){} }.isFailure)
            check(child.readText()=="keep")
            check(child.delete() && blob.delete())
            store.restoreOriginal(original.inputStream(),hash,original.size.toLong()){}.close()
            check(requireNotNull(store.resolve(hash)).readBytes().contentEquals(original))
            check(blob.setLastModified(20_000))
            val mtime=blob.lastModified()
            store.restoreOriginal(original.inputStream(),hash,original.size.toLong()){}.close()
            check(blob.lastModified()==mtime)
            check(File(root,"media/.staging").listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun atomicRecoveryMediaAndEnumeration(){
    var n=0
    fun checkThat(value:Boolean){check(value);n++}
    fun reject(block:()->Unit){checkThat(runCatching(block).isFailure)}
    val root=Files.createTempDirectory("s2-check").toFile()
    try {
        val s=ProjectStorage(root,Codec)
        val a=s.ingest("media".byteInputStream(),50){check(it.length()==5L)}
        val b=s.ingest("media".byteInputStream(),50){}
        checkThat(a.hash==b.hash); checkThat(a.bytes==5L)
        val h=a.hash; val media=requireNotNull(s.resolve(h)); media.setLastModified(1)
        checkThat(s.collect(100,0).deleted==0)
        s.save(Doc("one",1,setOf(h))); s.save(Doc("two",1,setOf(h)))
        checkThat(s.listIds()==listOf("one","two"))
        a.close();a.close();b.close()
        checkThat(s.collect(100,0).deleted==0)
        s.save(Doc("one",2,setOf(h),"next")); reject{s.save(Doc("one",1,setOf(h)))}
        reject{s.save(Doc("one",2,setOf(h),"different"))}
        val primary=File(root,"projects/one/project.json"); primary.writeText("broken")
        val recovered=s.load("one") as ProjectStorage.Loaded.Found
        checkThat(recovered.recovered && recovered.value.revision==1L)
        checkThat(s.collect(100,0).blocked)
        s.save(Doc("one",3,setOf(h),"repair")); checkThat((s.load("one") as ProjectStorage.Loaded.Found).value.revision==3L)
        s.delete("one"); checkThat(s.collect(100,0).deleted==0)
        val pin=s.lease(setOf(h));s.delete("two");checkThat(s.collect(100,0).deleted==0);pin.close()
        checkThat(s.collect(100,0).deleted==1);checkThat(s.resolve(h)==null)
        reject{s.ingest(ByteArray(10).inputStream(),9){}}
        reject{s.ingest(byteArrayOf().inputStream(),9){}}
        reject{s.ingest("bad".byteInputStream(),9){error("invalid")}}
        checkThat(File(root,"media/.staging").listFiles()!!.isEmpty())
        val x=s.ingest("hello".byteInputStream(),20){}; val f=requireNotNull(s.resolve(x.hash)); f.writeText("world")
        checkThat(s.resolve(x.hash)==null);reject{s.ingest("hello".byteInputStream(),20){}};x.close()
        reject{s.save(Doc("never-created",1,setOf("0".repeat(64))))}
        checkThat(!File(root,"projects/never-created").exists())
        reject{s.ingest("abc".byteInputStream(),20){it.writeText("def")}}
        val futureBackup=File(root,"projects/backup-future").apply{mkdir()}
        File(futureBackup,"project.json").writeText("1|backup-future|1||scene")
        File(futureBackup,"project.json.bak").writeText("99|backup-future|2||scene")
        reject{s.save(Doc("backup-future",1,emptySet()))}
        reject{s.delete("backup-future")}
        val future=File(root,"projects/future").apply{mkdir()};File(future,"project.json").writeText("99|future|1||scene")
        checkThat(s.load("future")==ProjectStorage.Loaded.Unsupported(99));reject{s.save(Doc("future",2,emptySet()))}
        checkThat(s.collect(100,0).blocked); reject{s.delete("future")};reject{s.load("../escape")}
        checkThat(s.load("missing")==ProjectStorage.Loaded.Missing)
        val noBackup=File(root,"projects/corrupt").apply{mkdir()};File(noBackup,"project.json").writeText("bad")
        checkThat(s.load("corrupt") is ProjectStorage.Loaded.Corrupt)
        println("$n storage assertions passed")
    } finally {root.deleteRecursively()}
}

}
