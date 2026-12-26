package com.darkflix.tv.ui.components

import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.ui.episode
import com.darkflix.tv.ui.media
import com.darkflix.tv.ui.season
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PresentationLogicTest {

    private fun progress(
        episode: Episode?,
        positionMs: Long,
        durationMs: Long = 1_500_000,
        completed: Boolean = false,
        updatedAt: Long = 1,
    ) = WatchProgress(
        key = "k${episode?.id}",
        mediaId = "m",
        seasonId = episode?.let { "season-${it.seasonNumber}" },
        episodeId = episode?.id,
        seasonNumber = episode?.seasonNumber,
        episodeNumber = episode?.number,
        episodeTitle = episode?.title,
        positionMs = positionMs,
        durationMs = durationMs,
        completed = completed,
        updatedAt = updatedAt,
    )

    @Test
    fun `formatting only shows known facts`() {
        assertEquals("1 h 52 min", MediaFormat.runtime(112))
        assertEquals("45 min", MediaFormat.runtime(45))
        assertNull(MediaFormat.runtime(null))
        assertEquals("★ 8,4", MediaFormat.rating(8.42))
        assertEquals("Film", MediaFormat.metadataLine(media("a", "Heat")))
        assertEquals("S2 E5 · 12 min restantes", MediaFormat.progressLabel(progress(episode(5, 2), 0, 12 * 60_000)))
        assertEquals("Non renseigné", MediaFormat.configDisplay(null, secret = true))
        assertEquals("••••••••", MediaFormat.configDisplay("token", secret = true))
    }

    @Test
    fun `movie play action resumes only after a real start`() {
        val heat = media("a", "Heat")
        assertEquals("Lecture", resolvePlayAction(heat, listOf(progress(null, 10_000))).label)
        val resume = resolvePlayAction(heat, listOf(progress(null, 600_000)))
        assertEquals("Reprendre", resume.label)
        assertEquals(PlayTarget.Sources(heat.id), resume.target)
    }

    @Test
    fun `series play action moves to the next episode after a finished one`() {
        val s1 = season(1, episodes = listOf(episode(1), episode(2)))
        val s2 = season(2, episodes = listOf(episode(1, season = 2)))
        val show = media("a", "Show", type = MediaType.SERIES, seasons = listOf(s1, s2))

        val afterFirst = resolvePlayAction(show, listOf(progress(episode(1), 1_490_000, completed = true)))
        assertEquals(PlayTarget.Sources(show.id, s1.id, "s1e2"), afterFirst.target)
        val afterSeason = resolvePlayAction(show, listOf(progress(episode(2), 1_490_000, completed = true)))
        assertEquals(PlayTarget.Sources(show.id, s2.id, "s2e1"), afterSeason.target)
        assertEquals(PlayTarget.Episodes(show.id), resolvePlayAction(show.copy(seasons = emptyList()), emptyList()).target)
    }

    @Test
    fun `next episode prefers the unfinished one`() {
        val s1 = season(1)
        val episodes = listOf(episode(1), episode(2), episode(3))
        val list = listOf(
            progress(episode(1), 1_490_000, completed = true, updatedAt = 1),
            progress(episode(3), 200_000, updatedAt = 2),
        )
        assertEquals("s1e3", nextEpisodeToWatch(episodes, s1, list)?.id)
        assertEquals("s1e1", nextEpisodeToWatch(episodes, s1, emptyList())?.id)
    }

    @Test
    fun `image candidates keep only web urls in fallback order`() {
        val m = media("a", "Heat").copy(posterUrl = "https://p", backdropUrl = "javascript:alert(1)", catalogPosterUrl = "http://c")
        assertEquals(listOf("https://p", "http://c"), posterUrls(m))
        val e = episode(1).copy(posterUrl = null, fallbackPosterUrls = listOf("https://f1", "file:///x"))
        assertEquals(listOf("https://f1", "https://s"), episodeThumbnailUrls(e, season(1).copy(posterUrl = "https://s"), m))
    }
}
