package com.darkflix.tv.providers.kitsu

import kotlinx.serialization.Serializable

/** JSON:API document holding one or several resources (anime, episodes). */
@Serializable
internal data class KitsuDocument(
    val data: List<KitsuResource> = emptyList(),
    val included: List<KitsuResource> = emptyList(),
    val links: KitsuLinks? = null,
)

/** JSON:API document for a single resource (`anime/{id}`). */
@Serializable
internal data class KitsuSingleDocument(
    val data: KitsuResource,
    val included: List<KitsuResource> = emptyList(),
)

@Serializable
internal data class KitsuLinks(val next: String? = null)

@Serializable
internal data class KitsuResource(
    val id: String,
    val type: String? = null,
    val attributes: KitsuAttributes = KitsuAttributes(),
)

/** Union of the attributes of anime, episode and category resources; all optional. */
@Serializable
internal data class KitsuAttributes(
    val canonicalTitle: String? = null,
    val titles: Map<String, String?> = emptyMap(),
    val synopsis: String? = null,
    val description: String? = null,
    /** Percentage as a decimal string, e.g. "82.37". */
    val averageRating: String? = null,
    val startDate: String? = null,
    val subtype: String? = null,
    val episodeCount: Int? = null,
    val episodeLength: Int? = null,
    val posterImage: KitsuImage? = null,
    val coverImage: KitsuImage? = null,
    val thumbnail: KitsuImage? = null,
    // Episode fields
    val number: Int? = null,
    val length: Int? = null,
    // Category field
    val title: String? = null,
    // Mapping fields: the same anime on another site, e.g. "myanimelist/anime" and its id there.
    val externalSite: String? = null,
    val externalId: String? = null,
)

@Serializable
internal data class KitsuImage(
    val large: String? = null,
    val medium: String? = null,
    val original: String? = null,
)
