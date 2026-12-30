package com.darkflix.tv.download

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.offline.DownloaderFactory
import androidx.media3.exoplayer.scheduler.Requirements
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.playback.ImageUnframingDataSource
import com.darkflix.tv.playback.StreamCookies
import com.darkflix.tv.playback.StreamMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Media3 offline engine: [DownloadManager] writes streams into one [SimpleCache] shared with the
 * player, so a downloaded stream is read back from the cache by its URI with no network at all.
 *
 * Each download request carries its stream headers in [DownloadRequest.data]; the custom
 * [DownloaderFactory] rebuilds the OkHttp source from them (with image-unframing for HLS, like the
 * player) and keeps Media3's [CacheDataSource] write path consistent with the cache keys the player
 * reads. Progress and state are mirrored into the shared [DownloadRepository], the UI's source of truth.
 */
@OptIn(UnstableApi::class)
internal class Media3DownloadEngine(
    private val appContext: Context,
    private val repository: DownloadRepository,
    private val applicationScope: CoroutineScope,
    httpClient: OkHttpClient,
    /** Told when a download completed without one of its subtitle files. */
    private val onSubtitlesMissing: () -> Unit = {},
    private val json: Json = Json { ignoreUnknownKeys = true },
) : DownloadEngine, DownloadManager.Listener {

    private val databaseProvider = StandaloneDatabaseProvider(appContext)

    /** Cache shared with the player: the bytes of every download, keyed by their URI. */
    val cache: Cache = SimpleCache(
        File(appContext.filesDir, CACHE_DIRECTORY),
        NoOpCacheEvictor(),
        databaseProvider,
    )

    /**
     * Segment downloads run on several threads: an HLS episode has ~150 segments, and fetching them
     * one after another caps the speed to a single connection (the built-in default uses one thread).
     */
    private val downloadExecutor: Executor = Executors.newFixedThreadPool(SEGMENT_THREADS) { runnable ->
        Thread(runnable, "darkflix-download").apply { isDaemon = true }
    }

    /** Same rules as the player's stream client: no shared HTTP cache, no call timeout. */
    private val streamClient: OkHttpClient = httpClient.newBuilder()
        .cache(null)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .readTimeout(STREAM_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private val headersSerializer = MapSerializer(String.serializer(), String.serializer())

    /** Everything the downloader needs from the task, kept in [DownloadRequest.data]. */
    @Serializable
    private data class RequestData(
        val headers: Map<String, String> = emptyMap(),
        val height: Int? = null,
        val subtitles: List<String> = emptyList(),
        val language: String? = null,
    )

    /** Also the manager of [DarkFlixDownloadService]. */
    val downloadManager: DownloadManager = DownloadManager(
        appContext,
        DefaultDownloadIndex(databaseProvider),
        DownloaderFactory { request -> createDownloader(request) },
    ).apply {
        // Downloads wait while the network is away and start again when it returns.
        requirements = Requirements(Requirements.NETWORK)
        // A DownloadManager starts paused: without this call, until the service exists, every queued
        // download stays in STATE_QUEUED forever, downloading zero bytes.
        resumeDownloads()
        addListener(this@Media3DownloadEngine)
    }

    /** DownloadManager must be driven from its application looper (the main thread). */
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    override fun enqueue(task: DownloadTask) {
        onMain {
            // A new task (or a manual retry) starts a fresh automatic-retry budget; an automatic
            // retry keeps its count so a hopeless download stops after the planned attempts.
            if (task.id !in autoRetryIds) retryAttempts.remove(task.id)
            pendingRetries.remove(task.id)?.cancel()
            val request = DownloadRequest.Builder(task.id, Uri.parse(task.url))
                .setMimeType(StreamMedia.mimeTypeFor(task.kind))
                .setData(encodeRequestData(RequestData(task.headers, task.height, task.subtitles, task.language)))
                .build()
            downloadManager.addDownload(request)
            keepInForeground()
        }
    }

    override fun remove(id: String) {
        onMain {
            pendingRetries.remove(id)?.cancel()
            retryAttempts.remove(id)
            downloadManager.removeDownload(id)
        }
    }

    override fun cancelScheduledRetry(id: String) {
        onMain { pendingRetries.remove(id)?.cancel() }
    }

    override fun pause(id: String) {
        onMain { downloadManager.setStopReason(id, STOP_REASON_PAUSED_BY_APP) }
    }

    override fun resume(id: String) {
        onMain {
            downloadManager.setStopReason(id, Download.STOP_REASON_NONE)
            keepInForeground()
        }
    }

    /**
     * Starts [DarkFlixDownloadService], which keeps the process alive and shows the progress while
     * downloads run; it stops itself once they are done.
     */
    private fun keepInForeground() {
        try {
            DownloadService.startForeground(appContext, DarkFlixDownloadService::class.java)
        } catch (error: IllegalStateException) {
            // Android refuses a start from the background: the download still runs while the app lives.
            Log.w(TAG, "foreground service refused: ${error.javaClass.simpleName}")
        }
    }

    /**
     * Removing then adding the same id, which the repository does right after, makes Media3 delete the
     * old request's bytes before it starts the new one, without reporting the download as removed.
     */
    override fun discardContent(id: String) {
        onMain { downloadManager.removeDownload(id) }
    }

    override fun availableBytes(): Long = appContext.filesDir.usableSpace

    private fun createDownloader(request: DownloadRequest): Downloader {
        val data = decodeRequestData(request.data)
        val client = StreamCookies.client(streamClient, request.uri.toString(), data.headers)
        val httpFactory = OkHttpDataSource.Factory(client)
            .setDefaultRequestProperties(data.headers)
        // Only the chosen variant of a manifest is kept; HLS segments are unframed like in the player.
        val upstream: DataSource.Factory = when {
            StreamMedia.MIME_HLS.equals(request.mimeType, ignoreCase = true) -> DataSource.Factory {
                ManifestFilterDataSource(
                    ImageUnframingDataSource(httpFactory.createDataSource()),
                    data.height,
                    language = data.language,
                )
            }
            StreamMedia.MIME_DASH.equals(request.mimeType, ignoreCase = true) -> DataSource.Factory {
                ManifestFilterDataSource(httpFactory.createDataSource(), data.height, dash = true, language = data.language)
            }
            else -> httpFactory
        }
        val cacheFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setCacheWriteDataSinkFactory(
                CacheDataSink.Factory()
                    .setCache(cache)
                    .setFragmentSize(CACHE_FRAGMENT_BYTES),
            )
        val video = DefaultDownloaderFactory(cacheFactory, downloadExecutor).createDownloader(request)
        if (data.subtitles.isEmpty()) return video
        return SubtitledDownloader(video, data.subtitles, cache, cacheFactory, onSubtitlesMissing)
    }

    private fun encodeRequestData(data: RequestData): ByteArray = try {
        json.encodeToString(RequestData.serializer(), data).toByteArray(Charsets.UTF_8)
    } catch (_: Exception) {
        "{}".toByteArray(Charsets.UTF_8)
    }

    private fun decodeRequestData(bytes: ByteArray?): RequestData {
        if (bytes == null || bytes.isEmpty()) return RequestData()
        val text = String(bytes, Charsets.UTF_8)
        return try {
            json.decodeFromString(RequestData.serializer(), text)
        } catch (_: Exception) {
            // Requests queued by an older build only carried the headers map.
            val legacy = try {
                json.decodeFromString(headersSerializer, text)
            } catch (_: Exception) {
                emptyMap()
            }
            RequestData(headers = legacy)
        }
    }

    // ------------------------------------------------------------ DownloadManager.Listener

    /** Serializes every repository write: main-thread events reach it in order, so no stale write wins. */
    private val writeDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "darkflix-download-db").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    /**
     * Media3 only reports state changes, never byte progress: this poll mirrors the progress of the
     * running downloads (bytes, total when known, percentage for HLS) into the shared table.
     */
    private val progressPoll = object : Runnable {
        override fun run() {
            val snapshots = downloadManager.currentDownloads
                .filter { it.state == Download.STATE_DOWNLOADING }
                .mapNotNull { it.toSnapshot() }
            if (snapshots.isNotEmpty()) {
                applicationScope.launch(writeDispatcher) {
                    snapshots.forEach { snapshot -> writeSnapshot(snapshot, errorMessage = null) }
                }
            }
            mainHandler.postDelayed(this, PROGRESS_POLL_MILLIS)
        }
    }

    override fun onInitialized(downloadManager: DownloadManager) {
        Log.i(TAG, "initialized notMet=${downloadManager.notMetRequirements} waiting=${downloadManager.isWaitingForRequirements}")
        syncAll()
        mainHandler.postDelayed(progressPoll, PROGRESS_POLL_MILLIS)
    }

    override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
        val snapshot = download.toSnapshot() ?: return
        val error = if (snapshot.status == DownloadStatus.FAILED) failureMessage(finalException) else null
        Log.i(
            TAG,
            "changed state=${snapshot.status} bytes=${snapshot.bytesDownloaded} total=${snapshot.totalBytes} " +
                "percent=${snapshot.percent} reason=${download.failureReason} " +
                "exception=${finalException?.javaClass?.simpleName} message=${finalException?.message}",
        )
        applicationScope.launch(writeDispatcher) { writeSnapshot(snapshot, error) }
        when (snapshot.status) {
            DownloadStatus.FAILED -> scheduleAutoRetry(download.request.id, finalException)
            DownloadStatus.DOWNLOADING -> pendingRetries.remove(download.request.id)?.cancel()
            // Only a completed download clears the budget: an automatic retry goes through QUEUED
            // and DOWNLOADING again, and resetting there would retry forever.
            DownloadStatus.COMPLETED -> {
                retryAttempts.remove(download.request.id)
                pendingRetries.remove(download.request.id)?.cancel()
            }
            else -> Unit
        }
    }

    /**
     * A host that refused a link (5xx, expired signature) or a connection cut is retried a couple
     * of times with a fresh link, so a transient outage does not leave the download failed. The
     * delay lets a flaky host or the network come back; the user can still retry manually.
     */
    private fun scheduleAutoRetry(id: String, error: Exception?) {
        if (!isTransient(error)) return
        if (pendingRetries[id]?.isActive == true) return
        val attempt = retryAttempts[id] ?: 0
        if (attempt >= AUTO_RETRY_DELAYS_MS.size) return
        val wait = AUTO_RETRY_DELAYS_MS[attempt]
        retryAttempts[id] = attempt + 1
        Log.i(TAG, "auto retry ${attempt + 1}/${AUTO_RETRY_DELAYS_MS.size} in ${wait}ms")
        pendingRetries[id] = applicationScope.launch {
            delay(wait)
            onMain {
                pendingRetries.remove(id)
                autoRetryIds += id
            }
            try {
                repository.retry(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "auto retry failed: ${failure.javaClass.simpleName}: ${failure.message}")
            } finally {
                onMain { autoRetryIds -= id }
            }
        }
    }

    private fun isTransient(error: Exception?): Boolean = !isStorageFailure(error) && when (error) {
        is HttpDataSource.InvalidResponseCodeException -> {
            val code = error.responseCode
            code in 500..599 || code == 401 || code == 403 || code == 404 || code == 408 || code == 410 || code == 429
        }
        is IOException -> true
        else -> false
    }

    override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
        val id = download.request.id
        applicationScope.launch(writeDispatcher) { repository.onEngineRemoved(id) }
    }

    private suspend fun writeSnapshot(snapshot: DownloadSnapshot, errorMessage: String?) {
        repository.updateFromEngine(
            id = snapshot.id,
            status = snapshot.status,
            bytesDownloaded = snapshot.bytesDownloaded,
            totalBytes = snapshot.totalBytes,
            errorMessage = errorMessage,
            percentDownloaded = snapshot.percent,
        )
    }

    /**
     * Brings the shared table in line with the engine after a restart, then re-queues active rows
     * the engine lost (its own database is separate from the app's Room database).
     */
    private fun syncAll() {
        onMain {
            val current = downloadManager.currentDownloads
            val known = current.map { it.request.id }.toSet()
            Log.i(TAG, "sync current=${current.size} notMet=${downloadManager.notMetRequirements} waiting=${downloadManager.isWaitingForRequirements}")
            // A download stopped for any other reason than our own pause must be allowed to run again.
            current.forEach { download ->
                if (download.state == Download.STATE_STOPPED && download.stopReason != STOP_REASON_PAUSED_BY_APP) {
                    downloadManager.setStopReason(download.request.id, Download.STOP_REASON_NONE)
                }
            }
            val snapshots = current.mapNotNull { download ->
                val snapshot = download.toSnapshot() ?: return@mapNotNull null
                Log.i(
                    TAG,
                    "sync row state=${download.state} stopReason=${download.stopReason} bytes=${snapshot.bytesDownloaded} " +
                        "total=${snapshot.totalBytes} percent=${snapshot.percent}",
                )
                snapshot
            }
            applicationScope.launch(writeDispatcher) {
                try {
                    snapshots.forEach { snapshot ->
                        writeSnapshot(
                            snapshot = snapshot,
                            errorMessage = if (snapshot.status == DownloadStatus.FAILED) {
                                AppStrings.get(Texts.download_failed_generic)
                            } else {
                                null
                            },
                        )
                    }
                    val tasks = repository.activeTasks().filter { it.id !in known }
                    Log.i(TAG, "sync requeue=${tasks.size}")
                    if (tasks.isNotEmpty()) onMain { tasks.forEach { enqueue(it) } }
                    // Downloads left running by the previous process get their service back.
                    val running = snapshots.any {
                        it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
                    }
                    if (running) onMain { keepInForeground() }
                } catch (error: Exception) {
                    Log.w(TAG, "Download sync failed: ${error.javaClass.simpleName}: ${error.message}")
                }
            }
        }
    }

    private fun Download.toSnapshot(): DownloadSnapshot? {
        val status = toStatus() ?: return null
        val reported = percentDownloaded
        return DownloadSnapshot(
            id = request.id,
            status = status,
            bytesDownloaded = bytesDownloaded.coerceAtLeast(0L),
            totalBytes = if (contentLength > 0) contentLength else -1L,
            percent = when {
                status == DownloadStatus.COMPLETED -> 100
                reported > 0f -> reported.roundToInt().coerceIn(0, 99)
                else -> 0
            },
        )
    }

    private data class DownloadSnapshot(
        val id: String,
        val status: DownloadStatus,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val percent: Int,
    )

    private fun Download.toStatus(): DownloadStatus? = when (state) {
        Download.STATE_QUEUED -> DownloadStatus.QUEUED
        Download.STATE_DOWNLOADING -> DownloadStatus.DOWNLOADING
        Download.STATE_RESTARTING -> DownloadStatus.QUEUED
        // A stop reason set by us is a user pause; any other stop (e.g. requirements) is re-queued.
        Download.STATE_STOPPED -> if (stopReason == STOP_REASON_PAUSED_BY_APP) DownloadStatus.PAUSED else DownloadStatus.QUEUED
        Download.STATE_COMPLETED -> DownloadStatus.COMPLETED
        Download.STATE_FAILED -> DownloadStatus.FAILED
        Download.STATE_REMOVING -> null
        else -> DownloadStatus.FAILED
    }

    private fun failureMessage(finalException: Exception?): String = when {
        isStorageFailure(finalException) -> AppStrings.get(Texts.download_no_space)
        else -> connectionFailureMessage(finalException)
    }

    private fun connectionFailureMessage(finalException: Exception?): String = when (finalException) {
        is UnknownHostException, is ConnectException -> AppStrings.get(Texts.download_failed_network)
        is HttpDataSource.InvalidResponseCodeException -> {
            val code = finalException.responseCode
            when {
                code == 401 || code == 403 || code == 404 || code == 410 ->
                    AppStrings.get(Texts.download_failed_expired)
                code >= 500 -> AppStrings.get(Texts.download_failed_server, code)
                else -> AppStrings.get(Texts.download_failed_http, code)
            }
        }
        is IOException -> AppStrings.get(Texts.download_failed_network)
        else -> AppStrings.get(Texts.download_failed_generic)
    }

    /** Automatic retries still represented as failed to the user while a fresh link is resolved. */
    private val retryAttempts = mutableMapOf<String, Int>()
    private val pendingRetries = mutableMapOf<String, Job>()
    private val autoRetryIds = mutableSetOf<String>()

    private companion object {
        /** Waits before each automatic retry with a freshly resolved link. */
        val AUTO_RETRY_DELAYS_MS = longArrayOf(2_000L, 6_000L, 15_000L)
        /** Stop reason of a download paused by the user from the app. */
        const val STOP_REASON_PAUSED_BY_APP = 1
        const val TAG = "DarkFlixDownload"
        const val CACHE_DIRECTORY = "downloads_cache"
        const val STREAM_READ_TIMEOUT_SECONDS = 30L
        /** Write span length: matches the HLS segment size range so partial progress is kept. */
        const val CACHE_FRAGMENT_BYTES = 2L * 1024 * 1024
        /** How often byte progress is mirrored into the shared table while downloads run. */
        const val PROGRESS_POLL_MILLIS = 1_000L
        /** Parallel segment requests per running download. */
        const val SEGMENT_THREADS = 4
    }
}
