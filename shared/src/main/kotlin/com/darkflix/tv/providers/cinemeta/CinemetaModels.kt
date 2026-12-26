package com.darkflix.tv.providers.cinemeta

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

/** `catalog/{type}/{id}.json`: one page of titles. */
@Serializable
internal data class CinemetaCatalog(val metas: List<CinemetaMeta> = emptyList())

/** `meta/{type}/{id}.json`: one title with its episodes. */
@Serializable
internal data class CinemetaMetaDocument(val meta: CinemetaMeta? = null)

/**
 * A Cinemeta title. Lists carry fewer fields than `meta` (search results have neither genres nor TMDB id),
 * so every field is optional. Values whose JSON type varies (number or string) are read as primitives.
 */
@Serializable
internal data class CinemetaMeta(
    val id: String? = null,
    @SerialName("imdb_id") val imdbId: String? = null,
    val type: String? = null,
    val name: String? = null,
    val description: String? = null,
    val poster: String? = null,
    val background: String? = null,
    val year: JsonPrimitive? = null,
    val releaseInfo: JsonPrimitive? = null,
    @SerialName("moviedb_id") val moviedbId: JsonPrimitive? = null,
    val genres: List<String> = emptyList(),
    val genre: List<String> = emptyList(),
    val country: String? = null,
    val imdbRating: JsonPrimitive? = null,
    val runtime: String? = null,
    val cast: List<String> = emptyList(),
    val videos: List<CinemetaVideo> = emptyList(),
)

/** An episode of a series (`videos` of a `meta`). Season 0 holds the specials. */
@Serializable
internal data class CinemetaVideo(
    val id: String? = null,
    val name: String? = null,
    val title: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val number: Int? = null,
    val overview: String? = null,
    val description: String? = null,
    val thumbnail: String? = null,
)
