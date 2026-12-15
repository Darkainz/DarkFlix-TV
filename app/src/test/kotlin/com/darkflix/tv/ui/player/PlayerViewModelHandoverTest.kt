package com.darkflix.tv.ui.player

import android.content.SharedPreferences
import androidx.lifecycle.ViewModelStore
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.session.MediaSession
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.playback.CapturedStream
import com.darkflix.tv.playback.EpisodeDirection
import com.darkflix.tv.playback.FakeLibraryDao
import com.darkflix.tv.playback.FakeStreamProvider
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.playback.PlaybackSessionStore
import com.darkflix.tv.playback.PlayerPreferences
import com.darkflix.tv.playback.episode
import com.darkflix.tv.playback.managerOf
import com.darkflix.tv.playback.season
import com.darkflix.tv.playback.series
import com.darkflix.tv.playback.source
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy

/**
 * Lifecycle of the in-place episode change: the navigation replaces the player entry, which creates a
 * NEW [PlayerViewModel] for the same session and clears the old one. Exactly one of them may play and
 * save progress for the new episode.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelHandoverTest {
    private val dispatcher: TestDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val episodes = listOf(episode(1), episode(2), episode(3))
    private val media = series("a", seasons = listOf(season(1)))
    private val provider = FakeStreamProvider(
        id = "a",
        episodes = episodes,
        streamsFor = { request -> listOf(source("a", "vf-${request.episode?.number}", language = "VF")) },
    )
    private val sessions = PlaybackSessionStore()
    private val library = LibraryRepository(FakeLibraryDao())
    private val engine = FakeEngine()

    /** Stands for one navigation entry's store; every view model must end up cleared (its ticker never ends). */
    private val stores = mutableListOf<ViewModelStore>()

    private fun entryStore() = ViewModelStore().also { stores += it }

    /** Ends a test: runTest would otherwise run a still-alive ticker forever. */
    private fun clearAll() = stores.forEach(ViewModelStore::clear)
    private val sessionKey = sessions.put(
        PlaybackRequest(media, season(1, episodes), episode(1), source("a", "vf-1", language = "VF")),
    )

    private fun newViewModel(
        store: ViewModelStore,
        key: String = sessionKey,
        onEpisodeChanged: ((String, String?) -> Unit)?,
    ) = PlayerViewModel(
        engine = engine,
        sessionKey = key,
        sessions = sessions,
        providerManager = managerOf(provider),
        library = library,
        // No preferred languages: Media3's language normalisation needs android.text.TextUtils.
        preferences = PlayerPreferences(InMemoryPreferences("audio_language" to null, "subtitle_language" to null)),
        httpClient = OkHttpClient(),
        applicationScope = CoroutineScope(dispatcher),
        onEpisodeChanged = onEpisodeChanged,
    ).also { store.put("player", it) }

    @Test
    fun `when the host replaces the screen the old view model releases its player and never loads the new episode`() = runTest(dispatcher) {
        val changes = mutableListOf<Pair<String, String?>>()
        val oldStore = entryStore()
        val old = newViewModel(oldStore) { seasonId, episodeId -> changes += seasonId to episodeId }

        old.attach()
        runCurrent()
        val first = engine.players.single()
        first.positionMs = 300_000L
        advanceTimeBy(600) // one ticker round
        runCurrent()
        old.changeEpisode(EpisodeDirection.NEXT)
        runCurrent()

        assertEquals(listOf("season-1" to "s1e2"), changes)
        assertEquals("session replaced before the host is told", "s1e2", sessions.get(sessionKey)?.episode?.id)
        assertTrue("old player released", first.released)
        assertEquals("the old view model prepared only the first episode", 1, first.count("prepare"))
        assertEquals(1, engine.players.size)

        // The navigation then builds the new screen's view model for the same session key.
        val fresh = newViewModel(entryStore()) { _, _ -> }
        fresh.attach()
        runCurrent()
        assertEquals("s1e2", fresh.state.value.request?.episode?.id)
        assertEquals("one player per episode, never a third", 2, engine.players.size)
        assertEquals(1, engine.players[1].count("prepare"))

        // The old entry is finally cleared (after the transition): it must not touch the new episode.
        oldStore.clear()
        runCurrent()
        assertFalse(engine.players[1].released)
        assertNull("new episode untouched by the old view model", library.progress(media.id, 1, 2))
        assertEquals("old episode progress kept", 300_000L, library.progress(media.id, 1, 1)?.positionMs)
        clearAll()
    }

    @Test
    fun `a retired view model ignores retry, attach, stop and source change`() = runTest(dispatcher) {
        val old = newViewModel(entryStore()) { _, _ -> }
        old.attach()
        runCurrent()
        engine.players.single().positionMs = 300_000L
        advanceTimeBy(600) // one ticker round
        runCurrent()
        old.changeEpisode(EpisodeDirection.NEXT)
        runCurrent()
        val before = sessions.get(sessionKey)

        old.retry()
        old.attach()
        old.onStop()
        old.nextSource()
        old.changeEpisode(EpisodeDirection.NEXT)
        runCurrent()

        assertEquals("no player was created", 1, engine.players.size)
        assertEquals("session untouched", before, sessions.get(sessionKey))
        assertNull(library.progress(media.id, 1, 2))
        assertTrue(old.state.value.episodeBusy)
        clearAll()
    }

    @Test
    fun `without a host callback the new episode is played in place`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), onEpisodeChanged = null)
        vm.attach()
        runCurrent()
        vm.changeEpisode(EpisodeDirection.NEXT)
        runCurrent()

        assertEquals("s1e2", vm.state.value.request?.episode?.id)
        assertEquals(1, engine.players.size)
        assertEquals(2, engine.players.single().count("prepare"))
        assertFalse(engine.players.single().released)
        clearAll()
    }

    @Test
    fun `a cleared view model cannot load again`() = runTest(dispatcher) {
        val vmStore = entryStore()
        val vm = newViewModel(vmStore) { _, _ -> }
        vm.attach()
        runCurrent()
        vmStore.clear()
        runCurrent()
        assertTrue(engine.players.single().released)

        vm.retry()
        runCurrent()

        assertEquals(1, engine.players.size)
        assertEquals(1, engine.players.single().count("prepare"))
    }

    private fun embedSessionKey() = sessions.put(
        PlaybackRequest(
            media, season(1, episodes), episode(1),
            source("a", "web-1", language = "VF", kind = StreamKind.WEB_EMBED),
        ),
    )

    private val captured = CapturedStream(
        url = "https://cdn.example/stream/master.m3u8",
        headers = mapOf("Referer" to "https://a.example/"),
    )

    @Test
    fun `a stream captured from a web embed is played natively`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), embedSessionKey()) { _, _ -> }
        vm.attach()
        runCurrent()
        assertTrue("the embed starts as a page", vm.state.value.isEmbed)
        assertTrue(engine.players.isEmpty())

        vm.playCaptured(captured)
        runCurrent()

        assertFalse("now a native stream", vm.state.value.isEmbed)
        assertEquals(StreamKind.HLS, vm.state.value.request?.source?.kind)
        assertEquals(captured.url, vm.state.value.request?.source?.url)
        assertEquals(captured.headers, vm.state.value.request?.source?.headers)
        assertEquals(1, engine.players.single().count("prepare"))
        clearAll()
    }

    @Test
    fun `a captured stream that fails to play brings the web page back and is not captured again`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), embedSessionKey()) { _, _ -> }
        vm.attach()
        runCurrent()
        vm.playCaptured(captured)
        runCurrent()
        val player = engine.players.single()

        try {
            player.listener?.onPlayerError(playbackError())
            runCurrent()

            assertTrue("back on the page", vm.state.value.isEmbed)
            assertNull("no error dialog: the page is the fallback", vm.state.value.error)
            assertTrue("native player released", player.released)
            assertFalse("the page must not hand its stream over again", vm.canCapture(vm.state.value.request!!.source))
        } finally {
            clearAll()
        }
    }

    @Test
    fun `a manifest that is not http or https is refused`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), embedSessionKey()) { _, _ -> }
        vm.attach()
        runCurrent()

        vm.playCaptured(CapturedStream("file:///sdcard/x.m3u8", emptyMap()))
        runCurrent()

        assertTrue(vm.state.value.isEmbed)
        assertTrue(engine.players.isEmpty())
        clearAll()
    }
}

