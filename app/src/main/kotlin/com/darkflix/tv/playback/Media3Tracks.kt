package com.darkflix.tv.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/**
 * Bridge between Media3 [Tracks] / [TrackSelectionParameters] and the Media3-free [TrackInfo] model.
 *
 * Tracks are always addressed by [TrackKey] (group index + track index inside the group), never by
 * label: two audio tracks may both be called "Français".
 */
object Media3Tracks {
    /** Id prefix given to the subtitle configurations built from `StreamSource.subtitles`. */
    const val EXTERNAL_SUBTITLE_ID_PREFIX = "dfx-ext-"

    /** Every audio, video and text track of [tracks], in group order. */
    fun describe(tracks: Tracks): List<TrackInfo> = buildList {
        tracks.groups.forEachIndexed { groupIndex, group ->
            val kind = when (group.type) {
                C.TRACK_TYPE_VIDEO -> TrackKind.VIDEO
                C.TRACK_TYPE_AUDIO -> TrackKind.AUDIO
                C.TRACK_TYPE_TEXT -> TrackKind.TEXT
                else -> return@forEachIndexed
            }
            for (trackIndex in 0 until group.length) {
                val format = group.getTrackFormat(trackIndex)
                add(
                    TrackInfo(
                        kind = kind,
                        key = TrackKey(groupIndex, trackIndex),
                        label = format.label,
                        language = format.language,
                        height = format.height.coerceAtLeast(0),
                        selected = group.isTrackSelected(trackIndex),
                        supported = group.isTrackSupported(trackIndex),
                        external = format.id?.contains(EXTERNAL_SUBTITLE_ID_PREFIX) == true,
                    ),
                )
            }
        }
    }

    /** Applies the remembered preferences (languages, subtitles on/off, maximum height). */
    fun withPlan(params: TrackSelectionParameters, plan: TrackPreferencePlan): TrackSelectionParameters {
        val builder = params.buildUpon()
            .clearOverrides()
            .setPreferredAudioLanguage(plan.audioLanguage)
            .setPreferredTextLanguage(plan.textLanguage)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, plan.textDisabled)
        val maxHeight = plan.maxVideoHeight
        if (maxHeight != null) builder.setMaxVideoSize(Int.MAX_VALUE, maxHeight) else builder.clearVideoSizeConstraints()
        return builder.build()
    }

    /**
     * Forces the track [key] of [kind]; null when the key no longer designates a playable track of
     * that kind (the tracks changed since the menu was opened).
     */
    @OptIn(UnstableApi::class)
    fun withTrack(
        params: TrackSelectionParameters,
        tracks: Tracks,
        kind: TrackKind,
        key: TrackKey,
    ): TrackSelectionParameters? {
        val group = tracks.groups.getOrNull(key.groupIndex) ?: return null
        val type = kind.media3Type()
        if (group.type != type || key.trackIndex !in 0 until group.length || !group.isTrackSupported(key.trackIndex)) {
            return null
        }
        val builder = params.buildUpon()
            .clearOverridesOfType(type)
            .setTrackTypeDisabled(type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, key.trackIndex))
        if (kind == TrackKind.VIDEO) builder.clearVideoSizeConstraints()
        return builder.build()
    }

    /** The quality class ("1080p") of the best video track this device can play in [tracks], or 0. */
    fun bestVideoHeight(tracks: Tracks): Int =
        tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.maxOfOrNull { group ->
            (0 until group.length).filter(group::isTrackSupported).maxOfOrNull { index ->
                group.getTrackFormat(index).let { SourceRanking.pictureHeight(it.width, it.height) }
            } ?: 0
        } ?: 0

    /** The first playable video track of height [height], forced; null when none has that height. */
    fun withVideoHeight(params: TrackSelectionParameters, tracks: Tracks, height: Int): TrackSelectionParameters? {
        val key = describe(tracks).firstOrNull { it.kind == TrackKind.VIDEO && it.supported && it.height == height }?.key
            ?: return null
        return withTrack(params, tracks, TrackKind.VIDEO, key)
    }

    /** Back to adaptive quality without any height limit. */
    fun withAutoQuality(params: TrackSelectionParameters): TrackSelectionParameters =
        params.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).clearVideoSizeConstraints().build()

    fun withSubtitlesDisabled(params: TrackSelectionParameters): TrackSelectionParameters =
        params.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()

    private fun TrackKind.media3Type(): Int = when (this) {
        TrackKind.VIDEO -> C.TRACK_TYPE_VIDEO
        TrackKind.AUDIO -> C.TRACK_TYPE_AUDIO
        TrackKind.TEXT -> C.TRACK_TYPE_TEXT
    }
}
