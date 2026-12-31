package com.androidmocks.app

import com.androidmocks.model.*
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Strict schemas v1–v12. Android's built-in JSON reader; no external dependencies.
 * Unknown keys are refused, including nested media fields, so GC cannot ignore references.
 */
internal object ProjectJson : ProjectStorage.Codec<ProjectDocument> {
    const val VERSION = 12
    private const val CINEMA_CUT_VERSION = 11
    private const val CINEMA_BLEND_VERSION = 10
    private const val THREE_DEVICE_VERSION = 9
    private const val TWO_DEVICE_VERSION = 8
    private const val LAST_SINGLE_DEVICE_VERSION = 7
    override fun id(value: ProjectDocument) = value.projectId
    override fun revision(value: ProjectDocument) = value.revision
    override fun media(value: ProjectDocument) = value.mediaHashes
    override fun archivesPreviousGeneration(previous:ProjectDocument,next:ProjectDocument) =
        previous.stageCompanion==null && next.stageCompanion!=null
    override fun allowsReplacement(previous:ProjectDocument,next:ProjectDocument) =
        (previous.stageCompanion==null || next.stageCompanion!=null) &&
            // All v9 projects originate as new projects or explicit copies. A
            // saved revision may neither lose a slot nor migrate in place.
            ((previous.stageThird!=null)==(next.stageThird!=null)) &&
            ((previous.stageCinema!=null)==(next.stageCinema!=null))
    override fun retainsSameMedia(previous: ProjectDocument,next: ProjectDocument,hash: String) =
        hash in next.mediaHashes &&
            (next.screenMedia?.sha256!=hash || next.screenMedia==previous.screenMedia) &&
            (next.stageCompanion?.screenMedia?.sha256!=hash ||
                next.stageCompanion.screenMedia==previous.stageCompanion?.screenMedia) &&
            (next.stageThird?.screenMedia?.sha256!=hash || next.stageThird.screenMedia==previous.stageThird?.screenMedia)
    override fun recoveryMediaLength(value:ProjectDocument,hash:String):Long? =
        (value.screenMedia?.takeIf { it.sha256==hash }
            ?: value.stageCompanion?.screenMedia?.takeIf { it.sha256==hash }
            ?: value.stageThird?.screenMedia?.takeIf { it.sha256==hash })?.byteSize
    private fun writeMedia(value: ProjectMedia?): Any = value?.let {
        JSONObject().put("sha256",it.sha256).put("mimeType",it.mimeType)
            .put("width",it.width).put("height",it.height).put("byteSize",it.byteSize)
    } ?: JSONObject.NULL
    private fun doubles(values: DoubleArray) = JSONArray().apply { values.forEach { put(it) } }
    private fun rig(r: CameraRig): JSONArray {
        val q = r.orientation
        return doubles(doubleArrayOf(r.target.x,r.target.y,r.target.z,q.x,q.y,q.z,q.w,r.distanceMeters,r.verticalFovDegrees))
    }
    private fun writeSlot(slot:StageCompanion)=JSONObject().put("device",slot.device.name)
        .put("finish",slot.finish.name).put("screenFit",slot.screenFit.name).put("screenMedia",writeMedia(slot.screenMedia))

