package com.androidmocks.app

import com.androidmocks.model.ScreenFit
import com.androidmocks.model.StudioDevice
import com.androidmocks.model.StudioFinish
import org.json.JSONObject
import org.junit.Assert.*
import java.io.DataInputStream
import java.io.File
import java.io.IOException

/** The exact Android codec and filesystem path, with two distinct synthetic blob identities. */
internal fun checkDualStagePersistence(parent: File) {
    val root=File(parent,"dual-stage-test")
    val storage=ProjectStorage(root,ProjectJson)
    fun put(text:String):ProjectMedia = storage.ingest(text.byteInputStream(),1024){}.use {
        ProjectMedia(it.hash,"image/png",100,200,it.bytes)
    }
    val oldScreen=put("v7 archived screen")
    val phone=put("phone original screen")
    val tablet=put("distinct tablet screen")
    val current=ProjectDocument.empty("dual").edit(screenMedia=oldScreen)
    storage.createNew(current)
    val doc=File(root,"projects/dual/project.json")
    val bak=File(root,"projects/dual/project.json.bak")
    val archive=File(root,"projects/dual/before-stage-v1")
    // Real v7 codec accepts legacy formatting. Preserve the original bytes,
    // not just a byte-equivalent re-encoding of the same data model.
    fun v7(value:ProjectDocument):ByteArray {
        val json=JSONObject(ProjectJson.encode(value).decodeToString())
        assertEquals(7,json.getInt("schemaVersion"))
        assertFalse(json.has("stageCompanion"))
        return ("\n " + json.toString(2) + "\n").encodeToByteArray()
    }
    val previousBytes=v7(current)
    doc.writeBytes(previousBytes)
    val primary=current.edit(screenMedia=phone,screenFit="COVER_END")
    storage.save(primary,existingOnly=true)
    val originalBytes=v7(primary)
    doc.writeBytes(originalBytes)
    storage.rememberSelection(primary.projectId)
    assertArrayEquals(previousBytes,bak.readBytes())
    assertEquals(ProjectStorage.Loaded.Found(primary,false),storage.load("dual"))
    assertArrayEquals(originalBytes,doc.readBytes())
    assertFalse(archive.exists())

    val companion=StageCompanion(StudioDevice.TABLET,StudioFinish.WARM_SAND,ScreenFit.CONTAIN,tablet)
    val dual=primary.edit(stageCompanion=companion)
    fun rejectWithoutChange(attempt: () -> Unit) {
        assertTrue(runCatching(attempt).isFailure)
        assertArrayEquals(originalBytes,doc.readBytes())
        assertArrayEquals(previousBytes,bak.readBytes())
        assertFalse(archive.exists())
        assertEquals("dual",storage.selectedId())
    }
    rejectWithoutChange { storage.save(dual.edit(stageCompanion=companion.copy(screenMedia=tablet.copy(byteSize=tablet.byteSize+1))),true) }
    rejectWithoutChange { storage.save(dual.edit(stageCompanion=companion.copy(screenMedia=tablet.copy(sha256="0".repeat(64)))),true) }
    rejectWithoutChange { storage.save(dual.edit(stageCompanion=companion.copy(screenMedia=phone.copy(width=101))),true) }
    val oldBlob=requireNotNull(storage.resolve(phone.sha256))
    val phoneBytes=oldBlob.readBytes()
    assertTrue(oldBlob.delete())
    rejectWithoutChange { storage.save(dual,true) }
    storage.restoreOriginal(phoneBytes.inputStream(),phone.sha256,phone.byteSize){}.close()
    assertArrayEquals(phoneBytes,storage.resolve(phone.sha256)?.readBytes())

    storage.save(dual,existingOnly=true)
    assertEquals(8,JSONObject(doc.readText()).getInt("schemaVersion"))
    assertArrayEquals(originalBytes,bak.readBytes())
    DataInputStream(archive.inputStream()).use { input ->
        fun bytes()=ByteArray(input.readInt()).also { input.readFully(it) }
        assertArrayEquals(originalBytes,bytes())
        assertArrayEquals(previousBytes,bytes())
        assertEquals(-1,input.read())
    }
    val archiveBytes=archive.readBytes()
    val restarted=ProjectStorage(root,ProjectJson)
    assertEquals(ProjectStorage.Loaded.Found(dual,false),restarted.load("dual"))
    assertEquals(setOf(phone.sha256,tablet.sha256),dual.mediaHashes)
    assertEquals(primary.scene,dual.scene)
    assertEquals(dual.mediaHashes,dual.fork("full-dual-copy",true).mediaHashes)
    assertTrue(dual.fork("safe-layout-copy",false).mediaHashes.isEmpty())
    assertEquals(companion.copy(screenMedia=null),dual.fork("safe-layout-copy",false).stageCompanion)
    assertEquals(0,restarted.collect(System.currentTimeMillis()+10_000,0).deleted)

    // Updating only the companion never swaps or erases the primary; GC honors
    // backups until they rotate, plus both protected pre-migration generations.
    val substitute=put("tablet replacement")
    val replaced=dual.edit(stageCompanion=companion.copy(screenMedia=substitute))
    restarted.save(replaced,true)
    assertEquals(phone,(restarted.load("dual") as ProjectStorage.Loaded.Found).value.screenMedia)
    assertNotNull(restarted.resolve(tablet.sha256))
    assertEquals(0,restarted.collect(System.currentTimeMillis()+10_000,0).deleted)
    val released=replaced.edit(screenFit="CONTAIN")
    restarted.save(released,true)
    assertEquals(1,restarted.collect(System.currentTimeMillis()+10_000,0).deleted)
    assertNull(restarted.resolve(tablet.sha256))
    assertNotNull(restarted.resolve(oldScreen.sha256))
    assertNotNull(restarted.resolve(phone.sha256))
    assertNotNull(restarted.resolve(substitute.sha256))
    assertArrayEquals(archiveBytes,archive.readBytes())

    val good=doc.readBytes()
    val priorCandidate=bak.readBytes()
    // An otherwise-newer single-slot save from a stale writer must not erase slot two.
    assertTrue(runCatching { restarted.save(released.edit(stageCompanion=null),true) }.exceptionOrNull() is IOException)
    assertArrayEquals(good,doc.readBytes())
    assertArrayEquals(priorCandidate,bak.readBytes())
    fun invalid(edit:(JSONObject)->Unit) {
        val json=JSONObject(good.decodeToString()).apply(edit)
        assertTrue(runCatching { ProjectJson.decode(json.toString().encodeToByteArray()) }.isFailure)
    }
    invalid { it.remove("stageCompanion") }
    invalid { it.put("stageCompanion",JSONObject.NULL) }
    invalid { it.getJSONObject("stageCompanion").put("screenFit","UNKNOWN") }
    invalid { it.getJSONObject("stageCompanion").getJSONObject("screenMedia").put("uri","content://not-stored") }
    val duplicates=good.decodeToString().replace("\"stageCompanion\":", "\"stageCompanion\":null,\"stageCompanion\":")
    assertNotEquals(good.decodeToString(),duplicates)
    assertTrue(runCatching { ProjectJson.decode(duplicates.encodeToByteArray()) }.isFailure)

    val future=JSONObject(good.decodeToString()).put("schemaVersion",9).toString()
    val backupBefore=bak.readBytes()
    doc.writeText(future)
    assertEquals(ProjectStorage.Loaded.Unsupported(9),restarted.load("dual"))
    assertTrue(runCatching { restarted.save(released.edit(screenFit="COVER"),true) }.exceptionOrNull() is IOException)
    assertTrue(restarted.collect(System.currentTimeMillis()+10_000,0).blocked)
    assertArrayEquals(backupBefore,bak.readBytes())
    assertArrayEquals(archiveBytes,archive.readBytes())
    assertEquals(future,doc.readText())

    checkSharedHashUnlink(File(parent,"shared-slot-test"))
}

