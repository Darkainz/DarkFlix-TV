package com.darkflix.tv.ui.downloads

import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.download.DownloadItem
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.playback.PlaybackRequest
import kotlinx.coroutines.flow.first

/**
 * Builds the offline playback request of a completed download, resuming where it was left. A film only
 * resumes when it was left midway; an episode resumes at its saved position.
 */
suspend fun DownloadRepository.playbackRequestWithResume(
    item: DownloadItem,
    library: LibraryRepository,
): PlaybackRequest? {
    val progress = runCatching { library.progressForMedia(item.mediaId).first() }.getOrNull().orEmpty()
    val startPositionMs = if (item.episodeId == null) {
        val film = progress.firstOrNull { it.episodeNumber == null } ?: progress.maxByOrNull { it.updatedAt }
        if (film != null && !film.completed && film.resumePositionMs > 0) film.resumePositionMs else 0L
    } else {
        progress.firstOrNull { it.episodeId == item.episodeId }?.resumePositionMs
            ?: progress.firstOrNull {
                it.seasonNumber == item.seasonNumber && it.episodeNumber == item.episodeNumber
            }?.resumePositionMs
            ?: 0L
    }
    return playbackRequest(item.id, startPositionMs)
}
