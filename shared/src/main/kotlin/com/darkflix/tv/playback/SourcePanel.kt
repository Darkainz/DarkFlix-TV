package com.darkflix.tv.playback

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.provider.StreamSource

/** One real player of a provider, as the in-player panel lists it. */
data class PanelEntry(
    val source: StreamSource,
    /** The label without its "Provider · " prefix. */
    val name: String,
    val current: Boolean,
    /** Why it cannot be chosen, or null when it can. */
    val unavailable: String?,
)

/** [SEARCHING]: the provider has not answered yet, though some of its players may already be listed. */
enum class PanelStatus { SEARCHING, READY, EMPTY, FAILED }

/** One provider of the panel. */
data class PanelGroup(
    val providerId: String,
    val providerName: String,
    val status: PanelStatus,
    val entries: List<PanelEntry>,
    /** What "Automatique" would play, or null when nothing can be. */
    val auto: StreamSource?,
    val reason: PickReason?,
    /** The source playing is one of this provider's. */
    val current: Boolean,
)

/**
 * Builds what the panel shows. The providers with players come first, the current one ahead, then those
 * still searched, then those with nothing; otherwise neither the groups nor their entries move with the
 * order of arrival.
 */
object PanelModel {

    fun groups(
        sources: Collection<StreamSource>,
        current: StreamSource,
        /** Ids of the providers to show, in display order, those still searching included. */
        providers: List<String>,
        pending: Set<String>,
        failed: Set<String>,
        providerName: (String) -> String,
        preference: PickPreference,
        memory: (StreamSource) -> Int,
        playedHeight: (StreamSource) -> Int,
    ): List<PanelGroup> {
        val byProvider = sources.groupBy { it.providerId }
        return (providers + byProvider.keys.sorted()).distinct().map { id ->
            val own = byProvider[id].orEmpty()
            val name = providerName(id)
            val pickable = SourcePick.order(own, preference, memory, playedHeight)
            val refused = (own - pickable.toSet()).sortedWith(compareBy({ shortName(it, name) }, { it.id }))
            PanelGroup(
                providerId = id,
                providerName = name,
                status = when {
                    id in pending -> PanelStatus.SEARCHING
                    own.isNotEmpty() -> PanelStatus.READY
                    id in failed -> PanelStatus.FAILED
                    else -> PanelStatus.EMPTY
                },
                entries = (pickable + refused).map { entry(it, name, current, preference) },
                auto = pickable.firstOrNull(),
                reason = pickable.takeIf { it.isNotEmpty() }
                    ?.let { SourcePick.reason(it, preference, memory, playedHeight) },
                current = current.providerId == id,
            )
        }.sortedBy(::rank)
    }

    private fun rank(group: PanelGroup): Int = when {
        group.entries.isNotEmpty() -> if (group.current) 0 else 1
        group.status == PanelStatus.SEARCHING -> 2
        else -> 3
    }

    private fun shortName(source: StreamSource, providerName: String) = source.label.removePrefix("$providerName · ")

    private fun entry(source: StreamSource, providerName: String, current: StreamSource, preference: PickPreference) =
        PanelEntry(
            source = source,
            name = shortName(source, providerName),
            current = source.sameAs(current),
            unavailable = when {
                !source.isPlayable -> source.unavailabilityReason?.takeIf { it.isNotBlank() }
                    ?: AppStrings.get(Texts.source_unavailable)
                !preference.supports(source) -> AppStrings.get(Texts.source_unsupported_here)
                // The player has no screen for the check: the list of sources does.
                source.manualVerification != null -> AppStrings.get(Texts.source_verify_from_list)
                else -> null
            },
        )
}
