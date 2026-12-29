package com.darkflix.tv.ui.player

import com.darkflix.tv.core.SettingsFile
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.playback.FakeStreamProvider
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.playback.PlaybackSessionStore
import com.darkflix.tv.playback.PlayerPreferences
import com.darkflix.tv.playback.SourceMemory
import com.darkflix.tv.playback.source
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.TwoLevelProviderCache
import com.darkflix.tv.ui.MainDispatcherRule
import com.darkflix.tv.ui.testLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

/** The viewer's own switch of source in the player. */
@OptIn(ExperimentalCoroutinesApi::class)
class SwitchSourceTest {
    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())

    private class NoSettings : SettingsFile {
        override fun getString(key: String, default: String?) = default
        override fun getBoolean(key: String, default: Boolean) = default
        override fun getInt(key: String, default: Int) = default
        override fun getFloat(key: String, default: Float) = default
        override fun keys() = emptySet<String>()
        override fun edit(changes: SettingsFile.Editor.() -> Unit) = Unit
    }

    private class FakeController(
        key: String,
        sessions: PlaybackSessionStore,
        manager: ProviderManager,
        scope: CoroutineScope,
    ) : PlaybackController(
        key, sessions, manager, testLibrary(), PlayerPreferences(NoSettings()), scope, null, { 0L },
        SourceMemory.None, { true }, { true },
    ) {
        val loaded = mutableListOf<Pair<StreamSource, Long>>()
        var position: Long? = null

        override val nativePositionMs: Long? get() = position
        override val nativeDurationMs: Long? get() = 0L
        override val nativePlaying: Boolean? get() = position != null
        override val nativePlayWhenReady: Boolean? get() = position?.let { true }
        override val nativeEnded = false
        override val nativeIdle = false
        override fun playNative() = Unit
        override fun pauseNative() = Unit
        override fun seekNative(positionMs: Long) = Unit
        override fun setNativeMuted(muted: Boolean) = Unit
        override fun setNativeSpeed(speed: Float) = Unit

        override fun startNative(source: StreamSource, positionMs: Long, playNow: Boolean, anyQuality: Boolean) {
            loaded += source to positionMs
            position = positionMs
        }

        override fun releaseNative() {
            position = null
        }
    }

    private val first = source("a", "one")
    private val second = source("a", "two")
    private val movie = Media(id = "test:movie", title = "Film", type = MediaType.MOVIE)
    private val sessions = PlaybackSessionStore()
    private lateinit var key: String

    private fun play(
        current: StreamSource = first,
        failResolve: Set<String> = emptySet(),
        body: TestScope.(FakeController) -> Unit,
    ) = runTest(main.dispatcher) {
        val manager = ProviderManager(
            providers = listOf(FakeStreamProvider("a", failResolve = failResolve)),
            settings = InMemoryProviderSettings(),
            cache = TwoLevelProviderCache(store = null),
            workContext = EmptyCoroutineContext,
        )
        key = sessions.put(PlaybackRequest(movie, null, null, current, alternatives = listOf(second), auto = true))
        val controller = FakeController(key, sessions, manager, backgroundScope)
        controller.attach()
        runCurrent()
        try {
            body(controller)
        } finally {
            // The ticker never ends by itself.
            controller.detach()
        }
    }

    @Test
    fun `the chosen source takes over where the video is, and the one left stays listed`() = play { controller ->
        controller.position = 42_000L

        controller.switchSource(second)
        assertEquals("a/two", controller.state.value.switchingSource)
        runCurrent()

        val (loaded, positionMs) = controller.loaded.last()
        assertEquals(second.url + "?resolved", loaded.url)
        assertEquals(42_000L, positionMs)
        val request = sessions.get(key)!!
        assertEquals("two", request.source.id)
        assertEquals(listOf("one"), request.alternatives.map { it.id })
        assertEquals(false, request.auto)
        assertNull(controller.state.value.switchingSource)
    }

    @Test
    fun `a source that cannot be prepared leaves the video playing`() = play(failResolve = setOf("two")) { controller ->
        controller.switchSource(second)
        runCurrent()

        assertEquals(1, controller.loaded.size)
        assertEquals("one", controller.state.value.request?.source?.id)
        assertEquals("Lien expiré.", controller.state.value.notice)
        assertNull(controller.state.value.switchingSource)
        assertNull(controller.state.value.error)
    }

    @Test
    fun `going back to a source already played asks for its link again`() =
        play(current = first.copy(url = "https://a.example/expired", resolverKey = null, unresolved = first)) { controller ->
            controller.switchSource(second)
            runCurrent()

            controller.switchSource(sessions.get(key)!!.alternatives.single())
            runCurrent()

            assertEquals(first.url + "?resolved", controller.loaded.last().first.url)
        }
}
