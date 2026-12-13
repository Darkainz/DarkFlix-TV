package com.darkflix.tv.providers.kitsu

import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderInfo

/** Skeleton: operations not implemented yet return ProviderResult.Unsupported (interface defaults). */
class KitsuProvider(
    private val context: ProviderContext,
) : MediaProvider {
    override val info: ProviderInfo = ProviderInfo(
        id = "kitsu",
        displayName = "Kitsu",
        capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.CATALOG, ProviderCapability.METADATA),
        supportedTypes = setOf(MediaType.ANIME),
        metadataPriority = 80,
        description = "Catalogue et métadonnées d’animes (kitsu.io). Aucune clé requise.",
    )
}
