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
    @Test fun failedProviderCloseReleasesRealMediaPin() {
        val root=Files.createTempDirectory("provider-close-fault").toFile()
        try {
            val storage=ProjectStorage(root,Codec)
            val referenced=storage.ingest("keep".byteInputStream(),50) {}
            storage.save(Doc("one",1,setOf(referenced.hash)))
            referenced.close()
            val failure=java.io.IOException("Injected provider close failure")
            val input=object:java.io.ByteArrayInputStream("abandoned".toByteArray()) {
                override fun close() { throw failure }
            }
            var promoted:String?=null
            val result=runCatching {
                withOwnedImport({input}) { stream ->
                    storage.ingest(stream,50) {}.also { promoted=it.hash }
                }
            }
            check(result.exceptionOrNull()===failure)
            val abandoned=requireNotNull(promoted)
            check(File(root,"media/.staging").listFiles()!!.isEmpty())
            check(requireNotNull(storage.resolve(abandoned)).setLastModified(1))
            check(requireNotNull(storage.resolve(referenced.hash)).setLastModified(1))
            check(storage.collect(100,0)==ProjectStorage.Collection(1,false))
            check(storage.resolve(abandoned)==null)
            check(storage.resolve(referenced.hash)!=null)
            check(storage.load("one")==ProjectStorage.Loaded.Found(Doc("one",1,setOf(referenced.hash)),false))
            // Same input can be imported again without a retained failed lease.
            withOwnedImport({"abandoned".byteInputStream()}) { storage.ingest(it,50) {} }.use { retry ->
                check(retry.hash==abandoned)
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun failedSelectionWriteRetainsPriorPointerAndManifests() {
        val root=Files.createTempDirectory("selection-space-fault").toFile()
        try {
            var fail=false
            val injected=java.io.IOException("Injected ENOSPC during selection")
            val storage=ProjectStorage(root,Codec) { temp,bytes ->
                if(fail) {
                    temp.writeBytes(bytes.copyOf(1))
                    throw injected
                }
                java.io.FileOutputStream(temp).use { out -> out.write(bytes); out.fd.sync() }
            }
            val first=Doc("one",1,emptySet())
            val second=Doc("two",1,emptySet())
            storage.save(first)
            storage.save(second)
            storage.rememberSelection("one")
            fail=true
            check(runCatching { storage.rememberSelection("two") }.exceptionOrNull()===injected)
            val reopened=ProjectStorage(root,Codec)
            check(reopened.selectedId()=="one")
            check(reopened.load("one")==ProjectStorage.Loaded.Found(first,false))
            check(reopened.load("two")==ProjectStorage.Loaded.Found(second,false))
            check(root.walkTopDown().none { it.name.startsWith("manifest-") && it.name.endsWith(".tmp") })
            fail=false
            storage.rememberSelection("two")
            check(ProjectStorage(root,Codec).selectedId()=="two")
        } finally { root.deleteRecursively() }
    }

    @Test fun failedManifestWritesNeverReplaceCommittedProject() {
        val root = Files.createTempDirectory("manifest-space-fault").toFile()
        try {
            var writesUntilFailure = Int.MAX_VALUE
            val storage = ProjectStorage(root, Codec) { temp, bytes ->
                if (--writesUntilFailure == 0) {
                    temp.writeBytes(bytes.copyOf(bytes.size / 2))
                    throw java.io.IOException("Injected ENOSPC after partial write")
                }
                java.io.FileOutputStream(temp).use { out -> out.write(bytes); out.fd.sync() }
            }
            val first = Doc("one", 1, emptySet())
            storage.save(first)
            // The next two writes are the backup and the replacement primary.
            for (boundary in 1..2) {
                writesUntilFailure = boundary
                org.junit.Assert.assertThrows(java.io.IOException::class.java) {
                    storage.save(Doc("one", 2, emptySet(), "replacement"))
                }
                check(storage.load("one") == ProjectStorage.Loaded.Found(first, false))
                check(root.walkTopDown().none { it.name.startsWith("manifest-") && it.name.endsWith(".tmp") })
            }
            writesUntilFailure = 1
            org.junit.Assert.assertThrows(java.io.IOException::class.java) {
                storage.save(Doc("new", 1, emptySet()))
            }
            check(storage.load("new") == ProjectStorage.Loaded.Missing)
            check(root.listFiles()!!.none { it.name.startsWith("new-project-") })
            writesUntilFailure = Int.MAX_VALUE
            storage.save(Doc("one", 2, emptySet()))
            check(storage.load("one") == ProjectStorage.Loaded.Found(Doc("one", 2, emptySet()), false))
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
