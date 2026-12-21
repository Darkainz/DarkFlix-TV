package com.darkflix.tv.playback

/** SDR color looks applied by the native player's GPU shader, not display hardware. */
enum class VideoPictureMode(val label: String) {
    OFF("Désactivé"),
    NATURAL("Naturel"),
    CINEMA("Cinéma"),
    VIVID("Vif"),
    CUSTOM("Personnalisé"),
}

data class VideoPictureAdjustment(
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val brightness: Float = 1f,
    val sepia: Float = 0f,
) {
    fun bounded(): VideoPictureAdjustment = copy(
        contrast = contrast.coerceIn(0.5f, 1.5f),
        saturation = saturation.coerceIn(0f, 2f),
        brightness = brightness.coerceIn(0.7f, 1.3f),
        sepia = sepia.coerceIn(0f, 0.5f),
    )

    val isNeutral: Boolean
        get() = contrast == 1f && saturation == 1f && brightness == 1f && sepia == 0f
}

object VideoPictureProfiles {
    fun adjustment(mode: VideoPictureMode, custom: VideoPictureAdjustment): VideoPictureAdjustment = when (mode) {
        VideoPictureMode.OFF -> VideoPictureAdjustment()
        VideoPictureMode.NATURAL -> VideoPictureAdjustment(contrast = 1.04f, saturation = 1.08f, brightness = 1.01f)
        VideoPictureMode.CINEMA -> VideoPictureAdjustment(contrast = 1.08f, saturation = 1.04f, brightness = 0.98f, sepia = 0.04f)
        VideoPictureMode.VIVID -> VideoPictureAdjustment(contrast = 1.14f, saturation = 1.22f, brightness = 1.02f)
        VideoPictureMode.CUSTOM -> custom.bounded()
    }
}
