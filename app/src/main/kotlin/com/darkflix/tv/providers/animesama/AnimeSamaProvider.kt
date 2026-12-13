package com.darkflix.tv.providers.animesama

import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderInfo

/** Skeleton: operations not implemented yet return ProviderResult.Unsupported (interface defaults). */
class AnimeSamaProvider(
    private val context: ProviderContext,
) : MediaProvider {
    override val info: ProviderInfo = ProviderInfo(
        id = "anime-sama",
        displayName = "Anime-Sama",
        capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.METADATA, ProviderCapability.STREAMS),
        supportedTypes = setOf(MediaType.ANIME),
        metadataPriority = 20,
        enabledByDefault = false,
        description = "Connecteur hérité de LiliWatch. Désactivé par défaut : ce site ne publie pas de licence " +
            "pour les contenus qu’il référence. Ne l’activez que si vous disposez des droits sur ces contenus.",
    )
}
