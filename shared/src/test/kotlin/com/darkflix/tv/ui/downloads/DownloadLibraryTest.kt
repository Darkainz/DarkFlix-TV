package com.darkflix.tv.ui.downloads

import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.download.DownloadItem
import com.darkflix.tv.download.DownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadLibraryTest {
    private fun row(
        mediaId: String,
        episode: Int? = null,
        season: Int? = episode?.let { 1 },
        type: MediaType? = null,
        status: DownloadStatus = DownloadStatus.COMPLETED,
    ) = DownloadItem(
        id = "$mediaId:$season:$episode",
        mediaId = mediaId,
        seasonId = season?.let { "s$it" },
        episodeId = episode?.let { "e$it" },
        seasonNumber = season,
        episodeNumber = episode,
        title = mediaId,
        episodeTitle = null,
        posterUrl = null,
        qualityLabel = null,
        status = status,
        bytesDownloaded = 100L,
        totalBytes = 400L,
        errorMessage = null,
        createdAt = 0L,
        updatedAt = 0L,
        mediaType = type,
    )

    private fun title(vararg rows: DownloadItem) = DownloadsViewModel.groupDownloads(rows.toList()).single()

    private fun progress(
        mediaId: String,
        season: Int? = null,
        episode: Int? = null,
        positionMs: Long = 0L,
        completed: Boolean = false,
    ) = WatchProgress(
        key = LibraryRepository.progressKey(mediaId, season, episode),
        mediaId = mediaId,
        seasonId = null,
        episodeId = null,
        seasonNumber = season,
        episodeNumber = episode,
        episodeTitle = null,
        positionMs = positionMs,
        durationMs = 6_000_000L,
        completed = completed,
        updatedAt = 0L,
    )

    @Test
    fun `an anime is an anime, else episodes make a series and anything else a film`() {
        assertEquals(DownloadCategory.ANIMES, title(row("a", type = MediaType.ANIME)).category)
        assertEquals(DownloadCategory.ANIMES, title(row("a", 1, type = MediaType.ANIME)).category)
        assertEquals(DownloadCategory.SERIES, title(row("a", 1, type = MediaType.CARTOON)).category)
        assertEquals(DownloadCategory.SERIES, title(row("a", 1)).category)
        assertEquals(DownloadCategory.FILMS, title(row("a", type = MediaType.DOCUMENTARY)).category)
        assertEquals(DownloadCategory.FILMS, title(row("a")).category)
    }

    @Test
    fun `a film left midway resumes, a finished one is watched`() {
        val film = title(row("f"))

        val midway = watchSummary(film, listOf(progress("f", positionMs = 2_880_000L)))
        assertEquals(2_880_000L, midway.resumeMs)
        assertEquals(0.48f, midway.fraction, 0.001f)
        assertFalse(midway.allWatched)

        val done = watchSummary(film, listOf(progress("f", positionMs = 5_900_000L, completed = true)))
        assertTrue(done.allWatched)
        assertEquals(0L, done.resumeMs)
        assertEquals(0f, done.fraction, 0f)

        val untouched = watchSummary(film, emptyList())
        assertEquals(0L, untouched.resumeMs)
        assertFalse(untouched.allWatched)
    }

    @Test
    fun `episodes are matched by season and episode number`() {
        val show = title(row("s", 1), row("s", 2), row("s", 3))

        val some = watchSummary(
            show,
            listOf(
                progress("s", 1, 1, completed = true),
                // Another season's episode 2 says nothing about this one.
                progress("s", 2, 2, completed = true),
                progress("s", 1, 3, positionMs = 60_000L),
            ),
        )
        assertEquals(2, some.unwatchedCount)
        assertFalse(some.allWatched)
        assertEquals(0L, some.resumeMs)

        val none = watchSummary(show, emptyList())
        assertEquals(0, none.unwatchedCount)
        assertFalse(none.allWatched)

        val all = watchSummary(show, (1..3).map { progress("s", 1, it, completed = true) })
        assertEquals(0, all.unwatchedCount)
        assertTrue(all.allWatched)
    }

    @Test
    fun `only a real resolution is shown`() {
        assertEquals("1080p", resolutionLabel("1080p"))
        assertNull(resolutionLabel("Meilleure disponible"))
        assertNull(resolutionLabel("Qualité de la source"))
        assertNull(resolutionLabel(null))
    }

    @Test
    fun `rows of a category keep active and finished apart and hide the other categories`() {
        val rows = listOf(
            row("show", 1),
            row("show", 2, status = DownloadStatus.PAUSED),
            row("film"),
        )
        val active = DownloadsViewModel.groupDownloads(rows.filter { !it.isCompleted })
        val finished = DownloadsViewModel.groupDownloads(rows.filter { it.isCompleted })

        val all = downloadRows(active, finished, category = null)
        assertEquals(listOf("active:show", "done:film", "done:show"), all.map { it.key })

        val series = downloadRows(active, finished, DownloadCategory.SERIES)
        assertEquals(listOf("active:show", "done:show"), series.map { it.key })
        // Removing one section's row only lists that section's items.
        assertEquals(listOf(1), series.last().title.items.map { it.episodeNumber })
    }

    @Test
    fun `a film with an unfinished row is a film even next to finished series`() {
        val active = DownloadsViewModel.groupDownloads(listOf(row("film", status = DownloadStatus.QUEUED)))
        assertEquals(listOf("active:film"), downloadRows(active, emptyList(), DownloadCategory.FILMS).map { it.key })
        assertTrue(downloadRows(active, emptyList(), DownloadCategory.SERIES).isEmpty())
    }

    @Test
    fun `a row that left is succeeded by its title's other row, else by a neighbour`() {
        fun rows(vararg items: DownloadItem) = downloadRows(
            DownloadsViewModel.groupDownloads(items.filter { !it.isCompleted }),
            DownloadsViewModel.groupDownloads(items.filter { it.isCompleted }),
            category = null,
        )
        val queued = DownloadStatus.QUEUED
        val before = rows(row("a", status = queued), row("b", status = queued), row("c"))

        // "a" finished: its row moved to the other section.
        val finished = rows(row("a"), row("b", status = queued), row("c"))
        assertEquals("done:a", successorRow(before, finished, "active:a")?.key)

        // "b" is gone: the next row takes its place, or the previous one when it was the last.
        val without = rows(row("a", status = queued), row("c"))
        assertEquals("done:c", successorRow(before, without, "active:b")?.key)
        val last = rows(row("a", status = queued), row("b", status = queued))
        assertEquals("active:b", successorRow(before, last, "done:c")?.key)

        assertNull(successorRow(before, emptyList(), "active:a"))
    }

    @Test
    fun `confirming a removal never deletes a download that finished while the question was open`() {
        fun rows(vararg items: DownloadItem) = downloadRows(
            DownloadsViewModel.groupDownloads(items.filter { !it.isCompleted }),
            DownloadsViewModel.groupDownloads(items.filter { it.isCompleted }),
            category = null,
        )
        val queued = DownloadStatus.QUEUED

        // "Cancel" on a film that finished in the meantime: nothing is left to cancel.
        val cancel = rows(row("f", status = queued)).single()
        assertNull(stillRemovable(cancel, rows(row("f"))))

        // "Cancel" on a series: the episode that finished stays, the unfinished ones go.
        val series = rows(row("s", 1, status = queued), row("s", 2, status = queued)).single()
        val after = rows(row("s", 1), row("s", 2, status = queued))
        assertEquals(listOf(2), stillRemovable(series, after)?.items?.map { it.episodeNumber })

        // Deleting finished episodes leaves alone the one that finished after the question was asked.
        val done = rows(row("s", 1), row("s", 2, status = queued)).single { !it.active }
        assertEquals(listOf(1), stillRemovable(done, rows(row("s", 1), row("s", 2)))?.items?.map { it.episodeNumber })
    }

    @Test
    fun `used bytes count what is on the device`() {
        // Finished rows keep their whole size, unfinished ones what was written so far.
        assertEquals(500L, usedBytes(listOf(row("a"), row("b", status = DownloadStatus.DOWNLOADING))))
    }
}
