package com.darkflix.tv.data.search

import com.darkflix.tv.data.catalog.AnimeSamaHttpException
import kotlinx.serialization.SerializationException
import java.io.InterruptedIOException
import java.net.UnknownHostException

/** Family of a failed Kitsu or Anime-Sama call; the provider layer maps it to a typed `ProviderError`. */
enum class AnimeSearchFailureKind { NETWORK, TIMEOUT, HTTP, PARSING }

/**
 * Why a step of the anime search failed. [message] is a French sentence for the user. It never contains a URL,
 * a query or a response body, and it does not name the provider (the search screen prefixes it with the
 * provider's name). [httpStatus] is set for [AnimeSearchFailureKind.HTTP].
 */
data class AnimeSearchFailure(
    val kind: AnimeSearchFailureKind,
    val message: String,
    val httpStatus: Int? = null,
)

/** Describes a failed call to the Anime-Sama site. */
fun Throwable.toAnimeSamaFailure(): AnimeSearchFailure = when (this) {
    is AnimeSamaHttpException -> AnimeSearchFailure(
        kind = AnimeSearchFailureKind.HTTP,
        message = when {
            statusCode == 429 -> "Trop de requêtes (HTTP 429). Réessaie dans un instant."
            statusCode >= 500 -> "Le site est indisponible (HTTP $statusCode). Réessaie plus tard."
            else -> "Le site a refusé la requête (HTTP $statusCode)."
        },
        httpStatus = statusCode,
    )
    is InterruptedIOException -> AnimeSearchFailure(
        AnimeSearchFailureKind.TIMEOUT,
        "Le site met trop de temps à répondre. Réessaie dans un instant.",
    )
    is UnknownHostException -> AnimeSearchFailure(
        AnimeSearchFailureKind.NETWORK,
        "Le site est introuvable : son adresse a peut-être changé. Réessaie plus tard.",
    )
    is SerializationException -> AnimeSearchFailure(
        AnimeSearchFailureKind.PARSING,
        "La réponse du site n’a pas pu être lue. Réessaie dans un instant.",
    )
    else -> AnimeSearchFailure(
        AnimeSearchFailureKind.NETWORK,
        "Connexion impossible. Vérifie le réseau puis réessaie.",
    )
}

/** Describes a failed call to Kitsu (the title identification step). */
internal fun Throwable.toKitsuFailure(): AnimeSearchFailure {
    val kind = when (this) {
        is InterruptedIOException -> AnimeSearchFailureKind.TIMEOUT
        is SerializationException -> AnimeSearchFailureKind.PARSING
        else -> AnimeSearchFailureKind.NETWORK
    }
    return AnimeSearchFailure(kind, KITSU_UNAVAILABLE)
}

internal const val KITSU_UNAVAILABLE = "Kitsu est indisponible. Vérifie la connexion puis réessaie."
