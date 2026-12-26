package com.darkflix.tv.playback

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts

/** Kind of track the player lets the user choose. */
enum class TrackKind { VIDEO, AUDIO, TEXT }

/**
 * Identifies one track of the current media: its group index in `Player.currentTracks.groups` and its
 * index inside that group. Two tracks may share a label (two "Français" audio tracks); never a key.
 */
data class TrackKey(val groupIndex: Int, val trackIndex: Int)

/** A Media3-independent description of one track, so the selection logic can be unit-tested. */
data class TrackInfo(
    val kind: TrackKind,
    val key: TrackKey,
    val label: String? = null,
    val language: String? = null,
    val height: Int = 0,
    val selected: Boolean = false,
    val supported: Boolean = true,
    /** Subtitle loaded from [com.darkflix.tv.provider.StreamSource.subtitles] rather than embedded. */
    val external: Boolean = false,
)

/** An audio or subtitle choice shown in the settings panel. */
data class TrackOption(
    val key: TrackKey,
    val label: String,
    val language: String?,
    val selected: Boolean,
)

/** Selection helpers shared by the player controller and its tests. */
object TrackOptions {

    /** Distinct playable video heights, highest first. */
    fun videoQualities(tracks: List<TrackInfo>): List<Int> =
        tracks.asSequence()
            .filter { it.kind == TrackKind.VIDEO && it.supported && it.height > 0 }
            .map { it.height }
            .distinct()
            .sortedDescending()
            .toList()

    /** Height of the video track being played, if any. */
    fun selectedVideoHeight(tracks: List<TrackInfo>): Int? =
        tracks.firstOrNull { it.kind == TrackKind.VIDEO && it.selected && it.height > 0 }?.height

    fun qualityLabel(height: Int): String = when {
        height >= 2160 -> "4K"
        else -> "${height}p"
    }

    /** Audio choices; identical labels are numbered so the user can tell them apart. */
    fun audioOptions(tracks: List<TrackInfo>): List<TrackOption> =
        options(tracks.filter { it.kind == TrackKind.AUDIO && it.supported }, fallback = AppStrings.get(Texts.player_audio_track))

    /** Subtitle choices (embedded and external). "Désactivés" is added by the UI. */
    fun subtitleOptions(tracks: List<TrackInfo>): List<TrackOption> =
        options(tracks.filter { it.kind == TrackKind.TEXT && it.supported }, fallback = AppStrings.get(Texts.settings_subtitles))

    private fun options(tracks: List<TrackInfo>, fallback: String): List<TrackOption> {
        val base = tracks.mapIndexed { index, track ->
            val label = track.label?.trim()?.takeIf { it.isNotEmpty() }
                ?: PlaybackFormatting.languageLabel(track.language)
                ?: "$fallback ${index + 1}"
            track to label
        }
        val counts = base.groupingBy { it.second }.eachCount()
        val seen = mutableMapOf<String, Int>()
        return base.map { (track, label) ->
            val unique = if ((counts[label] ?: 0) > 1) {
                val n = (seen[label] ?: 0) + 1
                seen[label] = n
                "$label ($n)"
            } else {
                label
            }
            TrackOption(track.key, unique, PlaybackFormatting.normalizeLanguage(track.language), track.selected)
        }
    }

    /** The option currently selected, by key. */
    fun selected(options: List<TrackOption>): TrackOption? = options.firstOrNull { it.selected }
}

/**
 * Track preferences derived from [PlayerSettings], applied to Media3's `TrackSelectionParameters`
 * when a stream starts.
 */
data class TrackPreferencePlan(
    val audioLanguage: String?,
    val textLanguage: String?,
    val textDisabled: Boolean,
    val maxVideoHeight: Int?,
) {
    companion object {
        fun from(settings: PlayerSettings): TrackPreferencePlan = TrackPreferencePlan(
            audioLanguage = PlaybackFormatting.normalizeLanguage(settings.preferredAudioLanguage),
            textLanguage = if (settings.subtitlesEnabled) {
                PlaybackFormatting.normalizeLanguage(settings.preferredSubtitleLanguage)
            } else {
                null
            },
            textDisabled = !settings.subtitlesEnabled,
            maxVideoHeight = settings.maxVideoHeight?.takeIf { it > 0 },
        )
    }
}
