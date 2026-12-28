package com.darkflix.tv.desktop.web

import com.darkflix.tv.playback.CapturedStream
import com.darkflix.tv.playback.EmbedPlayback
import com.darkflix.tv.playback.EmbedRemote
import com.darkflix.tv.playback.EmbedResume
import com.darkflix.tv.playback.StreamCapturer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What a web reader's page tells the app, turned into what the player needs: the stream to play natively,
 * the position of the page's own video, the keys pressed in it. The page is not trusted: it can send
 * anything, so every message is read strictly.
 */
class WebSession(
    embedUrl: String,
    userAgent: String,
    resumeAtMs: Long,
    /** Shortest video taken for the title itself rather than an advert. */
    private val contentMinMs: Long,
    private val clock: () -> Long,
) {
    interface Events {
        fun captured(stream: CapturedStream)
        fun position(playback: EmbedPlayback)

        /** The title's video has been playing long enough to count as working. */
        fun played()
        fun key(key: String)

        /** The pointer moved over the page, which the window does not see. */
        fun moved() {}
        fun command(frame: String, command: String)
    }

    private val capturer = StreamCapturer(embedUrl, userAgent)
    private val resume = EmbedResume(resumeAtMs)
    private val openedAt = clock()

    private var frame: String? = null
    private var frameSeenAt = 0L
    private var frameDuration = 0L
    private var playingSince = 0L
    private var countedAsPlayed = false

    /** The viewer clicked or typed in the page: it is theirs, and is never skipped. */
    private var viewerActed = false
    private var sawVideo = false
    private var reportedSilent = false
    private var playing = false

    /** [messages] is the JSON array the top page hands over. */
    fun take(messages: String, events: Events) {
        val list = runCatching { Json.parseToJsonElement(messages) }.getOrNull() as? JsonArray ?: return
        for (message in list.take(MAX_MESSAGES)) {
            val entry = message as? JsonObject ?: continue
            val kind = entry.text("kind") ?: continue
            val from = entry.text("frame") ?: continue
            val data = entry.text("data") ?: continue
            when (kind) {
                "acted" -> viewerActed = true
                "key" -> events.key(data)
                "moved" -> events.moved()
                "address" -> address(data, events)
                "video" -> video(from, data, events)
            }
        }
    }

    private fun address(data: String, events: Events) {
        val entry = runCatching { Json.parseToJsonElement(data) }.getOrNull() as? JsonObject ?: return
        val url = entry.text("url")?.takeIf { it.startsWith("https://") } ?: return
        val origin = entry.text("origin")?.takeIf { it.startsWith("https://") && '\r' !in it && '\n' !in it }
        val headers = if (origin == null) emptyMap() else mapOf("Referer" to "$origin/", "Origin" to origin)
        capturer.onRequest(url, headers)?.let(events::captured)
    }

    /** The longest video drives: a shorter one is an advert or a preview. */
    private fun video(from: String, data: String, events: Events) {
        val report = EmbedRemote.parse(data) ?: return
        val now = clock()
        sawVideo = true
        val stale = now - frameSeenAt > STALE_MS
        if (from != frame) {
            if (!stale && report.durationMs <= frameDuration) return
            frame = from
            playingSince = 0L
        }
        frameSeenAt = now
        frameDuration = report.durationMs
        playing = report.isPlaying
        if (!report.isContent(contentMinMs)) return
        resume.seekFor(report, now, EmbedPlayback.FULL_LENGTH_MS)?.let { events.command(from, EmbedRemote.seek(it)) }
        val kept = resume.keep(report, now) ?: return
        events.position(report.copy(positionMs = kept))
        if (!report.isPlaying) {
            playingSince = 0L
            return
        }
        if (playingSince == 0L) playingSince = now
        if (!countedAsPlayed && now - playingSince >= PLAYED_MS) {
            countedAsPlayed = true
            events.played()
        }
    }

    /** True once, when the page has had its time and never played the title. */
    fun silent(): Boolean {
        if (reportedSilent || viewerActed || countedAsPlayed || playingSince != 0L) return false
        if (clock() - openedAt < if (sawVideo) HELD_MS else SILENT_MS) return false
        reportedSilent = true
        return true
    }

    /** Whether a page reported silent may still be dropped: the viewer has not started it meanwhile. */
    fun stillSilent(): Boolean = !viewerActed && !countedAsPlayed && playingSince == 0L

    fun pause(events: Events): Boolean = send(events, EmbedRemote.PAUSE)

    /** Applies a player key to the frame holding the video; false when there is none. */
    fun toggle(events: Events): Boolean = send(events, EmbedRemote.TOGGLE)

    fun seek(deltaMs: Long, events: Events): Boolean = send(events, EmbedRemote.seek(deltaMs))

    fun mute(muted: Boolean, events: Events): Boolean = send(events, if (muted) EmbedRemote.MUTE else EmbedRemote.UNMUTE)

    val isPlaying: Boolean get() = playing

    private fun send(events: Events, command: String): Boolean {
        val target = frame ?: return false
        events.command(target, command)
        return true
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private companion object {
        const val MAX_MESSAGES = 400
        const val STALE_MS = 2_000L
        const val PLAYED_MS = 10_000L
        const val SILENT_MS = 25_000L

        /** A page showing only an advert or a held player gets longer: the viewer may be about to act. */
        const val HELD_MS = 60_000L
    }
}
