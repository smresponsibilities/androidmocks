package com.androidmocks.model

/** Explicit SDR AVC output options. No codec capability or performance promise. */
enum class VideoQuality(val shortEdge: Int,val bitRate: Int) {
    HD(720,4_000_000), FULL_HD(1080,8_000_000)
}
enum class VideoFraming { PORTRAIT, LANDSCAPE, SQUARE }

data class VideoOutput(val quality: VideoQuality,val framing: VideoFraming) {
    val size: CanvasSize get() {
        val short=quality.shortEdge
        val long=short*16/9
        return when(framing) {
            VideoFraming.PORTRAIT -> CanvasSize(short,long)
            VideoFraming.LANDSCAPE -> CanvasSize(long,short)
            VideoFraming.SQUARE -> CanvasSize(short,short)
        }
    }
    val rate=VideoRate(30)
    val bitRate: Int get()=quality.bitRate
}

/** Snapshot contract; source ownership is the caller's responsibility.
 * Fingerprint identifies the prepared screen pixels, not a transient provider URI.
 * Motion uses half-open sampling. Video is always opaque and silent in this slice.
 */
data class VideoExportPlan(val scene: Scene,val output: VideoOutput,val screenSha256: String?=null) {
    val motion: MotionTimeline=requireNotNull(scene.motion)
    val durationUs: Long get()=motion.durationUs
    val frameCount: Long get()=output.rate.frameCount(durationUs)
    init {
        require(durationUs>0)
        require(screenSha256==null || screenSha256.matches(Regex("[0-9a-f]{64}")))
        require(motion.keyframes.all { it.rig.distanceMeters in scene.device.minimumFor(it.rig)..StudioDevice.MAX_DISTANCE })
    }
    fun timestampUs(index: Long)=output.rate.frameTimeUs(index,durationUs)
    fun rigAt(index: Long)=motion.evaluate(timestampUs(index))
    // Planning estimate, not a guaranteed upper bound or sufficient-free-space proof.
    val estimatedPayloadBytes: Long get()=(durationUs*output.bitRate+7_999_999)/8_000_000
}

/** Pure job state machine. Only a fully verified staged file may begin publication.
 * Terminal results never transition again. Owner must serialize events.
 */
enum class VideoStage {
    PREPARING, ENCODING, VERIFYING, READY_TO_PUBLISH, WRITING_PENDING, PUBLISHING,
    SUCCEEDED, FAILED, CANCELLED, PUBLICATION_UNCONFIRMED
}

class VideoJobState private constructor(val totalFrames: Long,val submitted: Long,val stage: VideoStage) {
    // No generated public copy method: clients must use checked transitions.
    private fun next(submitted: Long=this.submitted,stage: VideoStage=this.stage)=
        VideoJobState(totalFrames,submitted,stage)
    val canCancel: Boolean get()=stage in setOf(VideoStage.PREPARING,VideoStage.ENCODING,VideoStage.VERIFYING,VideoStage.READY_TO_PUBLISH,VideoStage.WRITING_PENDING)
    val terminal: Boolean get()=stage in setOf(VideoStage.SUCCEEDED,VideoStage.FAILED,VideoStage.CANCELLED,VideoStage.PUBLICATION_UNCONFIRMED)
    fun start(): VideoJobState {
        check(stage==VideoStage.PREPARING)
        return next(stage=VideoStage.ENCODING)
    }
    fun submittedFrame(index: Long): VideoJobState {
        check(stage==VideoStage.ENCODING && index==submitted && submitted<totalFrames)
        return next(submitted=submitted+1)
    }
    fun encoded(): VideoJobState {
        check(stage==VideoStage.ENCODING && submitted==totalFrames)
        return next(stage=VideoStage.VERIFYING)
    }
    fun verified(actualCount: Long): VideoJobState {
        check(stage==VideoStage.VERIFYING && actualCount==totalFrames)
        return next(stage=VideoStage.READY_TO_PUBLISH)
    }
    fun writePending(): VideoJobState {
        check(stage==VideoStage.READY_TO_PUBLISH)
        return next(stage=VideoStage.WRITING_PENDING)
    }
    fun publish(): VideoJobState {
        check(stage==VideoStage.WRITING_PENDING)
        return next(stage=VideoStage.PUBLISHING)
    }
    fun published(): VideoJobState {
        check(stage==VideoStage.PUBLISHING)
        return next(stage=VideoStage.SUCCEEDED)
    }
    fun publicationUnconfirmed(): VideoJobState {
        check(stage==VideoStage.PUBLISHING)
        return next(stage=VideoStage.PUBLICATION_UNCONFIRMED)
    }
    fun cancel(): VideoJobState {
        check(canCancel)
        return next(stage=VideoStage.CANCELLED)
    }
    fun fail(): VideoJobState {
        check(!terminal)
        return next(stage=VideoStage.FAILED)
    }
    companion object {
        fun create(totalFrames: Long): VideoJobState {
            require(totalFrames in 1..36_000)
            return VideoJobState(totalFrames,0,VideoStage.PREPARING)
        }
    }
}
