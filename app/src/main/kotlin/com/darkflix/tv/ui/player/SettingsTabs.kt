package com.darkflix.tv.ui.player

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.TextKey
import com.darkflix.tv.core.Texts
import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.provider.StreamSource

/** Tabs of the player settings panel, in display order. */
internal enum class SettingsTab(private val labelKey: TextKey) {
    SOURCE(Texts.player_tab_source),
    IMAGE(Texts.player_tab_image),
    AUDIO(Texts.player_tab_audio),
    SUBTITLES(Texts.player_tab_subtitles),
    PLAYBACK(Texts.player_tab_playback),
    ;

    val label: String get() = AppStrings.get(labelKey)
}

/**
 * What the playing stream lets the settings panel offer, so a row is shown only when it can do something.
 * Derived from the player state, never stored: a new source or a new track list changes it at once.
 */
internal data class PlayerCapabilities(
    /** The stream carries several audio tracks to pick from. */
    val audioTrackChoice: Boolean,
    /** The stream exposes several resolutions to force. */
    val qualityChoice: Boolean,
    /** The audio compressor is a DynamicsProcessing effect, which only exists from Android 9. */
    val compressor: Boolean,
) {
    companion object {
        private const val ANDROID_9 = 28

        fun of(state: PlayerUiState, sdkInt: Int): PlayerCapabilities = PlayerCapabilities(
            audioTrackChoice = state.audioOptions.size > 1,
            qualityChoice = state.qualities.size > 1,
            compressor = sdkInt >= ANDROID_9,
        )
    }
}

/** "Provider · quality · language" for the panel header, or null when there is no source. */
internal fun sourceTitle(source: StreamSource?): String? {
    if (source == null) return null
    return listOfNotNull(source.label, PlaybackFormatting.qualityNotInLabel(source.label, source.qualityLabel), source.language)
        .map(String::trim)
        .filter(String::isNotEmpty)
        .joinToString(" · ")
        .ifEmpty { null }
}
