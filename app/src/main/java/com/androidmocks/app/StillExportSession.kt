package com.androidmocks.app

/** Main-thread export transitions. Native capture is tied to its viewport; encoded bytes are not. */
internal class StillExportSession {
    enum class Stage { IDLE, CAPTURING, ENCODING, READY, PICKER, PUBLISHING }
    var stage = Stage.IDLE
        private set
    var generation = 0L
        private set
    private var payload: ByteArray? = null
    var name: String = ""
        private set
    var format: StillFormat = StillFormat.PNG
        private set
    fun begin(filename: String, outputFormat: StillFormat = StillFormat.PNG): Long {
        check(stage == Stage.IDLE)
        require(filename.endsWith(".${outputFormat.extension}",ignoreCase=true))
        generation = Math.addExact(generation,1L)
        name = filename
        format = outputFormat
        stage = Stage.CAPTURING
        return generation
    }
    fun captured(token: Long): Boolean {
        if (token != generation || stage != Stage.CAPTURING) return false
        stage = Stage.ENCODING
        return true
    }
    fun ready(token: Long, bytes: ByteArray): Boolean {
        if (token != generation || stage != Stage.ENCODING) return false
        require(bytes.isNotEmpty())
        payload = bytes
        stage = Stage.READY
        return true
    }
    fun launchPicker(): Boolean {
        if(stage != Stage.READY) return false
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
        name=""
        format=StillFormat.PNG
        stage=Stage.IDLE
        return true
    }
    fun cancelCapture(): Boolean = stage == Stage.CAPTURING && finish(generation)
}