    private fun writeCinema(track:StageCinemaTrack,version:Int):JSONObject {
        fun key(frame:StageCinemaKeyframe)=JSONObject().put("light",frame.light.name).put("blur",frame.blurPercent).apply {
            if(version==VERSION) put("direction",
                frame.direction?.let { doubles(doubleArrayOf(it.azimuthDeg.toDouble(),it.elevationDeg.toDouble())) }
                    ?: JSONObject.NULL)
        }
        return JSONObject().put("durationMs",track.durationMs).put("easing",track.easing.name)
            .put("start",key(track.start)).put("end",key(track.end))
    }
    override fun encode(value: ProjectDocument): ByteArray {
        val s = value.scene
        val recipe = value.stillExport
        val output = JSONObject().put("aspect",recipe.aspect.name).put("longEdge",recipe.longEdge)
            .put("format",recipe.format.name).put("transparent",recipe.transparent)
        val companion = value.stageCompanion
        require(s.lightDirection==null || companion!=null)
        val version = when {
            s.lightDirection!=null || value.stageCinema?.let { it.start.direction!=null || it.end.direction!=null }==true -> VERSION
            value.stageCinema?.hardCut==true -> CINEMA_CUT_VERSION
            value.stageCinema!=null -> CINEMA_BLEND_VERSION
            value.stageThird!=null -> THREE_DEVICE_VERSION
            companion!=null -> TWO_DEVICE_VERSION
            else -> LAST_SINGLE_DEVICE_VERSION
        }
        val manifest = JSONObject().put("schemaVersion",version).put("projectId",value.projectId)
            .put("revision",value.revision).put("device",s.device.name)
            .put("canvasWidth",s.canvas.width).put("canvasHeight",s.canvas.height).put("durationUs",s.durationUs)
            .put("rig",rig(requireNotNull(s.studioRig))).put("background",s.background.name)
            .put("customBackgroundRgb",s.customBackgroundRgb ?: JSONObject.NULL).put("glare",s.glare.name)
            .put("savedPoses", JSONArray().apply {
                s.poses.entries.forEach { pose -> put(JSONObject().put("name",pose.name).put("rig",rig(pose.rig))) }
            })
            .put("lighting",s.lighting.name).put("contactShadows",s.contactShadows).put("focus",s.focus.name)
            .put("motion",s.motion?.let { doubles(it.encode()) } ?: JSONObject.NULL)
            .put("finish",s.finish.name).put("motionIndex",value.motionIndex)
            .put("screenMedia",writeMedia(value.screenMedia)).put("screenFit",value.screenFit)
            .put("stillExport",output)
        companion?.let {
            manifest.put("stageCompanion",writeSlot(it))
        }
        value.stageThird?.let { manifest.put("stageThird",writeSlot(it)) }
        if(version==VERSION) {
            manifest.put("lightDirection",s.lightDirection?.let { doubles(doubleArrayOf(it.azimuthDeg.toDouble(),
                it.elevationDeg.toDouble())) } ?: JSONObject.NULL)
            if(value.stageThird==null) manifest.put("stageThird",JSONObject.NULL)
            if(value.stageCinema==null) manifest.put("stageCinema",JSONObject.NULL)
        }
        value.stageCinema?.let {
            if(value.stageThird==null) manifest.put("stageThird",JSONObject.NULL)
            manifest.put("stageCinema",writeCinema(it,version))
        }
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
    private fun readRig(obj: JSONObject): CameraRig {
        val values = array(obj,"rig",9)
        require(values.size == 9)
        return CameraRig(Vec3(values[0],values[1],values[2]),Rotation(values[3],values[4],values[5],values[6]),values[7],values[8])
    }
    private fun readShelf(obj: JSONObject): PoseShelf {
        val a = obj.get("savedPoses") as? JSONArray ?: error("Expected saved poses array")
        require(a.length() <= PoseShelf.LIMIT)
        return PoseShelf.restore(List(a.length()) { i ->
            val entry = a.get(i) as? JSONObject ?: error("Expected saved pose object")
            keys(entry,"name","rig")
            SavedPose(string(entry,"name"),readRig(entry))
        })
    }
    private fun readMedia(obj: JSONObject): ProjectMedia? {
        if(obj.isNull("screenMedia")) return null
        val mo = obj.get("screenMedia") as? JSONObject ?: error("Expected media object")
        keys(mo,"sha256","mimeType","width","height","byteSize")
        return ProjectMedia(string(mo,"sha256"),string(mo,"mimeType"),integer(mo,"width",1,2048).toInt(),
            integer(mo,"height",1,2048).toInt(),integer(mo,"byteSize",1,50L*1024*1024))
    }
    private fun readSlot(obj:JSONObject,key:String): StageCompanion {
        val companion = obj.get(key) as? JSONObject ?: error("Expected stage slot object")
        keys(companion,"device","finish","screenFit","screenMedia")
        return StageCompanion(StudioDevice.valueOf(string(companion,"device")),
            StudioFinish.valueOf(string(companion,"finish")),ScreenFit.valueOf(string(companion,"screenFit")),
            readMedia(companion))
    }
    private fun readDirection(obj:JSONObject,key:String):SceneLightDirection? {
        if(obj.isNull(key)) return null
        val raw=obj.getJSONArray(key)
        require(raw.length()==2)
        val az=(raw.get(0) as Number).toDouble()
        val el=(raw.get(1) as Number).toDouble()
        require(az in -180.0..180.0 && el in 5.0..85.0)
        return SceneLightDirection(az.toFloat(),el.toFloat())
    }
    private fun readCinema(obj:JSONObject,version:Int):StageCinemaTrack {
        val track=obj.get("stageCinema") as? JSONObject ?: error("Expected Cinema track object")
        keys(track,"durationMs","easing","start","end")
        fun key(name:String):StageCinemaKeyframe {
            val frame=track.get(name) as? JSONObject ?: error("Expected Cinema keyframe")
            if(version==VERSION) keys(frame,"light","blur","direction") else keys(frame,"light","blur")
            val direction=if(version==VERSION) readDirection(frame,"direction") else null
            return StageCinemaKeyframe(StudioLighting.valueOf(string(frame,"light")),integer(frame,"blur",0,100).toInt(),direction)
        }
        val duration=if(version==CINEMA_CUT_VERSION) integer(track,"durationMs",0,0)
            else if(version==VERSION) integer(track,"durationMs",0,StageCinemaTrack.MAX_DURATION_MS.toLong())
            else integer(track,"durationMs",StageCinemaTrack.MIN_DURATION_MS.toLong(),StageCinemaTrack.MAX_DURATION_MS.toLong())
        return StageCinemaTrack(key("start"),key("end"),duration.toInt(),
            StageCinemaEasing.valueOf(string(track,"easing")))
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
        // Stage manifests are private and app-owned, not an import format. The Android
        // parser accepts duplicate keys and other non-JSON spellings; never let
        // either hide a second slot reference from recovery or collection.
        if(version>=TWO_DEVICE_VERSION) require(o.toString()==text) { "Noncanonical stage manifest" }
        val fields = arrayOf("schemaVersion","projectId","revision","device","canvasWidth","canvasHeight","durationUs","rig",
            "background","lighting","contactShadows","focus","motion","motionIndex","screenMedia","screenFit")
        keys(o, *(when(version) {
            1 -> fields
            2 -> fields + "finish"
            3 -> fields + arrayOf("finish","customBackgroundRgb")
            4 -> fields + arrayOf("finish","customBackgroundRgb","glare")
            5 -> fields + arrayOf("finish","customBackgroundRgb","glare","savedPoses")
            6,7 -> fields + arrayOf("finish","customBackgroundRgb","glare","savedPoses","stillExport")
            TWO_DEVICE_VERSION -> fields + arrayOf("finish","customBackgroundRgb","glare","savedPoses","stillExport","stageCompanion")
            THREE_DEVICE_VERSION -> fields + arrayOf("finish","customBackgroundRgb","glare","savedPoses","stillExport","stageCompanion","stageThird")
            VERSION -> fields + arrayOf("finish","customBackgroundRgb","glare","savedPoses","stillExport","stageCompanion","stageThird","stageCinema","lightDirection")
            CINEMA_BLEND_VERSION,CINEMA_CUT_VERSION -> fields + arrayOf("finish","customBackgroundRgb","glare","savedPoses","stillExport","stageCompanion","stageThird","stageCinema")
            else -> error("Unsupported project version")
        }))
        val r = readRig(o)
        val timeline = if (o.isNull("motion")) null else MotionTimeline.decode(array(o,"motion",1+MotionTimeline.MAX_KEYFRAMES*15))
        val s = Scene(canvas=CanvasSize(integer(o,"canvasWidth",1,8192).toInt(),integer(o,"canvasHeight",1,8192).toInt()),
            durationUs=integer(o,"durationUs",0,MotionTimeline.MAX_DURATION_US),
            device=StudioDevice.valueOf(string(o,"device")),background=StudioBackground.valueOf(string(o,"background")),
            lighting=StudioLighting.valueOf(string(o,"lighting")),
            lightDirection=if(version==VERSION) readDirection(o,"lightDirection") else null,contactShadows=o.get("contactShadows") as? Boolean ?: error("Expected shadows boolean"),
            focus=StudioFocus.valueOf(string(o,"focus")),motion=timeline,
            finish=if(version == 1) StudioFinish.TITANIUM else StudioFinish.valueOf(string(o,"finish")),
            customBackgroundRgb=if(version<3 || o.isNull("customBackgroundRgb")) null else integer(o,"customBackgroundRgb",0,0xffffff).toInt(),
            poses=if(version<5) PoseShelf.Empty else readShelf(o),
            glare=if(version<4) StudioGlare.OFF else StudioGlare.valueOf(string(o,"glare"))).withStudioRig(r)
        val m = readMedia(o)
        val recipe = if (version<6) StillExportRecipe() else {
            val ro = o.get("stillExport") as? JSONObject ?: error("Expected still export object")
            keys(ro,"aspect","longEdge","format","transparent")
            StillExportRecipe(StillAspect.valueOf(string(ro,"aspect")),integer(ro,"longEdge",1080,2048).toInt(),
                StillFormat.valueOf(string(ro,"format")),ro.get("transparent") as? Boolean ?: error("Expected transparency boolean"))
        }
        val fit=ScreenFit.valueOf(string(o,"screenFit"))
        require(version>=7 || fit==ScreenFit.COVER || fit==ScreenFit.CONTAIN)
        return ProjectDocument(string(o,"projectId"),integer(o,"revision",0,ProjectDocument.MAX_REVISION),
            s.copy(screenFit=fit,stillExport=recipe),m,
            integer(o,"motionIndex",0,MotionTimeline.MAX_KEYFRAMES.toLong()-1).toInt(),
            if(version>=TWO_DEVICE_VERSION) readSlot(o,"stageCompanion") else null,
            if(version==THREE_DEVICE_VERSION || (version>=CINEMA_BLEND_VERSION && !o.isNull("stageThird")))
                readSlot(o,"stageThird") else null,
            if(version>=CINEMA_BLEND_VERSION && !(version==VERSION && o.isNull("stageCinema"))) readCinema(o,version) else null)
    }
}
