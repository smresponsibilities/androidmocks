package com.androidmocks.app

import com.androidmocks.model.*
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Strict schema v1/v2/v3/v4/v5/v6/v7. Android's built-in JSON reader; no external dependencies.
 * Unknown keys are refused, including nested media fields, so GC cannot ignore references.
 */
internal object ProjectJson : ProjectStorage.Codec<ProjectDocument> {
    const val VERSION = 7
    override fun id(value: ProjectDocument) = value.projectId
    override fun revision(value: ProjectDocument) = value.revision
    override fun media(value: ProjectDocument) = value.mediaHashes
    private fun doubles(values: DoubleArray) = JSONArray().apply { values.forEach { put(it) } }
    private fun rig(r: CameraRig): JSONArray {
        val q = r.orientation
        return doubles(doubleArrayOf(r.target.x,r.target.y,r.target.z,q.x,q.y,q.z,q.w,r.distanceMeters,r.verticalFovDegrees))
    }
    override fun encode(value: ProjectDocument): ByteArray {
        val s = value.scene
        val media = value.screenMedia?.let {
            JSONObject().put("sha256",it.sha256).put("mimeType",it.mimeType)
                .put("width",it.width).put("height",it.height).put("byteSize",it.byteSize)
        } ?: JSONObject.NULL
        val latest=s.shadowPlacement!=ShadowPlacement.AUTO || s.focusDistanceMeters!=null
        val extended=latest || s.lightAim!=null || (s.customBackgroundRgb!=null && s.background.gradient)
        val version=if(latest) VERSION else if(extended) 6 else if(value.recording==null) 4 else 5
        val manifest = JSONObject().put("schemaVersion",version).put("projectId",value.projectId)
            .put("revision",value.revision).put("device",s.device.name)
            .put("canvasWidth",s.canvas.width).put("canvasHeight",s.canvas.height).put("durationUs",s.durationUs)
            .put("rig",rig(requireNotNull(s.studioRig))).put("background",s.background.name)
            .put("customBackgroundRgb",s.customBackgroundRgb ?: JSONObject.NULL).put("glare",s.glare.name)
            .put("lighting",s.lighting.name).put("contactShadows",s.contactShadows).put("focus",s.focus.name)
            .put("motion",s.motion?.let { doubles(it.encode()) } ?: JSONObject.NULL)
            .put("finish",s.finish.name).put("motionIndex",value.motionIndex).put("screenMedia",media).put("screenFit",value.screenFit)
        value.recording?.let {
            manifest.put("recording",JSONObject().put("sha256",it.sha256)
                .put("byteSize",it.byteSize).put("width",it.width).put("height",it.height)
                .put("rotation",it.rotation).put("colorTransfer",it.colorTransfer ?: JSONObject.NULL)
                .put("originUs",it.originUs).put("durationUs",it.durationUs)
                .put("sampleCount",it.sampleCount).put("trimStartUs",it.trimStartUs)
                .put("trimEndUs",it.trimEndUs))
        }
        if(extended) {
            if(value.recording==null) manifest.put("recording",JSONObject.NULL)
            manifest.put("lightAim",s.lightAim?.let {
                JSONObject().put("azimuth",it.azimuth).put("elevation",it.elevation)
            } ?: JSONObject.NULL)
        }
        if(latest) manifest.put("shadowPlacement",s.shadowPlacement.name)
            .put("focusDistanceMeters",s.focusDistanceMeters ?: JSONObject.NULL)
        return manifest.toString().toByteArray(Charsets.UTF_8)
    }
    private fun keys(obj: JSONObject, vararg expected: String) {
        require(obj.keys().asSequence().toSet() == expected.toSet()) { "Unknown or missing project fields" }
    }
    private fun string(obj: JSONObject, key: String) = obj.get(key) as? String ?: error("Expected string: $key")
    private fun integer(obj: JSONObject, key: String, min: Long, max: Long): Long {
        // Android JSONTokener parses integral literals as Integer or Long. Reject all floating and string coercions.
        val raw = obj.get(key)
        require(raw is Int || raw is Long) { "Expected integer: $key" }
        return (raw as Number).toLong().also { require(it in min..max) }
    }
    private fun array(obj: JSONObject, key: String, max: Int): DoubleArray {
        val a = obj.get(key) as? JSONArray ?: error("Expected array: $key")
        require(a.length() in 1..max)
        return DoubleArray(a.length()) { i ->
            val n = a.get(i) as? Number ?: error("Expected number at $key/$i")
            n.toDouble().also { require(it.isFinite()) }
        }
    }
    override fun decode(bytes: ByteArray): ProjectDocument {
        require(bytes.size in 1..512*1024)
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        val tokener = JSONTokener(text)
        val o = tokener.nextValue() as? JSONObject ?: error("Expected project object")
        require(tokener.nextClean() == '\u0000') { "Trailing JSON content" }
        val version = integer(o,"schemaVersion",1,Int.MAX_VALUE.toLong()).toInt()
        if (version > VERSION) throw ProjectStorage.FutureSchema(version)
        val fields = arrayOf("schemaVersion","projectId","revision","device","canvasWidth","canvasHeight","durationUs","rig",
            "background","lighting","contactShadows","focus","motion","motionIndex","screenMedia","screenFit")
        keys(o, *(when(version) {
            1 -> fields
            2 -> fields + "finish"
            3 -> fields + arrayOf("finish","customBackgroundRgb")
            4 -> fields + arrayOf("finish","customBackgroundRgb","glare")
            5 -> fields + arrayOf("finish","customBackgroundRgb","glare","recording")
            6 -> fields + arrayOf("finish","customBackgroundRgb","glare","recording","lightAim")
            else -> fields + arrayOf("finish","customBackgroundRgb","glare","recording","lightAim","shadowPlacement","focusDistanceMeters")
        }))
        val a = array(o,"rig",9)
        require(a.size == 9)
        val r = CameraRig(Vec3(a[0],a[1],a[2]),Rotation(a[3],a[4],a[5],a[6]),a[7],a[8])
        val timeline = if (o.isNull("motion")) null else MotionTimeline.decode(array(o,"motion",1+MotionTimeline.MAX_KEYFRAMES*15))
        val aim=if(version<6 || o.isNull("lightAim")) null else {
            val value=o.get("lightAim") as? JSONObject ?: error("Expected light aim object")
            keys(value,"azimuth","elevation")
            LightAim(integer(value,"azimuth",0,359).toInt(),integer(value,"elevation",-15,75).toInt())
        }
        val focusDistance=if(version<7 || o.isNull("focusDistanceMeters")) null else {
            (o.get("focusDistanceMeters") as? Number ?: error("Expected numeric focus distance")).toDouble().also {require(it in .05..3.0)}
        }
        val s = Scene(lightAim=aim,shadowPlacement=if(version<7) ShadowPlacement.AUTO else ShadowPlacement.valueOf(string(o,"shadowPlacement")),focusDistanceMeters=focusDistance,canvas=CanvasSize(integer(o,"canvasWidth",1,8192).toInt(),integer(o,"canvasHeight",1,8192).toInt()),
            durationUs=integer(o,"durationUs",0,MotionTimeline.MAX_DURATION_US),
            device=StudioDevice.valueOf(string(o,"device")),background=StudioBackground.valueOf(string(o,"background")),
            lighting=StudioLighting.valueOf(string(o,"lighting")),contactShadows=o.get("contactShadows") as? Boolean ?: error("Expected shadows boolean"),
            focus=StudioFocus.valueOf(string(o,"focus")),motion=timeline,
            finish=if(version == 1) StudioFinish.TITANIUM else StudioFinish.valueOf(string(o,"finish")),
            customBackgroundRgb=if(version<3 || o.isNull("customBackgroundRgb")) null else integer(o,"customBackgroundRgb",0,0xffffff).toInt(),
            glare=if(version<4) StudioGlare.OFF else StudioGlare.valueOf(string(o,"glare"))).withStudioRig(r)
        val m = if (o.isNull("screenMedia")) null else {
            val mo = o.get("screenMedia") as? JSONObject ?: error("Expected media object")
            keys(mo,"sha256","mimeType","width","height","byteSize")
            ProjectMedia(string(mo,"sha256"),string(mo,"mimeType"),integer(mo,"width",1,2048).toInt(),
                integer(mo,"height",1,2048).toInt(),integer(mo,"byteSize",1,50L*1024*1024))
        }
        val recording = if(version<5 || (version>=6 && o.isNull("recording"))) null else {
            val ro=o.get("recording") as? JSONObject ?: error("Expected recording object")
            keys(ro,"sha256","byteSize","width","height","rotation","colorTransfer","originUs",
                "durationUs","sampleCount","trimStartUs","trimEndUs")
            ProjectRecording(string(ro,"sha256"),integer(ro,"byteSize",1,200L*1024*1024),
                integer(ro,"width",1,4096).toInt(),integer(ro,"height",1,4096).toInt(),
                integer(ro,"rotation",0,270).toInt(),
                if(ro.isNull("colorTransfer")) null else integer(ro,"colorTransfer",0,3).toInt(),
                integer(ro,"originUs",0,Long.MAX_VALUE),
                integer(ro,"durationUs",1,RecordingTimeline.MAX_DURATION_US),
                integer(ro,"sampleCount",1,RecordingTimeline.MAX_SAMPLES.toLong()).toInt(),
                integer(ro,"trimStartUs",0,RecordingTimeline.MAX_DURATION_US),
                integer(ro,"trimEndUs",1,RecordingTimeline.MAX_DURATION_US))
        }
        return ProjectDocument(string(o,"projectId"),integer(o,"revision",0,Long.MAX_VALUE-1),s,m,
            string(o,"screenFit"),integer(o,"motionIndex",0,MotionTimeline.MAX_KEYFRAMES.toLong()-1).toInt(),recording)
    }
}
