package com.darkflix.tv.providers.jellyfin

import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderConfigField
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderInfo

/** Skeleton: operations not implemented yet return ProviderResult.Unsupported (interface defaults). */
class JellyfinProvider(
    private val context: ProviderContext,
) : MediaProvider {
    override val info: ProviderInfo = ProviderInfo(
        id = "jellyfin",
        displayName = "Jellyfin",
        capabilities = setOf(
            ProviderCapability.SEARCH,
            ProviderCapability.CATALOG,
            ProviderCapability.METADATA,
            ProviderCapability.STREAMS,
        ),
        supportedTypes = MediaType.entries.toSet(),
        metadataPriority = 50,
        description = "Votre serveur multimédia personnel Jellyfin : vos propres films et séries.",
        configFields = listOf(
            ProviderConfigField("serverUrl", "Adresse du serveur", hint = "http://192.168.1.10:8096"),
            ProviderConfigField("apiKey", "Clé d’API", secret = true, hint = "Tableau de bord › Clés d’API"),
        ),
    )
}
