package com.darkflix.tv.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A short in-app message (e.g. "Download started"), shown as an overlay for a few seconds. */
data class Notice(
    val id: Long,
    val message: String,
    val durationMillis: Long = DEFAULT_DURATION_MILLIS,
) {
    companion object {
        const val DEFAULT_DURATION_MILLIS = 5_000L
    }
}

/**
 * Latest in-app notice, shared by the whole app so the overlay survives screen changes. Showing a new
 * notice replaces the previous one; the overlay dismisses it after its duration.
 */
class NoticeCenter {
    private val _current = MutableStateFlow<Notice?>(null)
    val current: StateFlow<Notice?> = _current.asStateFlow()

    private var nextId = 1L

    fun show(message: String, durationMillis: Long = Notice.DEFAULT_DURATION_MILLIS) {
        if (message.isBlank()) return
        _current.value = Notice(nextId++, message, durationMillis)
    }

    fun dismiss(id: Long) {
        if (_current.value?.id == id) _current.value = null
    }
}
