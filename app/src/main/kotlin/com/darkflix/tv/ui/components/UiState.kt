package com.darkflix.tv.ui.components

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts

/**
 * State of one loadable piece of a screen (a whole screen, a home row, a season...).
 * [Empty] is distinct from [Error]: "nothing to show" is never presented as a failure, and a failure
 * is never hidden behind an empty list.
 */
sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Content<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
    data object Empty : UiState<Nothing>
}

/** [UiState.Empty] for an empty list, [UiState.Content] otherwise. */
fun <T> List<T>.toUiState(): UiState<List<T>> = if (isEmpty()) UiState.Empty else UiState.Content(this)

/** The data when the state is [UiState.Content], null otherwise. */
val <T> UiState<T>.dataOrNull: T? get() = (this as? UiState.Content<T>)?.data

/** Generic message for unexpected failures, in the app language (never shows technical details to the user). */
val GENERIC_ERROR_MESSAGE: String get() = AppStrings.get(Texts.generic_error)

/**
 * Runs [block] and wraps its outcome; [kotlinx.coroutines.CancellationException] always propagates so
 * a cancelled screen never turns into an error state.
 */
inline fun <T> attempt(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (error: Exception) {
    Result.failure(error)
}