/** An [ExoPlayer] stand-in: a dynamic proxy that records calls and answers the few getters the view model reads. */
private class FakePlayer {
    val calls = mutableListOf<String>()
    var positionMs = 0L
    var released = false
    var listener: Player.Listener? = null

    fun count(name: String) = calls.count { it == name }

    val proxy: ExoPlayer = Proxy.newProxyInstance(
        ExoPlayer::class.java.classLoader,
        arrayOf(ExoPlayer::class.java),
        InvocationHandler { self, method, args ->
            when (method.name) {
                "equals" -> return@InvocationHandler self === args?.firstOrNull()
                "hashCode" -> return@InvocationHandler System.identityHashCode(self)
                "toString" -> return@InvocationHandler "FakePlayer"
            }
            calls += method.name
            when (method.name) {
                "release" -> released = true
                "addListener" -> listener = args?.firstOrNull() as? Player.Listener
                "getTrackSelectionParameters" -> return@InvocationHandler TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT
                "getCurrentPosition" -> return@InvocationHandler positionMs
                "getDuration" -> return@InvocationHandler 1_200_000L
                "getPlaybackState" -> return@InvocationHandler Player.STATE_READY
            }
            defaultFor(method.returnType)
        },
    ) as ExoPlayer
}

/**
 * A [PlaybackException] without running its constructor, which reads android.os.SystemClock (not available in
 * JVM unit tests). The view model only reads the error code from it.
 */
