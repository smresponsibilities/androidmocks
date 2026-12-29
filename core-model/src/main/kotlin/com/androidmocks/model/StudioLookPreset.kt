package com.androidmocks.model

/** A recipe for the appearance of the current scene, not a replacement project or camera.
 * Only the resolved values are saved; matching a recipe later requires every value to match.
 */
enum class StudioLookPreset(
    val background: StudioBackground,
    val lighting: StudioLighting,
    val finish: StudioFinish,
    val contactShadows: Boolean,
    val focus: StudioFocus,
    val glare: StudioGlare,
) {
    CLASSIC(StudioBackground.CHARCOAL, StudioLighting.NEUTRAL, StudioFinish.TITANIUM,
        false, StudioFocus.OFF, StudioGlare.OFF),
    PAPER(StudioBackground.IVORY, StudioLighting.NEUTRAL, StudioFinish.SILVER,
        true, StudioFocus.OFF, StudioGlare.OFF),
    AMBER(StudioBackground.GRADIENT_AMBER, StudioLighting.WARM, StudioFinish.WARM_SAND,
        true, StudioFocus.SUBTLE, StudioGlare.SUBTLE),
    NIGHT(StudioBackground.GRADIENT_SLATE, StudioLighting.EDGE, StudioFinish.DEEP_SLATE,
        false, StudioFocus.OFF, StudioGlare.OFF);

    fun applyTo(scene: Scene): Scene =
        if (matches(scene)) scene
        else scene.copy(
            background = background,
            customBackgroundRgb = null,
            lighting = lighting,
            finish = finish,
            contactShadows = contactShadows,
            focus = focus,
            glare = glare,
        )

    private fun matches(scene: Scene): Boolean =
        scene.background == background &&
            scene.customBackgroundRgb == null &&
            scene.lighting == lighting &&
            scene.finish == finish &&
            scene.contactShadows == contactShadows &&
            scene.focus == focus &&
            scene.glare == glare

    companion object {
        fun forScene(scene: Scene): StudioLookPreset? = entries.singleOrNull { it.matches(scene) }
    }
}
