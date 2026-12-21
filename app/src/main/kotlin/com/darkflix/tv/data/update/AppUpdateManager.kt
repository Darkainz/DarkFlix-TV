package com.darkflix.tv.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.content.edit
import com.darkflix.tv.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.TimeUnit

@Serializable
internal data class AppUpdateRelease(
    val versionName: String,
    val versionCode: Int,
    val apkUrl: String,
    val sha256: String,
) {
    fun isNewerThan(currentVersionCode: Int): Boolean = versionCode > currentVersionCode

    internal fun checksumMatches(apkBytes: ByteArray): Boolean =
        MessageDigest.getInstance("SHA-256").digest(apkBytes).toHex().equals(sha256, ignoreCase = true)

    companion object {
        private val UPDATE_JSON = Json { ignoreUnknownKeys = true }
        private val VERSION_PATTERN = Regex("""\d+(?:\.\d+){1,3}""")
        private val SHA256_PATTERN = Regex("""[0-9a-fA-F]{64}""")
        private const val APK_PATH_PREFIX = "/Darkainz/DarkFlix-TV/releases/download/"

        fun parse(json: String): AppUpdateRelease {
            val metadata = try {
                UPDATE_JSON.decodeFromString<AppUpdateRelease>(json)
            } catch (error: SerializationException) {
                throw IOException("Update metadata is not valid JSON", error)
            }
            require(VERSION_PATTERN.matches(metadata.versionName)) { "Invalid update version name" }

            require(metadata.versionCode > 0) { "Invalid update version code" }

            val uri = try {
                URI(metadata.apkUrl)
            } catch (error: URISyntaxException) {
                throw IOException("Invalid APK URL", error)
            }
            val expectedPath = "$APK_PATH_PREFIX" +
                "v${metadata.versionName}/DarkFlix-TV-${metadata.versionName}.apk"
            require(
                uri.scheme == "https" &&
                    uri.host == "github.com" &&
                    uri.userInfo == null &&
                    uri.port == -1 &&
                    uri.query == null &&
                    uri.fragment == null &&
                    uri.path == expectedPath,
            ) { "APK URL is not the expected project release asset" }

            require(SHA256_PATTERN.matches(metadata.sha256)) { "Invalid APK SHA-256" }

            return metadata.copy(sha256 = metadata.sha256.lowercase(Locale.ROOT))
        }
    }
}

internal sealed interface AppUpdateState {
    data object Checking : AppUpdateState
    data object UpToDate : AppUpdateState
    data object CheckFailed : AppUpdateState
    data class Available(val release: AppUpdateRelease) : AppUpdateState
    data class Deferred(val release: AppUpdateRelease) : AppUpdateState
    data class Downloading(val release: AppUpdateRelease) : AppUpdateState
    data class ReadyToInstall(
        val release: AppUpdateRelease,
        val apkFile: File,
        val installPermissionRequired: Boolean = false,
        /** Android could not open the installer or the settings screen; the verified file is kept. */
        val installFailed: Boolean = false,
    ) : AppUpdateState
    data class DownloadFailed(val release: AppUpdateRelease) : AppUpdateState
}

/** The state a finished check leads to: a download or an update in front of the user is never replaced by it. */
internal fun AppUpdateState.afterCheck(
    latest: AppUpdateRelease,
    currentVersionCode: Int,
    forcePrompt: Boolean,
    dismissed: Boolean,
): AppUpdateState = when {
    !latest.isNewerThan(currentVersionCode) -> AppUpdateState.UpToDate
    this is AppUpdateState.Downloading && release.versionCode == latest.versionCode -> this
    this is AppUpdateState.ReadyToInstall && release.versionCode == latest.versionCode -> this
    !forcePrompt && dismissed -> AppUpdateState.Deferred(latest)
    else -> AppUpdateState.Available(latest)
}

/** A failed check only matters while it is the one being shown; it never erases an update or a staged file. */
internal fun AppUpdateState.afterFailedCheck(): AppUpdateState =
    if (this is AppUpdateState.Checking) AppUpdateState.CheckFailed else this

/** States in front of the user that a running check must not hide. */
private fun AppUpdateState.staysDuringCheck(): Boolean = when (this) {
    is AppUpdateState.Available,
    is AppUpdateState.Downloading,
    is AppUpdateState.ReadyToInstall,
    is AppUpdateState.DownloadFailed -> true
    else -> false
}

