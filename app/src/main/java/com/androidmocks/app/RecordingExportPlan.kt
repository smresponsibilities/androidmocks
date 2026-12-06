package com.androidmocks.app

import com.androidmocks.model.VideoExportPlan
import com.androidmocks.model.VideoOutput

/** Separate identity contract for dynamic media, not a static texture fingerprint.
 * Exact source trim and camera timeline must agree; no automatic retime or loop.
 */
internal class RecordingExportPlan private constructor(
    val media: ProjectRecording,
    val screenFit: String,
    val video: VideoExportPlan,
) {
    companion object {
        fun from(document: ProjectDocument,output: VideoOutput): RecordingExportPlan {
            val media=requireNotNull(document.recording) { "Recording required" }
            require(document.screenMedia==null)
            val video=VideoExportPlan(document.scene,output)
            require(video.durationUs==media.trimDurationUs) {
                "Camera timeline must match recording trim duration"
            }
            return RecordingExportPlan(media,document.screenFit,video)
        }
    }
}
