package com.androidmocks.app

/** Immutable format identity shared by the renderer job, picker and provider. */
internal enum class StillFormat(val extension: String, val mimeType: String) {
    PNG("png","image/png"), JPEG("jpg","image/jpeg");

    fun allowsTransparency(requested: Boolean): Boolean = this == PNG && requested
}
