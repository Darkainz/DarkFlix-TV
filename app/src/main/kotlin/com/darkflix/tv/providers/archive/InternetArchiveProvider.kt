package com.darkflix.tv.providers.archive

import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderInfo

/** Skeleton: operations not implemented yet return ProviderResult.Unsupported (interface defaults). */
class InternetArchiveProvider(
    private val context: ProviderContext,
) : MediaProvider {
    override val info: ProviderInfo = ProviderInfo(
        id = "internet-archive",
        displayName = "Internet Archive",
        capabilities = setOf(
            ProviderCapability.SEARCH,
            ProviderCapability.CATALOG,
            ProviderCapability.METADATA,
            ProviderCapability.STREAMS,
        ),
        supportedTypes = setOf(MediaType.MOVIE, MediaType.DOCUMENTARY, MediaType.CARTOON),
        metadataPriority = 10,
        description = "Films, documentaires et dessins animés du domaine public (archive.org). Aucune clé requise.",
    )
}
