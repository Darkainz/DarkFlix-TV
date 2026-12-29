package com.darkflix.tv.desktop.update

import com.darkflix.tv.core.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** How far a download is; [file] is there once it is complete and verified. */
data class Download(val percent: Int, val file: File?)

/** Where newer versions come from. */
interface Releases {
    /** False when the app does not come from an installer: there is nothing to replace. */
    val supported: Boolean

    /** The version newer than this one, or null. Throws when it cannot tell. */
    suspend fun newer(): String?

    /** Downloads what [newer] last found. */
    fun download(): Flow<Download>

    fun install(installer: File)
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data object CheckFailed : UpdateState
    data class Available(val version: String) : UpdateState
    data class Downloading(val version: String, val percent: Int) : UpdateState
    data class Ready(val version: String, val installFailed: Boolean = false) : UpdateState
    /** [overdue]: much longer than usual, so the user is given the app back. */
    data class Installing(val version: String, val overdue: Boolean = false) : UpdateState
    data class DownloadFailed(val version: String) : UpdateState
}

/** Looks for a newer version, downloads it and installs it, each step on the user's word. */
class DesktopUpdates(private val releases: Releases, private val scope: CoroutineScope) {
    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = mutableState.asStateFlow()

    private val mutablePrompt = MutableStateFlow(false)

    /** True while the offer should be on screen: from a check that found one until "Later". */
    val prompt: StateFlow<Boolean> = mutablePrompt.asStateFlow()

    private var installer: File? = null

    val supported: Boolean get() = releases.supported

    /** Checks now, then once a day for as long as the app stays open. */
    fun start() {
        if (!supported) return
        scope.launch {
            while (true) {
                check()
                delay(CHECK_EVERY_MS)
            }
        }
    }

    @Synchronized
    fun check() {
        if (!supported) return
        val before = mutableState.value
        when (before) {
            UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Installing -> return
            // Already downloaded: only offered again.
            is UpdateState.Ready -> {
                mutablePrompt.value = true
                return
            }
            else -> mutableState.value = UpdateState.Checking
        }
        scope.launch {
            // Asked apart, so that a request which never answers can be given up on.
            val request = scope.async { runCatching { releases.newer() } }
            val answer = withTimeoutOrNull(SILENCE_MS) { request.await() }
            if (answer == null) request.cancel()
            val error = if (answer == null) "no answer" else answer.exceptionOrNull()?.javaClass?.simpleName
            if (error != null) {
                AppLog.warn(TAG, "Update check failed: $error")
                // An offer already made still stands.
                mutableState.value = if (before is UpdateState.Available || before is UpdateState.DownloadFailed) {
                    before
                } else {
                    UpdateState.CheckFailed
                }
                return@launch
            }
            val found = answer?.getOrNull()
            mutableState.value = found?.let(UpdateState::Available) ?: UpdateState.UpToDate
            mutablePrompt.value = found != null
        }
    }

    @Synchronized
    fun download() {
        val version = when (val current = mutableState.value) {
            is UpdateState.Available -> current.version
            is UpdateState.DownloadFailed -> current.version
            else -> return
        }
        mutableState.value = UpdateState.Downloading(version, 0)
        scope.launch {
            val received = Channel<Download>(Channel.UNLIMITED)
            // Read apart, so that a download which stops moving can be given up on.
            val reader = scope.launch {
                try {
                    releases.download().collect { received.send(it) }
                    received.close()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    received.close(error)
                }
            }
            var file: File? = null
            var failure = "it ended without a file"
            while (file == null) {
                val next = withTimeoutOrNull(SILENCE_MS) { received.receiveCatching() }
                val progress = next?.getOrNull()
                if (progress == null) {
                    failure = if (next == null) "no answer" else next.exceptionOrNull()?.javaClass?.simpleName ?: failure
                    break
                }
                file = progress.file
                if (file == null) mutableState.value = UpdateState.Downloading(version, progress.percent)
            }
            // After a success it is left to finish what it keeps for next time.
            if (file == null) reader.cancel()
            if (file == null) {
                AppLog.warn(TAG, "Update download failed: $failure")
                mutableState.value = UpdateState.DownloadFailed(version)
            } else {
                installer = file
                mutableState.value = UpdateState.Ready(version)
                mutablePrompt.value = true
            }
        }
    }

    /** Installs what was downloaded; the app then starts again by itself. */
    @Synchronized
    fun install() {
        val file = installer ?: return
        val version = (mutableState.value as? UpdateState.Ready)?.version ?: return
        mutableState.value = UpdateState.Installing(version)
        mutablePrompt.value = true
        scope.launch {
            // Time for the window to say so.
            delay(SHOW_MS)
            val started = runCatching { releases.install(file) }
                .onFailure { AppLog.warn(TAG, "Update not installed: ${it.javaClass.simpleName}") }
            if (started.isSuccess) {
                // The updater tells nobody when it fails: only time does.
                delay(OVERDUE_MS)
                mutableState.value = UpdateState.Installing(version, overdue = true)
                delay(GIVE_UP_MS - OVERDUE_MS)
                AppLog.warn(TAG, "Update not installed: the app was never restarted")
            }
            mutableState.value = UpdateState.Ready(version, installFailed = true)
            mutablePrompt.value = true
        }
    }

    /** No "Later" while it installs as expected: the app is about to close whatever is answered. */
    fun later() {
        if ((mutableState.value as? UpdateState.Installing)?.overdue == false) return
        mutablePrompt.value = false
    }

    private companion object {
        const val TAG = "DesktopUpdates"
        const val CHECK_EVERY_MS = 24 * 60 * 60 * 1000L

        /** A check, or a download between two steps, silent for this long has failed. */
        const val SILENCE_MS = 60_000L

        const val SHOW_MS = 500L

        /** The app is normally restarted well before this. */
        const val OVERDUE_MS = 90_000L

        /** Past the ten minutes the updater itself gives its installer, so that "Retry" starts one. */
        const val GIVE_UP_MS = 11 * 60_000L
    }
}
