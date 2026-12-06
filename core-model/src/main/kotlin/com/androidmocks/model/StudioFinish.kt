package com.androidmocks.model

/** Linear-light factors for the metallic rail and dielectric rear. The titanium default
 * reproduces the original generated GLB exactly; no geometry or screen material changes. */
enum class StudioFinish(val rail: Int, val rear: Int, val swatch: Int) {
    TITANIUM(0x383D47,0x1C2129,0x92979D),
    OBSIDIAN(0x111318,0x07090D,0x32353C),
    SILVER(0xB8BEC6,0x9DA5B0,0xCDD4DC),
    DEEP_SLATE(0x334F70,0x18324D,0x587999),
    WARM_SAND(0x967350,0x87674A,0xCEAE8A);

    fun railLinear(): FloatArray = if(this == TITANIUM) floatArrayOf(.22f,.24f,.28f) else channels(rail)
    fun rearLinear(): FloatArray = if(this == TITANIUM) floatArrayOf(.11f,.13f,.16f) else channels(rear)
    private fun channels(rgb: Int) = floatArrayOf((rgb shr 16 and 255)/255f,(rgb shr 8 and 255)/255f,(rgb and 255)/255f)
}
