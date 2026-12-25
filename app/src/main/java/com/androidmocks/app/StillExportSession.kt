package com.androidmocks.app

internal enum class StillDestination { DOCUMENT, GALLERY, SHARE }

/** Main-thread export transitions. Native capture is tied to its viewport; encoded bytes are not. */
internal class StillExportSession {
    enum class Stage { IDLE, CAPTURING, ENCODING, READY, PICKER, PUBLISHING }
    var stage = Stage.IDLE
        private set
    var generation = 0L
        private set
    private var payload: ByteArray? = null
    private var share: PreparedStillShare? = null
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
    fun captured(token: Long): Boolean {
        if (token != generation || stage != Stage.CAPTURING) return false
        stage = Stage.ENCODING
        return true
    }
    fun ready(token: Long, bytes: ByteArray): Boolean {
        if (token != generation || stage != Stage.ENCODING || destination != StillDestination.DOCUMENT) return false
        require(bytes.isNotEmpty())
        payload = bytes
        stage = Stage.READY
        return true
    }
    fun readyShare(token: Long, prepared: PreparedStillShare): Boolean {
        if (token != generation || stage != Stage.ENCODING ||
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
    fun launchPicker(): Boolean {
        if(stage != Stage.READY || destination != StillDestination.DOCUMENT) return false
        stage = Stage.PICKER
        return true
    }
    fun documentBytes(expectedFormat: StillFormat = StillFormat.PNG): ByteArray? {
        if(stage != Stage.PICKER || format != expectedFormat) return null
        val bytes=requireNotNull(payload)
        payload=null
        stage=Stage.PUBLISHING
        return bytes
    }
    fun finish(token: Long): Boolean {
        if(token != generation || stage == Stage.IDLE) return false
        payload=null
        val abandoned = share
        share = null
        name=""
        format=StillFormat.PNG
        destination = StillDestination.DOCUMENT
        stage=Stage.IDLE
        abandoned?.discard()
        return true
    }
    fun cancelCapture(): Boolean = stage == Stage.CAPTURING && finish(generation)
}
