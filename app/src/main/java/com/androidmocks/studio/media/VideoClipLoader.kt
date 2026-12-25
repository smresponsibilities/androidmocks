package com.androidmocks.studio.media

import android.content.ContentResolver
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.androidmocks.studio.model.VideoClipAnalysis
import com.androidmocks.studio.model.VideoClipFacts

/**
 * Reads bounded facts from one local recording: it selects the first video track, walks at most
 * [VideoClipAnalysis.MAX_SAMPLES] sync samples and returns pure [VideoClipFacts] via
 * [VideoClipAnalysis]. Synchronous and bounded; call on an IO worker. The caller owns the URI grant
 * and the returned object holds no decoder or native resources.
 */
object VideoClipLoader {
    const val MAX_SOURCE_DURATION_US = 120_000_000L

    fun load(contentResolver: ContentResolver, uri: Uri): VideoClipFacts {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(contentResolver, uri, null)
            val trackIndex = selectVideoTrack(extractor)
            extractor.selectTrack(trackIndex)
            val format = extractor.getTrackFormat(trackIndex)
            val declaredDurationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }
            require(declaredDurationUs in 1L..MAX_SOURCE_DURATION_US) {
                "Recording duration is outside the supported 0–120 second range."
            }

            val timestamps = ArrayList<Long>(512)
            while (timestamps.size <= VideoClipAnalysis.MAX_SAMPLES) {
                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs < 0) break
                if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                    timestamps.add(sampleTimeUs)
                }
                if (!extractor.advance()) break
            }
            return VideoClipAnalysis.analyze(timestamps)
        } finally {
            extractor.release()
        }
    }

    private fun selectVideoTrack(extractor: MediaExtractor): Int {
        for (index in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
            if (mime != null && mime.startsWith("video/")) return index
        }
        throw IllegalArgumentException("The selected file has no video track.")
    }
}
