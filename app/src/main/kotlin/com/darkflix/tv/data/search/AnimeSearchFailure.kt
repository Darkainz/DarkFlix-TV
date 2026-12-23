package com.darkflix.tv.data.search

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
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
            statusCode == 429 -> AppStrings.get(R.string.animesama_too_many)
            statusCode >= 500 -> AppStrings.get(R.string.animesama_server_error, statusCode)
            else -> AppStrings.get(R.string.animesama_refused, statusCode)
        },
        httpStatus = statusCode,
    )
    is InterruptedIOException -> AnimeSearchFailure(
        AnimeSearchFailureKind.TIMEOUT,
        AppStrings.get(R.string.animesama_timeout),
    )
    is UnknownHostException -> AnimeSearchFailure(
        AnimeSearchFailureKind.NETWORK,
        AppStrings.get(R.string.animesama_unknown_host),
    )
    is SerializationException -> AnimeSearchFailure(
        AnimeSearchFailureKind.PARSING,
        AppStrings.get(R.string.animesama_parsing),
    )
    else -> AnimeSearchFailure(
        AnimeSearchFailureKind.NETWORK,
        AppStrings.get(R.string.animesama_network),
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

internal val KITSU_UNAVAILABLE: String get() = AppStrings.get(R.string.kitsu_unavailable)
