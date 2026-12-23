package com.darkflix.tv.playback

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R

/**
 * French messages for Media3 playback errors, keyed by `PlaybackException.errorCode`.
 *
 * Media3 groups its codes by thousands (1xxx misc, 2xxx input/output, 3xxx parsing, 4xxx decoding,
 * 5xxx audio track, 6xxx DRM); the ranges are used here so this stays a pure, testable function.
 * Messages never contain the stream URL.
 */
object PlaybackErrors {
    const val ERROR_CODE_BEHIND_LIVE_WINDOW = 1002
    const val ERROR_CODE_IO_NETWORK_CONNECTION_FAILED = 2001
    const val ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT = 2002
    const val ERROR_CODE_IO_BAD_HTTP_STATUS = 2004
    const val ERROR_CODE_IO_FILE_NOT_FOUND = 2005
    const val ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED = 2007
    const val ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED = 3003

    fun messageFor(errorCode: Int): String = when {
        errorCode == ERROR_CODE_BEHIND_LIVE_WINDOW -> AppStrings.get(R.string.playback_error_behind_live)
        errorCode == ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> AppStrings.get(R.string.playback_error_connection)
        errorCode == ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> AppStrings.get(R.string.playback_error_timeout)
        errorCode == ERROR_CODE_IO_BAD_HTTP_STATUS -> AppStrings.get(R.string.playback_error_http)
        errorCode == ERROR_CODE_IO_FILE_NOT_FOUND -> AppStrings.get(R.string.playback_error_not_found)
        errorCode == ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED -> AppStrings.get(R.string.playback_error_cleartext)
        errorCode in 2000..2999 -> AppStrings.get(R.string.playback_error_network)
        errorCode in 3000..3999 -> AppStrings.get(R.string.playback_error_parsing)
        errorCode in 4000..4999 -> AppStrings.get(R.string.playback_error_decoding)
        errorCode in 5000..5999 -> AppStrings.get(R.string.playback_error_audio)
        errorCode in 6000..6999 -> AppStrings.get(R.string.playback_error_drm)
        else -> AppStrings.get(R.string.playback_error_unknown)
    }

    /** Whether trying the same source again may help (transient network problems). */
    fun isRetryable(errorCode: Int): Boolean = errorCode == ERROR_CODE_BEHIND_LIVE_WINDOW || errorCode in 2000..2999

    /** A refused, missing or unreadable stream should try another route rather than stop at an error. */
    fun shouldAutoTryNext(errorCode: Int): Boolean =
        errorCode == ERROR_CODE_IO_BAD_HTTP_STATUS ||
            errorCode == ERROR_CODE_IO_FILE_NOT_FOUND ||
            errorCode in 3000..3999
}
