package com.darkflix.tv.providers.tmdb

import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderConfigField
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderInfo

/** Skeleton: operations not implemented yet return ProviderResult.Unsupported (interface defaults). */
class TmdbProvider(
    private val context: ProviderContext,
) : MediaProvider {
    override val info: ProviderInfo = ProviderInfo(
        id = "tmdb",
        displayName = "TMDB",
        capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.CATALOG, ProviderCapability.METADATA),
        supportedTypes = MediaType.entries.toSet(),
        metadataPriority = 100,
        description = "Catalogue et métadonnées (affiches, casting, saisons). Ce produit utilise l’API TMDB " +
            "mais n’est ni approuvé ni certifié par TMDB. Nécessite un jeton de lecture.",
        configFields = listOf(
            ProviderConfigField("readAccessToken", "Jeton de lecture TMDB (v4)", secret = true, hint = "Optionnel si fourni au build"),
        ),
    )
}
