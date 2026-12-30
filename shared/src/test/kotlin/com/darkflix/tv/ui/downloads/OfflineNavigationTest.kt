package com.darkflix.tv.ui.downloads

import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.download.DownloadItem
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.download.DownloadStatus
import com.darkflix.tv.playback.EpisodeDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineNavigationTest {
    private fun item(
        id: String,
        mediaId: String = "kitsu:1",
        title: String = "Black Clover",
        type: MediaType? = MediaType.ANIME,
        episodeId: String? = id,
        seasonNumber: Int? = 1,
        episodeNumber: Int? = 1,
        status: DownloadStatus = DownloadStatus.COMPLETED,
        bytes: Long = 100L,
        total: Long = 100L,
        createdAt: Long = 100L,
    ) = DownloadItem(
        id = id,
        mediaId = mediaId,
        seasonId = episodeId?.let { "s$seasonNumber" },
        episodeId = episodeId,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        title = title,
        episodeTitle = null,
        posterUrl = "https://img.example/$id.jpg",
        qualityLabel = "1080p",
        status = status,
        bytesDownloaded = bytes,
        totalBytes = total,
        errorMessage = null,
        createdAt = createdAt,
        updatedAt = createdAt,
        mediaType = type,
        backdropUrl = "https://img.example/back.jpg",
    )

    @Test
    fun `offline next follows the downloaded episodes in ascending order and skips the missing ones`() {
        val rows = listOf(
            item("s2e1", seasonNumber = 2, episodeNumber = 1),
            item("s1e3", seasonNumber = 1, episodeNumber = 3),
            item("s1e2", seasonNumber = 1, episodeNumber = 2, status = DownloadStatus.PAUSED, bytes = 40L),
            item("s1e1", seasonNumber = 1, episodeNumber = 1),
            item("film", mediaId = "tmdb:movie:9", title = "Heat", type = MediaType.MOVIE, episodeId = null, seasonNumber = null, episodeNumber = null),
            item("other", mediaId = "kitsu:2", title = "Death Note"), // another title
        )

        assertEquals("s1e3", DownloadRepository.adjacentCompleted(rows, "s1e1", EpisodeDirection.NEXT)?.id)
        assertEquals("s2e1", DownloadRepository.adjacentCompleted(rows, "s1e3", EpisodeDirection.NEXT)?.id)
        assertNull(DownloadRepository.adjacentCompleted(rows, "s2e1", EpisodeDirection.NEXT))
        assertEquals("s1e1", DownloadRepository.adjacentCompleted(rows, "s1e3", EpisodeDirection.PREVIOUS)?.id)
        assertNull(DownloadRepository.adjacentCompleted(rows, "s1e1", EpisodeDirection.PREVIOUS))
        // A paused episode is not playable offline: NEXT from E1 jumps over E2 to E3.
        assertNull(DownloadRepository.adjacentCompleted(rows, "s1e2", EpisodeDirection.NEXT))
        // A film has no adjacent episode.
        assertNull(DownloadRepository.adjacentCompleted(rows, "film", EpisodeDirection.NEXT))
        assertNull(DownloadRepository.adjacentCompleted(rows, "missing", EpisodeDirection.NEXT))
    }

    @Test
    fun `downloads are grouped into one title banner per anime, series or film`() {
        val rows = listOf(
            item("e2", episodeNumber = 2, status = DownloadStatus.PAUSED, bytes = 40L, createdAt = 300L),
            item("e1", episodeNumber = 1, createdAt = 100L),
            item("e3", episodeNumber = 3, status = DownloadStatus.DOWNLOADING, bytes = 50L, total = 200L, createdAt = 400L),
            item("film", mediaId = "tmdb:movie:9", title = "Heat", type = MediaType.MOVIE, episodeId = null, seasonNumber = null, episodeNumber = null),
            item("dn1", mediaId = "kitsu:2", title = "Death Note", episodeNumber = 1, status = DownloadStatus.FAILED, bytes = 0L, total = 0L),
        )

        val titles = DownloadsViewModel.groupDownloads(rows)

        // Active downloads first, then failed, then finished ones; alphabetical inside a same status.
        assertEquals(listOf("Black Clover", "Death Note", "Heat"), titles.map { it.title })
        val blackClover = titles.first()
        assertEquals(MediaType.ANIME, blackClover.type)
        assertEquals(listOf("e1", "e2", "e3"), blackClover.items.map { it.id })
        assertEquals(1, blackClover.completedCount)
        assertEquals(3, blackClover.items.size)
        assertEquals(DownloadStatus.DOWNLOADING, blackClover.status)
        assertEquals(true, blackClover.canPause)
        assertEquals(true, blackClover.canResume)
        assertEquals(true, blackClover.isSeries)
        assertEquals(listOf("https://img.example/back.jpg", "https://img.example/e1.jpg"), blackClover.bannerUrls)
        // (1 + 0.4 + 0.25) / 3 = 55 %.
        assertEquals(55, blackClover.percent)

        val film = titles.last()
        assertEquals(false, film.isSeries)
        assertEquals(true, film.allCompleted)
        assertEquals(100, film.percent)
        assertEquals(DownloadStatus.COMPLETED, film.status)
        assertEquals(100L, film.totalBytes)
    }
}
