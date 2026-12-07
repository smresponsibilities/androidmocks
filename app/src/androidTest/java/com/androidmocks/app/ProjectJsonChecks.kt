package com.androidmocks.app

import com.androidmocks.model.*
import org.json.JSONObject
import org.junit.Assert.*
import java.io.File

/** Invoke inside existing native Studio integration suite, not a new workflow. */
internal fun checkProjectJson(root: File) {
    val storage=ProjectStorage(root,ProjectJson)
    val imported=storage.ingest("synthetic-test-content".byteInputStream(),100){}
    imported.use {
        val media=ProjectMedia(imported.hash,"image/png",100,200,imported.bytes)
        val base=ProjectDocument.empty("project-1")
        val rig=StudioDevice.TABLET.homeRig().orbit(165.0,18.0).pan(.02,.03)
        val motion=MotionTimeline(listOf(MotionKeyframe(StudioDevice.TABLET.homeRig()),MotionKeyframe(rig)))
        val scene=Scene(device=StudioDevice.TABLET,background=StudioBackground.GRADIENT_MINT,
            lighting=StudioLighting.EDGE,focus=StudioFocus.SUBTLE,contactShadows=true,motion=motion,finish=StudioFinish.WARM_SAND).withStudioRig(rig)
        val snapshot=base.edit(scene=scene,screenMedia=media,screenFit="COVER",motionIndex=1)
        val bytes=ProjectJson.encode(snapshot)
        assertEquals(snapshot,ProjectJson.decode(bytes))
        // Schema 1 is the certified S2 format; migrate the missing finish to the original material.
        val legacy=JSONObject(String(bytes,Charsets.UTF_8)).put("schemaVersion",1)
        legacy.remove("finish")
        legacy.remove("customBackgroundRgb")
        legacy.remove("glare")
        val v2=JSONObject(String(bytes,Charsets.UTF_8)).put("schemaVersion",2)
        v2.remove("customBackgroundRgb")
        v2.remove("glare")
        val v3=JSONObject(String(bytes,Charsets.UTF_8)).put("schemaVersion",3)
        v3.remove("glare")
        assertEquals(snapshot,ProjectJson.decode(v3.toString().toByteArray()))
        val aimed=snapshot.edit(scene=snapshot.scene.copy(lightAim=LightAim(235,35)))
        val aimedBytes=ProjectJson.encode(aimed)
        assertEquals(6,JSONObject(String(aimedBytes,Charsets.UTF_8)).getInt("schemaVersion"))
        assertEquals(aimed,ProjectJson.decode(aimedBytes))
        val auto=snapshot.edit(scene=snapshot.scene.copy(background=StudioBackground.GRADIENT_SLATE,customBackgroundRgb=0x123456))
        assertEquals(auto,ProjectJson.decode(ProjectJson.encode(auto)))
        val invalidAim=JSONObject(String(aimedBytes,Charsets.UTF_8))
        invalidAim.getJSONObject("lightAim").put("azimuth",360)
        assertTrue(runCatching { ProjectJson.decode(invalidAim.toString().toByteArray()) }.isFailure)
        val positioned=snapshot.edit(scene=snapshot.scene.copy(shadowPlacement=ShadowPlacement.BEHIND,focusDistanceMeters=.42))
        val positionedBytes=ProjectJson.encode(positioned)
        assertEquals(7,JSONObject(String(positionedBytes,Charsets.UTF_8)).getInt("schemaVersion"))
        assertEquals(positioned,ProjectJson.decode(positionedBytes))
        val invalidDistance=JSONObject(String(positionedBytes,Charsets.UTF_8)).put("focusDistanceMeters",-1)
        assertTrue(runCatching { ProjectJson.decode(invalidDistance.toString().toByteArray()) }.isFailure)
        val glossy=snapshot.edit(scene=snapshot.scene.copy(glare=StudioGlare.CRISP))
        assertEquals(glossy,ProjectJson.decode(ProjectJson.encode(glossy)))
        assertEquals(snapshot,ProjectJson.decode(v2.toString().toByteArray()))
        val custom=snapshot.edit(scene=snapshot.scene.copy(background=StudioBackground.CHARCOAL,customBackgroundRgb=0x123456))
        assertEquals(custom,ProjectJson.decode(ProjectJson.encode(custom)))
        assertEquals(snapshot.copy(scene=snapshot.scene.copy(finish=StudioFinish.TITANIUM)),
            ProjectJson.decode(legacy.toString().toByteArray()))
        fun reject(edit:(JSONObject)->Unit) {
            val modified=JSONObject(String(bytes,Charsets.UTF_8)).apply(edit)
            assertTrue(runCatching { ProjectJson.decode(modified.toString().toByteArray()) }.isFailure)
        }
        reject { it.put("revision",1.5) }
        reject { it.put("screenFit","content://provider") }
        reject { it.put("device","UNKNOWN") }
        reject { it.put("finish","UNKNOWN") }
        reject { it.remove("finish") }
        reject { it.remove("glare") }
        reject { it.put("glare","UNKNOWN") }
        reject { it.remove("customBackgroundRgb") }
        reject { it.put("customBackgroundRgb",0x123456) }
        reject { it.put("background","CHARCOAL"); it.put("customBackgroundRgb",-1) }
        reject { it.put("background","CHARCOAL"); it.put("customBackgroundRgb",16777216) }
        reject { it.put("unknownField","unrecognized reference") }
        reject { it.getJSONObject("screenMedia").put("uri","content://provider") }
        reject { it.put("motionIndex",128) }
        reject { it.getJSONArray("rig").put(8,0) }
        val future=JSONObject(String(bytes,Charsets.UTF_8)).put("schemaVersion",99)
        assertEquals(99,(runCatching { ProjectJson.decode(future.toString().toByteArray()) }.exceptionOrNull() as ProjectStorage.FutureSchema).version)
        // Synthetic bytes exercise only storage/schema/GC, not recording admission.
        val recording=ProjectRecording(imported.hash,imported.bytes,720,1280,90,3,1000,100_000,4,
            trimStartUs=10_000,trimEndUs=90_000)
        val recordingProject=base.copy(projectId="video-project").edit(recording=recording)
        val recordingBytes=ProjectJson.encode(recordingProject)
        assertEquals(5,JSONObject(String(recordingBytes,Charsets.UTF_8)).getInt("schemaVersion"))
        assertEquals(4,JSONObject(String(bytes,Charsets.UTF_8)).getInt("schemaVersion"))
        assertEquals(recordingProject,ProjectJson.decode(recordingBytes))
        val invalidRecording=JSONObject(String(recordingBytes,Charsets.UTF_8))
        invalidRecording.getJSONObject("recording").put("uri","content://provider")
        assertTrue(runCatching { ProjectJson.decode(invalidRecording.toString().toByteArray()) }.isFailure)
        storage.save(recordingProject)
        assertEquals(recordingProject,(storage.load("video-project") as ProjectStorage.Loaded.Found).value)
        assertEquals(setOf(imported.hash),ProjectJson.media(recordingProject))
        storage.save(snapshot)
        storage.save(snapshot.edit(screenFit="CONTAIN"))
        File(root,"projects/project-1/project.json").writeText("{broken")
        val recovered=storage.load("project-1") as ProjectStorage.Loaded.Found
        assertEquals(snapshot,recovered.value)
        assertTrue(recovered.recovered)
        assertTrue(storage.collect(graceMs=0).blocked)
    }
}
