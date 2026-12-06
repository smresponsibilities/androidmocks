package com.androidmocks.app

import android.media.MediaExtractor
import android.media.MediaFormat
import com.androidmocks.model.VideoRate
import com.androidmocks.model.VideoSampleOrder
import java.io.File
import java.io.InterruptedIOException

/** Checks a closed, private staged AVC file before publication.
 * Call off the UI thread after muxer release. The caller owns the file exclusively
 * until publication or cleanup. This validates container metadata and sample timing,
 * not decoded pixels, encoder acceleration or physical-device performance.
 */
internal object StagedAvcVerifier {
    data class Report(val frameCount: Long,val durationUs: Long,val bytes: Long, val identity: VerifiedVideoBytes)

    fun verify(file: File,width: Int,height: Int,rate: VideoRate,durationUs: Long,
               isCancelled: () -> Boolean = { false }): Report {
        require(width>0 && height>0 && durationUs>0)
        val order=VideoSampleOrder(durationUs,rate)
        val identity=VerifiedVideoBytes.identify(file,isCancelled)
        val length=identity.length
        val extractor=MediaExtractor()
        try {
            if(isCancelled()) throw InterruptedIOException("Video verification cancelled")
            extractor.setDataSource(file.absolutePath)
            check(extractor.trackCount==1) { "Expected one silent AVC track" }
            val format=extractor.getTrackFormat(0)
            check(format.getString(MediaFormat.KEY_MIME)==MediaFormat.MIMETYPE_VIDEO_AVC)
            check(format.getInteger(MediaFormat.KEY_WIDTH)==width &&
                format.getInteger(MediaFormat.KEY_HEIGHT)==height) { "Unexpected video dimensions" }
            check(!format.containsKey(MediaFormat.KEY_ROTATION) ||
                format.getInteger(MediaFormat.KEY_ROTATION)==0) { "Unexpected video rotation" }
            val actualDuration=format.getLong(MediaFormat.KEY_DURATION)
            val frameTolerance=(1_000_000L*rate.denominator+rate.numerator-1)/rate.numerator
            check(actualDuration>0 && actualDuration>=durationUs-frameTolerance &&
                actualDuration<=durationUs+frameTolerance) { "Unexpected video duration: $actualDuration" }
            extractor.selectTrack(0)
            while(extractor.sampleTrackIndex>=0) {
                if(isCancelled()) throw InterruptedIOException("Video verification cancelled")
                check(extractor.sampleTrackIndex==0)
                val flags=extractor.sampleFlags
                check((flags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED)==0)
                check((flags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME)==0)
                if(order.count==0L) check((flags and MediaExtractor.SAMPLE_FLAG_SYNC)!=0) {
                    "First sample is not independently decodable"
                }
                order.accept(extractor.sampleTime)
                extractor.advance()
            }
            order.finish()
            if(isCancelled()) throw InterruptedIOException("Video verification cancelled")
            check(VerifiedVideoBytes.identify(file,isCancelled)==identity) { "Staged video bytes changed during verification" }
            return Report(order.count,actualDuration,length,identity)
        } finally { extractor.release() }
    }
}
