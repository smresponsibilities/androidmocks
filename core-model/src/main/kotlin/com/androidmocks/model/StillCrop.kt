package com.androidmocks.model

import kotlin.math.atan
import kotlin.math.tan

/** Centered crop in preview pixel coordinates. The overlay and offscreen camera must
 * consume this same geometry; neither may independently round the crop or FOV. */
data class StillCrop private constructor(
    val previewWidth: Int,
    val previewHeight: Int,
    val output: StillSize,
    val width: Double,
    val height: Double,
) {
    val left: Double get() = (previewWidth - width) / 2.0
    val top: Double get() = (previewHeight - height) / 2.0
    val scaleX: Double get() = width / previewWidth
    val scaleY: Double get() = height / previewHeight

    /** Exact centered perspective crop. Preserve the camera position, not a dolly. */
    fun exportRig(preview: CameraRig): CameraRig = preview.copy(
        verticalFovDegrees = Math.toDegrees(2.0 * atan(tan(Math.toRadians(preview.verticalFovDegrees / 2.0)) * scaleY)),
    )

    companion object {
        fun fit(previewWidth: Int, previewHeight: Int, output: StillSize): StillCrop {
            require(previewWidth > 0 && previewHeight > 0)
            val ratio = output.width.toDouble() / output.height
            val width = minOf(previewWidth.toDouble(), previewHeight * ratio)
            val height = minOf(previewHeight.toDouble(), previewWidth / ratio)
            return StillCrop(previewWidth,previewHeight,output,width,height)
        }
    }
}
