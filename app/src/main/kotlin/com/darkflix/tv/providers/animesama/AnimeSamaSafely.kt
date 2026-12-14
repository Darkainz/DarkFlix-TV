package com.darkflix.tv.providers.animesama

import kotlinx.coroutines.CancellationException

/** Runs [block]; any failure other than cancellation yields [fallback] (artwork is best effort). */
internal suspend fun <T> safely(fallback: T, block: suspend () -> T): T = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    fallback
}
