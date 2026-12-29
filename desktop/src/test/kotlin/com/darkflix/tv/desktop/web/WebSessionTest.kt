package com.darkflix.tv.desktop.web

import com.darkflix.tv.playback.CapturedStream
import com.darkflix.tv.playback.EmbedPlayback
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSessionTest {
    private var now = 1_000L
    private val captured = mutableListOf<CapturedStream>()
    private val positions = mutableListOf<Long>()
    private val keys = mutableListOf<String>()
    private val commands = mutableListOf<Pair<String, String>>()
    private var played = 0

    private val events = object : WebSession.Events {
        override fun captured(stream: CapturedStream) { captured += stream }
        override fun position(playback: EmbedPlayback) { positions += playback.positionMs }
        override fun played() { played++ }
        override fun key(key: String) { keys += key }
        override fun command(frame: String, command: String) { commands += frame to command }
    }

    private fun session(resumeAtMs: Long = 0L) =
        WebSession("https://player.example/embed/1", "Agent", resumeAtMs, 2 * 60_000L) { now }

    private fun message(kind: String, data: String, frame: String = "a") = JsonObject(
        mapOf("kind" to JsonPrimitive(kind), "frame" to JsonPrimitive(frame), "data" to JsonPrimitive(data)),
    )

    private fun WebSession.receive(vararg messages: JsonObject) = take(JsonArray(messages.toList()).toString(), events)

    @Test
    fun aPlaylistThePageAsksForIsCapturedWithItsFrameAsReferer() {
        session().receive(message("address", """{"url":"https://cdn.example/a/master.m3u8","origin":"https://frame.example"}"""))

        assertEquals("https://cdn.example/a/master.m3u8", captured.single().url)
        assertEquals("https://frame.example/", captured.single().headers["Referer"])
    }

    @Test
    fun whatIsNotHttpsOrNotAListIsIgnored() {
        val session = session()
        session.receive(message("address", """{"url":"http://cdn.example/a.m3u8","origin":"https://frame.example"}"""))
        session.take("not json", events)
        session.take("""[1,{"kind":"video"},null]""", events)

        assertTrue(captured.isEmpty())
        assertTrue(positions.isEmpty())
    }

    @Test
    fun theLongestVideoDrivesAndGetsTheCommands() {
        val session = session()
        session.receive(message("video", "10:5400:0", "film"), message("video", "3:200:0", "advert"))
        session.toggle(events)

        assertEquals(listOf(10_000L), positions)
        assertEquals("film", commands.single().first)
    }

    @Test
    fun aResumedVideoIsTakenToItsPlaceBeforeItsPositionIsKept() {
        val session = session(resumeAtMs = 600_000L)
        session.receive(message("video", "2:5400:0"))

        assertEquals("a" to "seek:598", commands.single())
        assertTrue(positions.isEmpty())
    }

    @Test
    fun tenSecondsOfTheTitleCountOnce() {
        val session = session()
        for (second in 0..12) {
            session.receive(message("video", "${second + 1}:5400:0"))
            now += 1_000L
        }

        assertEquals(1, played)
        now += 120_000L
        assertFalse(session.silent())
    }

    @Test
    fun aPageThatNeverPlaysIsSaidSilentOnce() {
        val session = session()
        now += 24_000L
        assertFalse(session.silent())
        now += 2_000L
        assertTrue(session.silent())
        assertFalse(session.silent())
    }

    @Test
    fun aPageTheViewerTouchedIsNeverSkipped() {
        val session = session()
        session.receive(message("acted", ""), message("key", "f"))
        now += 120_000L

        assertFalse(session.silent())
        assertEquals(listOf("f"), keys)
    }

    @Test
    fun aQuotedAnswerIsUnquoted() {
        assertEquals("[]", unquote("\"[]\""))
        assertEquals("""[{"kind":"key"}]""", unquote("""[{"kind":"key"}]"""))
    }
}
