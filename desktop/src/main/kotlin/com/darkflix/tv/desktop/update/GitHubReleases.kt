package com.darkflix.tv.desktop.update

import dev.nucleusframework.updater.NucleusUpdater
import dev.nucleusframework.updater.UpdateInfo
import dev.nucleusframework.updater.UpdateResult
import dev.nucleusframework.updater.provider.GitHubProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

/**
 * The project's GitHub releases, read by Nucleus's updater: the `latest.yml` (or `beta.yml`) published
 * beside the installer gives its SHA-512, which is checked before anything runs. A beta also follows the
 * stable releases.
 */
class GitHubReleases : Releases {
    private val updater = NucleusUpdater { provider = GitHubProvider("Darkainz", "DarkFlix-TV") }
    private var found: UpdateInfo? = null

    override val supported: Boolean get() = updater.isUpdateSupported()

    override suspend fun newer(): String? = when (val result = updater.checkForUpdates()) {
        is UpdateResult.Available -> result.info.also { found = it }.version
        is UpdateResult.Error -> throw result.exception
        else -> null
    }

    override fun download(): Flow<Download> =
        updater.downloadUpdate(checkNotNull(found)).map { Download(it.percent.toInt(), it.file) }

    override fun install(installer: File) = updater.installAndRestart(installer)
}