/** Checks the published metadata and stages a checksum-verified APK for Android's package installer. */
internal class AppUpdateManager(
    context: Context,
    httpClient: OkHttpClient,
    private val applicationScope: CoroutineScope,
    private val currentVersionCode: Int = BuildConfig.VERSION_CODE,
) {
    private val appContext = context.applicationContext
    private val repository = AppUpdateRepository(httpClient)
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val checking = AtomicBoolean(false)
    private val downloading = AtomicBoolean(false)
    private val started = AtomicBoolean(false)
    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Checking)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    fun start() {
        if (!started.compareAndSet(false, true)) return
        applicationScope.launch(Dispatchers.IO) { deleteUnfinishedDownloads() }
        checkForUpdates()
        applicationScope.launch {
            while (isActive) {
                delay(CHECK_INTERVAL_MS)
                checkForUpdates()
            }
        }
    }

    fun checkForUpdates(forcePrompt: Boolean = false) {
        if (!checking.compareAndSet(false, true)) return
        applicationScope.launch {
            _state.update { if (it.staysDuringCheck()) it else AppUpdateState.Checking }
            try {
                val latest = repository.fetchLatest()
                val dismissed = isDismissed(latest)
                _state.update { it.afterCheck(latest, currentVersionCode, forcePrompt, dismissed) }
                if (!latest.isNewerThan(currentVersionCode)) {
                    withContext(Dispatchers.IO) { deleteUpdateFiles() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Could not check for app updates", error)
                _state.update { it.afterFailedCheck() }
            } finally {
                checking.set(false)
            }
        }
    }

    fun downloadUpdate() {
        val release = when (val current = _state.value) {
            is AppUpdateState.Available -> current.release
            is AppUpdateState.DownloadFailed -> current.release
            else -> return
        }
        if (!downloading.compareAndSet(false, true)) return
        _state.value = AppUpdateState.Downloading(release)
        applicationScope.launch {
            try {
                val apkFile = repository.download(release, updateDirectory())
                _state.value = if (isDismissed(release)) {
                    AppUpdateState.Deferred(release)
                } else {
                    AppUpdateState.ReadyToInstall(release, apkFile)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Could not download app update ${release.versionName}", error)
                _state.value = if (isDismissed(release)) AppUpdateState.Deferred(release) else AppUpdateState.DownloadFailed(release)
            } finally {
                downloading.set(false)
            }
        }
    }

    fun installUpdate() {
        val ready = _state.value as? AppUpdateState.ReadyToInstall ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !appContext.packageManager.canRequestPackageInstalls()
        ) {
            _state.value = ready.copy(installPermissionRequired = true)
            try {
                appContext.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${appContext.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (error: Exception) {
                Log.w(TAG, "Could not open unknown-app installation settings", error)
                _state.value = ready.copy(installPermissionRequired = true, installFailed = true)
            }
            return
        }

        try {
            // Android 6 hands content:// URIs to the installer without understanding them: it needs a file.
            val apkUri = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                Uri.fromFile(ready.apkFile)
            } else {
                FileProvider.getUriForFile(appContext, "${appContext.packageName}.updates", ready.apkFile)
            }
            appContext.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, APK_MIME_TYPE)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        } catch (error: Exception) {
            Log.w(TAG, "Could not launch the package installer", error)
            _state.value = ready.copy(installFailed = true)
        }
    }

    /** Where the APK is staged; Android 6's installer cannot read the app's private cache, so it gets the public one. */
    private fun updateDirectory(): File {
        val base = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) appContext.externalCacheDir else null
        return File(base ?: appContext.cacheDir, UPDATE_DIRECTORY)
    }

    private fun deleteUpdateFiles() {
        updateDirectory().listFiles()?.forEach { it.delete() }
    }

    /** Partial downloads left by a process killed mid-way are never resumed. */
    private fun deleteUnfinishedDownloads() {
        updateDirectory().listFiles { file -> file.name.endsWith(".part") }?.forEach { it.delete() }
    }

    fun dismissUpdate() {
        val release = _state.value.releaseOrNull() ?: return
        preferences.edit {
            putInt(KEY_DISMISSED_VERSION, release.versionCode)
            putLong(KEY_DISMISSED_UNTIL, System.currentTimeMillis() + DISMISS_DURATION_MS)
        }
        _state.value = AppUpdateState.Deferred(release)
    }

    private fun AppUpdateState.releaseOrNull(): AppUpdateRelease? = when (this) {
        is AppUpdateState.Available -> release
        is AppUpdateState.Deferred -> release
        is AppUpdateState.Downloading -> release
        is AppUpdateState.ReadyToInstall -> release
        is AppUpdateState.DownloadFailed -> release
        else -> null
    }

    private fun isDismissed(release: AppUpdateRelease): Boolean =
        release.versionCode <= preferences.getInt(KEY_DISMISSED_VERSION, 0) &&
            System.currentTimeMillis() < preferences.getLong(KEY_DISMISSED_UNTIL, 0L)

    private companion object {
        const val PREFERENCES_NAME = "darkflix_app_updates"
        const val KEY_DISMISSED_VERSION = "dismissed_version_code"
        const val KEY_DISMISSED_UNTIL = "dismissed_until"
        const val UPDATE_DIRECTORY = "updates"
        const val CHECK_INTERVAL_MS = 24 * 60 * 60 * 1_000L
        const val DISMISS_DURATION_MS = 24 * 60 * 60 * 1_000L
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        const val TAG = "DarkFlixUpdates"
    }
}