private fun playbackError(): PlaybackException {
    val unsafeClass = Class.forName("sun.misc.Unsafe")
    val field = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }
    val unsafe = field.get(null)
    return unsafeClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, PlaybackException::class.java) as PlaybackException
}

private fun defaultFor(type: Class<*>): Any? = when (type) {
    java.lang.Long.TYPE -> 0L
    java.lang.Integer.TYPE -> 0
    java.lang.Boolean.TYPE -> false
    java.lang.Float.TYPE -> 0f
    java.lang.Double.TYPE -> 0.0
    else -> null
}

private class FakeEngine : PlayerEngine {
    val players = mutableListOf<FakePlayer>()

    override fun createPlayer(): ExoPlayer = FakePlayer().also { players += it }.proxy

    override fun createMediaSource(source: StreamSource, client: OkHttpClient): MediaSource =
        Proxy.newProxyInstance(
            MediaSource::class.java.classLoader,
            arrayOf(MediaSource::class.java),
            InvocationHandler { self, method, args ->
                when (method.name) {
                    "equals" -> self === args?.firstOrNull()
                    "hashCode" -> System.identityHashCode(self)
                    else -> defaultFor(method.returnType)
                }
            },
        ) as MediaSource

    override fun createMediaSession(player: ExoPlayer, id: String): MediaSession? = null
}

/** Minimal in-memory [SharedPreferences] for [PlayerPreferences]. */
private class InMemoryPreferences(vararg initial: Pair<String, Any?>) : SharedPreferences {
    private val values = mutableMapOf<String, Any?>(*initial)

    override fun getAll(): MutableMap<String, *> = values
    override fun getString(key: String, defValue: String?): String? =
        if (key in values) values[key] as? String else defValue
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues
    override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = key in values
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        override fun putString(key: String, value: String?) = apply { pending[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values }
        override fun putInt(key: String, value: Int) = apply { pending[key] = value }
        override fun putLong(key: String, value: Long) = apply { pending[key] = value }
        override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
        override fun remove(key: String) = apply { pending[key] = null }
        override fun clear() = apply { values.clear() }
        override fun commit(): Boolean {
            values.putAll(pending)
            return true
        }

        override fun apply() {
            commit()
        }
    }
}
