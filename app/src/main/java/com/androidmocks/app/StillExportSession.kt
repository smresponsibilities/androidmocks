package com.androidmocks.app

import java.util.UUID

internal enum class StillDestination { DOCUMENT, GALLERY, SHARE }

/** A single Files handoff, not just a MIME type or a process-local generation. */
internal class StillFilesRequest(val generation: Long,val format: StillFormat,val name: String) {
    val key = PREFIX+UUID.randomUUID()

    companion object {
        private const val PREFIX="studio.still.files."
        private val KEY=Regex("studio\\.still\\.files\\.[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        /** Saved state contains only bounded registry keys, not destinations or encoded pixels. */
        fun restorableKeys(prior: List<String>?,active: String?): List<String> =
            (prior.orEmpty().filterNot { it==active }+listOfNotNull(active)).filter(KEY::matches).distinct().takeLast(8)
    }
}

/** Main-thread export transitions. Native capture is tied to its viewport; encoded bytes are not. */
internal class StillExportSession {
    enum class Stage { IDLE, CAPTURING, ENCODING, READY, PICKER, PUBLISHING }
    enum class Cancel { REFUSED, DRAINING, DISCARDED }
    var stage = Stage.IDLE
        private set
    var generation = 0L
        private set
    var cancellationPending = false
        private set
    val canCancelPreparation: Boolean get() = !cancellationPending &&
        (stage == Stage.CAPTURING || stage == Stage.ENCODING || stage == Stage.READY)
    private var payload: ByteArray? = null
    private var share: PreparedStillShare? = null
    var filesRequest: StillFilesRequest? = null
        private set
    var name: String = ""
        private set
    var format: StillFormat = StillFormat.PNG
        private set
    var destination = StillDestination.DOCUMENT
        private set
    fun begin(
        filename: String,
        outputFormat: StillFormat = StillFormat.PNG,
        output: StillDestination = StillDestination.DOCUMENT,
    ): Long {
        check(stage == Stage.IDLE)
        require(filename.endsWith(".${outputFormat.extension}",ignoreCase=true))
        generation = Math.addExact(generation,1L)
        name = filename
        format = outputFormat
        destination = output
        stage = Stage.CAPTURING
        return generation
    }
    /** Cancellation never interrupts a native callback or encoder; refuse publication
     * and keep the slot occupied until the outstanding owner returns. */
    fun cancelPreparation(): Cancel {
        if (!canCancelPreparation) return Cancel.REFUSED
        if (stage == Stage.READY) {
            finish(generation)
            return Cancel.DISCARDED
        }
        cancellationPending = true
        return Cancel.DRAINING
    }
    fun captured(token: Long): Boolean {
        if (token != generation || stage != Stage.CAPTURING || cancellationPending) return false
        stage = Stage.ENCODING
        return true
    }
    fun ready(token: Long, bytes: ByteArray): Boolean {
        if (token != generation || stage != Stage.ENCODING || cancellationPending ||
            destination == StillDestination.SHARE) return false
        require(bytes.isNotEmpty())
        payload = bytes
        stage = Stage.READY
        return true
    }
    fun readyShare(token: Long, prepared: PreparedStillShare): Boolean {
        if (token != generation || stage != Stage.ENCODING || cancellationPending ||
            destination != StillDestination.SHARE || prepared.format != format) return false
        share = prepared
        stage = Stage.READY
        return true
    }
    fun takeShare(): PreparedStillShare? {
        if (stage != Stage.READY || destination != StillDestination.SHARE) return null
        val prepared = requireNotNull(share)
        share = null
        stage = Stage.PUBLISHING
        return prepared
    }
    /** Only the UI owner may cross the Gallery publication boundary. */
    fun galleryBytes(): ByteArray? {
        if (stage != Stage.READY || destination != StillDestination.GALLERY) return null
        return takeBytes()
    }
    fun launchPicker(): StillFilesRequest? {
        if(stage != Stage.READY || destination != StillDestination.DOCUMENT) return null
        stage = Stage.PICKER
        return StillFilesRequest(generation,format,name).also { filesRequest=it }
    }
    fun ownsDocument(request: StillFilesRequest): Boolean =
        stage==Stage.PICKER && filesRequest===request && request.generation==generation && request.format==format

    fun documentBytes(request: StillFilesRequest): ByteArray? {
        if (!ownsDocument(request)) return null
        filesRequest=null
        return takeBytes()
    }
    private fun takeBytes(): ByteArray {
        val bytes=requireNotNull(payload)
        payload=null
        stage=Stage.PUBLISHING
        return bytes
    }
    fun finish(token: Long): Boolean {
        if(token != generation || stage == Stage.IDLE) return false
        payload=null
        filesRequest=null
        val abandoned = share
        share = null
        name=""
        format=StillFormat.PNG
        destination = StillDestination.DOCUMENT
        cancellationPending = false
        stage=Stage.IDLE
        abandoned?.discard()
        return true
    }
    fun cancelCapture(): Boolean = stage == Stage.CAPTURING && finish(generation)
}
