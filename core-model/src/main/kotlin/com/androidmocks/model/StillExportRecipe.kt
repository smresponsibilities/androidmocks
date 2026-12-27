package com.androidmocks.model

/** Repeatable per-project still framing. Never stores a destination or starts an export. */
data class StillExportRecipe(
    val aspect: StillAspect = StillAspect.MATCH,
    val longEdge: Int = 1440,
    val format: StillFormat = StillFormat.PNG,
    val transparent: Boolean = true,
) {
    init {
        require(longEdge in setOf(1080,1440,2048))
        require(!transparent || format.allowsTransparency(true))
    }

    fun chooseFormat(next: StillFormat) = copy(format=next,transparent=next.allowsTransparency(transparent))
    fun chooseTransparency() = copy(format=StillFormat.PNG,transparent=true)
}

/** Selecting a backdrop opts the still into it in the same undoable scene edit. */
fun Scene.chooseStillBackdrop(background:StudioBackground,customRgb:Int?=null):Scene =
    copy(background=background,customBackgroundRgb=customRgb,stillExport=stillExport.copy(transparent=false))
