package com.androidmocks.app

import com.androidmocks.model.*
import org.json.JSONObject
import org.junit.Assert.*
import java.io.File

/** Invoke inside existing native Studio integration suite, not a new workflow. */
internal fun checkProjectJson(root: File) {
    checkDualStagePersistence(root)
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
        legacy.remove("stillExport")
        legacy.remove("savedPoses")
        legacy.remove("finish")
        legacy.remove("customBackgroundRgb")
        legacy.remove("glare")
        val v2=JSONObject(String(bytes,Charsets.UTF_8)).put("schemaVersion",2)
        v2.remove("stillExport")
        v2.remove("savedPoses")
        v2.remove("customBackgroundRgb")
        v2.remove("glare")
        val v3=JSONObject(String(bytes,Charsets.UTF_8)).put("schemaVersion",3)
        v3.remove("stillExport")
        v3.remove("savedPoses")
        v3.remove("glare")
        val v4=JSONObject(String(bytes,Charsets.UTF_8)).put("schemaVersion",4)
        v4.remove("stillExport")
        v4.remove("savedPoses")
        assertEquals(snapshot,ProjectJson.decode(v4.toString().toByteArray()))
        val v5=JSONObject(String(bytes,Charsets.UTF_8)).put("schemaVersion",5)
        v5.remove("stillExport")
        assertEquals(snapshot,ProjectJson.decode(v5.toString().toByteArray()))
        val recipe = StillExportRecipe(StillAspect.STORY,2048,StillFormat.JPEG,false)
        val withRecipe = snapshot.edit(stillExport=recipe)
        assertEquals(withRecipe,ProjectJson.decode(ProjectJson.encode(withRecipe)))
        val v6=JSONObject(String(ProjectJson.encode(withRecipe),Charsets.UTF_8)).put("schemaVersion",6)
        assertEquals(withRecipe,ProjectJson.decode(v6.toString().toByteArray()))
        val anchored=withRecipe.edit(screenFit="COVER_END")
        assertEquals(anchored,ProjectJson.decode(ProjectJson.encode(anchored)))
        assertTrue(runCatching {
            ProjectJson.decode(v6.put("screenFit","COVER_END").toString().toByteArray())
        }.isFailure)
        val fork = withRecipe.fork("fresh-layout",false)
        assertEquals(recipe,ProjectJson.decode(ProjectJson.encode(fork)).stillExport)
        assertTrue(fork.mediaHashes.isEmpty())
        val named=snapshot.edit(scene=snapshot.scene.copy(poses=PoseShelf.Empty.save("Studio hero",rig)))
        assertEquals(named,ProjectJson.decode(ProjectJson.encode(named)))
        assertEquals(snapshot,ProjectJson.decode(v3.toString().toByteArray()))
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
        reject { it.remove("stillExport") }
        reject { it.put("stillExport",JSONObject.NULL) }
        reject { it.getJSONObject("stillExport").put("longEdge",1200) }
        reject { it.getJSONObject("stillExport").put("longEdge","1440") }
        reject { it.getJSONObject("stillExport").put("aspect","unrecognized") }
        reject { it.getJSONObject("stillExport").put("transparent","false") }
        reject { it.getJSONObject("stillExport").put("format","JPEG") } // default transparency is true
        reject { it.getJSONObject("stillExport").put("destination","content://untrusted") }
        reject { it.remove("savedPoses") }
        reject { it.put("savedPoses", JSONObject.NULL) }
        fun corruptPose(edit:(JSONObject)->Unit) {
            val doc=JSONObject(String(ProjectJson.encode(named),Charsets.UTF_8)).apply(edit)
            assertTrue(runCatching { ProjectJson.decode(doc.toString().toByteArray()) }.isFailure)
        }
        corruptPose { it.getJSONArray("savedPoses").getJSONObject(0).put("uri","unsupported") }
        corruptPose { it.getJSONArray("savedPoses").getJSONObject(0).getJSONArray("rig").put(7,-1) }
        corruptPose { val poses=it.getJSONArray("savedPoses"); poses.put(poses.getJSONObject(0)) }
        corruptPose { it.getJSONArray("savedPoses").getJSONObject(0).put("name"," Untrimmed") }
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
        storage.save(withRecipe)
        storage.save(withRecipe.edit(screenFit="CONTAIN",stillExport=StillExportRecipe()))
        File(root,"projects/project-1/project.json").writeText("{broken")
        val recovered=storage.load("project-1") as ProjectStorage.Loaded.Found
        assertEquals(withRecipe,recovered.value)
        assertEquals(recipe,recovered.value.stillExport)
        assertTrue(recovered.recovered)
        assertTrue(storage.collect(graceMs=0).blocked)
    }
}
