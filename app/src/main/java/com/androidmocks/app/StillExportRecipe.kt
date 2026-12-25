package com.androidmocks.app

import com.androidmocks.model.StillAspect

/** Repeatable per-project still framing. Never stores a destination or starts an export. */
internal data class StillExportRecipe(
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