private class AppUpdateRepository(private val httpClient: OkHttpClient) {
    private val downloadClient = httpClient.newBuilder()
        .cache(null)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun fetchLatest(): AppUpdateRelease = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(LATEST_METADATA_URL)
            .header("Cache-Control", "no-cache")
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Update check failed with HTTP ${response.code}")
            if (response.request.url.scheme != "https") throw IOException("Update metadata did not use HTTPS")
            val responseBody = response.body ?: throw IOException("Update metadata response is empty")
            if (responseBody.contentLength() > MAX_METADATA_BYTES) throw IOException("Update metadata is too large")
            // Chunked responses have no length: read one byte past the cap instead of buffering everything.
            val source = responseBody.source()
            source.request(MAX_METADATA_BYTES + 1)
            if (source.buffer.size > MAX_METADATA_BYTES) throw IOException("Update metadata is too large")
            AppUpdateRelease.parse(source.buffer.readUtf8())
        }
    }

    suspend fun download(release: AppUpdateRelease, updateDirectory: File): File = withContext(Dispatchers.IO) {
        if (!updateDirectory.exists() && !updateDirectory.mkdirs()) {
            throw IOException("Could not create update cache directory")
        }
        val apkFile = File(updateDirectory, "DarkFlix-TV-${release.versionName}.apk")
        val partialFile = File(updateDirectory, "${apkFile.name}.part")
        // A file kept from a postponed download is reused when it still matches the published checksum.
        if (apkFile.isFile && apkFile.length() > 0 && sha256Of(apkFile).equals(release.sha256, ignoreCase = true)) {
            return@withContext apkFile
        }
        val request = Request.Builder()
            .url(release.apkUrl)
            .header("Cache-Control", "no-cache")
            .build()

        try {
            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("APK download failed with HTTP ${response.code}")
                if (response.request.url.scheme != "https") throw IOException("APK download did not use HTTPS")
                val body = response.body ?: throw IOException("APK download response is empty")
                if (body.contentLength() > MAX_APK_BYTES) throw IOException("APK exceeds the allowed size")

                val digest = MessageDigest.getInstance("SHA-256")
                var totalBytes = 0L
                body.byteStream().buffered().use { input ->
                    FileOutputStream(partialFile).buffered().use { output ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            totalBytes += count
                            if (totalBytes > MAX_APK_BYTES) throw IOException("APK exceeds the allowed size")
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                        }
                    }
                }
                val downloadedSha256 = digest.digest().toHex()
                if (!downloadedSha256.equals(release.sha256, ignoreCase = true)) {
                    throw IOException("APK SHA-256 verification failed")
                }
                if (totalBytes == 0L) throw IOException("APK download was empty")
                if (apkFile.exists() && !apkFile.delete()) throw IOException("Could not replace the cached APK")
                if (!partialFile.renameTo(apkFile)) throw IOException("Could not save the downloaded APK")
            }
        } catch (error: Exception) {
            partialFile.delete()
            throw error
        }
        apkFile
    }

    private companion object {
        const val LATEST_METADATA_URL =
            "https://github.com/Darkainz/DarkFlix-TV/releases/latest/download/latest.json"
        const val MAX_METADATA_BYTES = 16 * 1024L
        const val BUFFER_SIZE = 8 * 1024
        const val MAX_APK_BYTES = 300L * 1024 * 1024
    }
}

private fun sha256Of(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().toHex()
}

private fun ByteArray.toHex(): String = joinToString("") { byte ->
    "%02x".format(Locale.ROOT, byte.toInt() and 0xff)
}