private fun checkSharedHashUnlink(root:File) {
    val storage=ProjectStorage(root,ProjectJson)
    fun put(text:String):ProjectMedia = storage.ingest(text.byteInputStream(),1024){}.use {
        ProjectMedia(it.hash,"image/png",100,200,it.bytes)
    }
    val archived=put("pre-stage image")
    val shared=put("same bytes in both slots")
    val original=ProjectDocument.empty("shared").edit(screenMedia=archived)
    val companion=StageCompanion(StudioDevice.TABLET,StudioFinish.WARM_SAND,ScreenFit.CONTAIN,null)
    storage.createNew(original)
    val staged=original.edit(stageCompanion=companion)
    storage.save(staged,existingOnly=true)
    val both=staged.edit(screenMedia=shared,stageCompanion=companion.copy(screenMedia=shared))
    storage.save(both,existingOnly=true)
    val leftOnly=both.edit(stageCompanion=companion)
    storage.save(leftOnly,existingOnly=true)

    // Rotate the backup away from the two-slot reference to prove that
    // primary-slot ownership alone keeps the exact bytes.
    val rotated=leftOnly.edit(screenFit="COVER")
    storage.save(rotated,existingOnly=true)
    val reopened=ProjectStorage(root,ProjectJson)
    fun collect() = reopened.collect(System.currentTimeMillis()+10_000,0)
    val loaded=(reopened.load("shared") as ProjectStorage.Loaded.Found).value
    assertEquals(shared,loaded.screenMedia)
    assertNull(loaded.stageCompanion?.screenMedia)
    val expected=requireNotNull(reopened.resolve(shared.sha256)).readBytes()
    assertFalse(collect().blocked)
    assertArrayEquals(expected,reopened.resolve(shared.sha256)?.readBytes())

    val noScreen=rotated.edit(screenMedia=null)
    reopened.save(noScreen,existingOnly=true)
    assertFalse(collect().blocked)
    assertArrayEquals(expected,reopened.resolve(shared.sha256)?.readBytes()) // last-good backup
    reopened.lease(setOf(shared.sha256)).use {
        val retainNone=noScreen.edit(screenFit="CONTAIN")
        reopened.save(retainNone,existingOnly=true)
        assertFalse(collect().blocked)
        assertArrayEquals(expected,reopened.resolve(shared.sha256)?.readBytes()) // active snapshot pin
    }
    assertEquals(1,collect().deleted)
    assertNull(reopened.resolve(shared.sha256))
    assertNotNull(reopened.resolve(archived.sha256)) // exact rollback archive still names it
}
