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

    sealed interface GalleryHandoff {
        data object NotReady : GalleryHandoff
        data object WaitingForProject : GalleryHandoff
        data object DifferentProject : GalleryHandoff
        data class Publish(val generation:Long,val projectId:String,val name:String,val format:StillFormat,
            val bytes:ByteArray) : GalleryHandoff
    }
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
    private var sourceProjectId:String?=null
    private var sourceShareMultiWindow:Boolean?=null
    enum class SourceAccess { WAITING, MATCHED, RETIRED }
    fun sourceAccess(openProjectId:String?,projectLoading:Boolean):SourceAccess = when {
        projectLoading -> SourceAccess.WAITING
        sourceProjectId!=null && sourceProjectId==openProjectId -> SourceAccess.MATCHED
        else -> SourceAccess.RETIRED
    }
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
        sourceProjectId: String,
        directShareMultiWindow: Boolean = false,
    ): Long {
        check(stage == Stage.IDLE)
        require(filename.endsWith(".${outputFormat.extension}",ignoreCase=true))
        require(sourceProjectId.isNotBlank())
        this.sourceProjectId=sourceProjectId
        sourceShareMultiWindow=directShareMultiWindow.takeIf { output==StillDestination.SHARE }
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
    fun revokeDirectShare(): Cancel =
        if (destination == StillDestination.SHARE) cancelPreparation() else Cancel.REFUSED

    fun revokeDirectShareIfWindowModeChanged(inMultiWindow:Boolean): Cancel =
        if (sourceShareMultiWindow?.let { it != inMultiWindow }==true) revokeDirectShare() else Cancel.REFUSED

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
    fun takeShare(openProjectId:String?,projectLoading:Boolean,canPresentChooser:Boolean,
        inMultiWindow:Boolean=false): PreparedStillShare? {
        if (!canPresentChooser || sourceShareMultiWindow!=inMultiWindow ||
            stage != Stage.READY || destination != StillDestination.SHARE ||
            sourceAccess(openProjectId,projectLoading)!=SourceAccess.MATCHED) return null
        val prepared = requireNotNull(share)
        share = null
        stage = Stage.PUBLISHING
        return prepared
    }
    /** Rotation can resume the Activity before the project read completes. Keep
     * the encoded still private until the original project is actually open.
     * A completed different or missing project permanently retires these bytes. */
    fun takeGallery(openProjectId:String?,projectLoading:Boolean):GalleryHandoff {
        if(stage!=Stage.READY || destination!=StillDestination.GALLERY) return GalleryHandoff.NotReady
        if(projectLoading) return GalleryHandoff.WaitingForProject
        val source=checkNotNull(sourceProjectId)
        if(source!=openProjectId) {
            finish(generation)
            return GalleryHandoff.DifferentProject
        }
        return GalleryHandoff.Publish(generation,source,name,format,takeBytes())
    }
    fun launchPicker(openProjectId:String?,projectLoading:Boolean): StillFilesRequest? {
        if(stage != Stage.READY || destination != StillDestination.DOCUMENT ||
            sourceAccess(openProjectId,projectLoading)!=SourceAccess.MATCHED) return null
        stage = Stage.PICKER
        return StillFilesRequest(generation,format,name).also { filesRequest=it }
    }
    fun ownsDocument(request: StillFilesRequest): Boolean =
        stage==Stage.PICKER && filesRequest===request && request.generation==generation && request.format==format

    fun documentBytes(request: StillFilesRequest,openProjectId:String?,projectLoading:Boolean): ByteArray? {
        if (!ownsDocument(request) || sourceAccess(openProjectId,projectLoading)!=SourceAccess.MATCHED) return null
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
        sourceProjectId=null
        sourceShareMultiWindow=null
        cancellationPending = false
        stage=Stage.IDLE
        abandoned?.discard()
        return true
    }
    fun cancelCapture(): Boolean = stage == Stage.CAPTURING && finish(generation)
}
