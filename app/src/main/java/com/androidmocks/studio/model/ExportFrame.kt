package com.androidmocks.studio.model

/** Social-ready output frames; every preset keeps the short side at 1080 or the long side at 1920. */
enum class ExportFrame(val label: String, val width: Int, val height: Int) {
    PORTRAIT_9_16("9:16", 1080, 1920),
    PORTRAIT_4_5("4:5", 1080, 1350),
    PORTRAIT_3_4("3:4", 1080, 1440),
    SQUARE_1_1("1:1", 1080, 1080),
    LANDSCAPE_16_9("16:9", 1920, 1080),
    ;

    val aspectRatio: Float
        get() = width.toFloat() / height.toFloat()

    val dimensionsLabel: String
        get() = "$width × $height"
}
