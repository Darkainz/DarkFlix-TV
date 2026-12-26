package com.darkflix.tv.playback

import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Tells a host page that says its file is gone, before "Lecture auto" spends 15 to 25 seconds opening it.
 * About a third of the pages behind the web sources are gone. Only a clear answer counts: a page that is
 * slow, refuses or answers oddly may still play, so it is kept.
 */
object DeadLink {
    /** A page that says its file is gone is short; a real player page is far longer than this. */
    const val SMALL_PAGE_BYTES = 2_000L

    /**
     * Most of a page read to judge it. Some hosts wrap their "file not found" in kilobytes of scripts and
     * styles, so a longer page is judged on what it shows (see [showsOnlyGone]).
     */
    const val MAX_PAGE_BYTES = 65_536L

    /** What a gone page has to say fits in a few sentences. */
    private const val MAX_GONE_TEXT = 1_500

    private val GONE = Regex(
        "(?i)file (was )?(not found|deleted|removed)|no longer available|video unavailable|has been removed|" +
            "expired|introuvable|n.existe plus|supprim",
    )

    /** Stricter than [GONE], which a long page could match by chance. */
    private val GONE_LONG = Regex(
        "(?i)(file|video|page) (was |is )?(not found|deleted|removed)|no longer available|video unavailable|" +
            "has been (removed|deleted)|404 ?[-:|]? ?(page )?not found|could not be found|domain (name )?(is|may be) for sale|(fichier|vid[ée]o) (introuvable|supprim)",
    )
    private val HIDDEN = Regex("(?is)<(script|style|noscript|svg|template)\\b.*?</\\1\\s*>|<!--.*?-->")
    private val PLAYER = Regex("(?i)<(video|iframe|embed|object)\\b")
    private val TAG = Regex("<[^>]*>")
    private val SPACES = Regex("\\s+")

    /** [body] is the start of the page, [complete] true when it is the whole page. */
    fun isDead(code: Int, body: String, complete: Boolean): Boolean = when (code) {
        404, 410 -> true
        in 200..299 -> complete &&
            (if (body.length <= SMALL_PAGE_BYTES) GONE.containsMatchIn(body) else showsOnlyGone(body))
        else -> false
    }

    /** Whether the page holds no player and shows little more than the news that its file is gone. */
    private fun showsOnlyGone(body: String): Boolean {
        val shown = HIDDEN.replace(body, " ")
        if (PLAYER.containsMatchIn(shown)) return false
        return saysGone(TAG.replace(shown, " "))
    }

    /** Whether [text], all that a page without a player shows, is little more than the news that its file is gone. */
    fun saysGone(text: String): Boolean {
        val short = SPACES.replace(text, " ").trim()
        return short.length <= MAX_GONE_TEXT && GONE_LONG.containsMatchIn(short)
    }

    /**
     * Run in an opened page: the text it shows, or nothing when it holds a player. The check made beforehand
     * is short, and a slow connection lets a gone page through.
     */
    const val SHOWN_TEXT_SCRIPT =
        "(() => { const big = e => e.offsetWidth > 300 && e.offsetHeight > 150;" +
            "if (document.querySelector('video') || [...document.querySelectorAll('iframe,embed,object')].some(big)) return '';" +
            "return (document.title + ' | ' + (document.body ? document.body.innerText : '')).slice(0, 2000); })()"
}

/** Asks the host of a web source whether its page still holds the video. */
class HttpDeadLinkChecker(client: OkHttpClient) {
    private val client = client.newBuilder().callTimeout(CHECK_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()

    suspend fun isDead(source: StreamSource): Boolean {
        if (source.kind != StreamKind.WEB_EMBED) return false
        val url = source.url.toHttpUrlOrNull() ?: return false
        val request = try {
            Request.Builder().url(url).apply { source.headers.forEach { (name, value) -> header(name, value) } }.build()
        } catch (error: IllegalArgumentException) {
            return false
        }
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            // "Lecture auto" may have moved on: the host is no longer waited for.
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) = continuation.resume(false)

                    override fun onResponse(call: Call, response: Response) {
                        val dead = try {
                            response.use { read(it) }
                        } catch (error: IOException) {
                            false
                        }
                        continuation.resume(dead)
                    }
                },
            )
        }
    }

    private fun read(response: Response): Boolean {
        val body = response.body?.source()
        // One byte past the limit tells a whole page from the start of a longer one.
        val complete = body?.request(DeadLink.MAX_PAGE_BYTES + 1) != true
        val text = body?.buffer?.let { it.readUtf8(minOf(it.size, DeadLink.MAX_PAGE_BYTES + 1)) }.orEmpty()
        return DeadLink.isDead(response.code, text, complete)
    }

    private companion object {
        /** Most hosts answer within a second; a slower one is given the benefit of the doubt. */
        const val CHECK_TIMEOUT_MS = 2_500L
    }
}
