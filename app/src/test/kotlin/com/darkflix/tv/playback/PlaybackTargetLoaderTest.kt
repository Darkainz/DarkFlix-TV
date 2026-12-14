package com.darkflix.tv.playback

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTargetLoaderTest {

    private val episodes = listOf(episode(1), episode(2))

    @Test
    fun `movie target needs no provider call`() = runTest {
        val provider = FakeStreamProvider(id = "a")
        val loader = PlaybackTargetLoader({ series("a") }, managerOf(provider))

        val result = loader.load("tmdb:tv:1", null, null)

        val target = (result as PlaybackTargetResult.Found).target
        assertNull(target.season)
        assertNull(target.episode)
    }

    @Test
    fun `snapshot without seasons loads details then episodes`() = runTest {
        val detailed = series("a", seasons = listOf(season(1)))
        val provider = FakeStreamProvider(id = "a", details = detailed, episodes = episodes)
        val loader = PlaybackTargetLoader({ series("a") }, managerOf(provider))

        val result = loader.load("tmdb:tv:1", "season-1", "s1e2")

        val target = (result as PlaybackTargetResult.Found).target
        assertEquals("tmdb:tv:1", target.media.id)
        assertEquals(2, target.episode?.number)
        assertEquals(2, target.season?.episodes?.size)
        assertEquals(2, target.media.seasons.single().episodes.size)
        assertEquals(1, provider.episodesCalls)
    }

    @Test
    fun `loaded seasons are used as they are`() = runTest {
        val provider = FakeStreamProvider(id = "a")
        val known = series("a", seasons = listOf(season(1, episodes = episodes)))
        val loader = PlaybackTargetLoader({ known }, managerOf(provider))

        val result = loader.load("tmdb:tv:1", null, "s1e1")

        assertEquals(1, (result as PlaybackTargetResult.Found).target.episode?.number)
        assertEquals(0, provider.episodesCalls)
    }

    @Test
    fun `unknown media or episode is reported`() = runTest {
        val provider = FakeStreamProvider(id = "a", details = series("a", seasons = listOf(season(1))), episodes = episodes)
        assertEquals(
            PlaybackTargetResult.MediaNotFound,
            PlaybackTargetLoader({ null }, managerOf(provider)).load("x", null, null),
        )
        val result = PlaybackTargetLoader({ series("a") }, managerOf(provider)).load("tmdb:tv:1", "season-1", "s1e9")
        assertTrue(result is PlaybackTargetResult.EpisodeNotFound)
        val noSeason = PlaybackTargetLoader({ series("a") }, managerOf(provider)).load("tmdb:tv:1", "season-7", "s7e1")
        assertTrue(noSeason is PlaybackTargetResult.EpisodeNotFound)
    }
}
