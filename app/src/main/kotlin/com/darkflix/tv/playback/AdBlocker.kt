package com.darkflix.tv.playback

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Host-based blocker for ads and trackers loaded by the embedded web player.
 *
 * A request is blocked when its host is exactly one of [BLOCKED_ROOTS] or a subdomain of one
 * ("stats.g.doubleclick.net" matches "doubleclick.net", "notdoubleclick.net" does not). Matching is
 * case-insensitive and tolerates a trailing dot, a port, user info and any path or query.
 *
 * The list is deliberately small, explicit and compiled in: no remote list is downloaded. It is only
 * applied to the sub-resources and navigations of the embed WebView, never to native playback or to
 * the content providers' own API calls. Blocked URLs are never logged.
 */
object AdBlocker {
    /**
     * Registrable domains of ad servers and trackers, lowercase, without a leading dot.
     * The first group is the original list of the LiliWatch player; the other groups are
     * well-known ad networks and trackers commonly injected into web video players.
     * Extend it here: one root covers all of its subdomains.
     */
    val BLOCKED_ROOTS: List<String> = listOf(
        // Google ads and analytics (original list).
        // Explicit pop-up ads injected by a Movix player page.
        "pgo99.com",
        "autorepairworcester.com",
        "adservice.google.com",
        "adservice.google.de",
        "analytics.google.com",
        "doubleclick.net",
        "google-analytics.com",
        "googleadservices.com",
        "googlesyndication.com",
        "googletagmanager.com",
        "googletagservices.com",
        "imasdk.googleapis.com",
        // Ad exchanges and retargeting.
        "adnxs.com",
        "adsrvr.org",
        "adform.net",
        "amazon-adsystem.com",
        "criteo.com",
        "openx.net",
        "pubmatic.com",
        "rubiconproject.com",
        "taboola.com",
        "outbrain.com",
        // Pop-up, pop-under and push ad networks.
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "juicyads.com",
        "clickadu.com",
        "hilltopads.net",
        "adsterra.com",
        "highperformanceformat.com",
        "a-ads.com",
        "adcash.com",
        "ad-maven.com",
        "admaven.com",
        "bidvertiser.com",
        "trafficjunky.com",
        "trafficstars.com",
        "tsyndicate.com",
        "yllix.com",
        "ero-advertising.com",
        "adtng.com",
        // More exchanges and native-ad networks.
        "mgid.com",
        "adskeeper.com",
        "revcontent.com",
        "zedo.com",
        "smartadserver.com",
        "casalemedia.com",
        "indexww.com",
        "lijit.com",
        "sharethrough.com",
        "teads.tv",
        "33across.com",
        "yieldmo.com",
        "tapad.com",
        // Push-notification bait and fake browser prompts injected over some embed players.
        "wriestgarrick.com",
        "exflectsulpha.com",
        // Measurement and analytics.
        "scorecardresearch.com",
        "moatads.com",
        "hotjar.com",
        "quantserve.com",
        "chartbeat.net",
    )

    /** Whether [url] (absolute or protocol-relative) points to a blocked host. Relative or invalid URLs are never blocked. */
    fun shouldBlock(url: String): Boolean = hostOf(url)?.let(::isBlockedHost) ?: false

    /** Whether [host] is a blocked root or one of its subdomains. */
    fun isBlockedHost(host: String): Boolean {
        val normalized = host.trim().lowercase(Locale.ROOT).trimEnd('.')
        if (normalized.isEmpty()) return false
        return BLOCKED_ROOTS.any { root -> normalized == root || normalized.endsWith(".$root") }
    }

    /**
     * Host of an absolute or protocol-relative URL, lowercase and without trailing dot, or null when
     * there is none. Lenient on purpose: embed URLs often hold characters `java.net.URI` rejects.
     */
    internal fun hostOf(url: String): String? {
        val trimmed = url.trim()
        val afterScheme = when {
            trimmed.startsWith("//") -> trimmed.substring(2)
            else -> trimmed.indexOf("://").takeIf { it > 0 }?.let { trimmed.substring(it + 3) } ?: return null
        }
        val authority = afterScheme.takeWhile { it != '/' && it != '?' && it != '#' && it != '\\' }
        val hostPort = authority.substringAfterLast('@')
        if (hostPort.startsWith("[")) return null // IPv6 literal: not an ad domain.
        val host = hostPort.substringBefore(':').lowercase(Locale.ROOT).trimEnd('.')
        return host.takeIf { it.isNotEmpty() }
    }
}

/** Thread-safe count of requests blocked during one embedded player session (in memory only). */
class AdBlockCounter {
    private val blocked = AtomicInteger(0)

    /** Number of blocked requests so far. */
    val count: Int get() = blocked.get()

    /** Records one blocked request and returns the new total. */
    fun increment(): Int = blocked.incrementAndGet()

    companion object {
        /** Discreet status line for [count] blocked requests, or null when nothing was blocked. */
        fun hint(count: Int): String? =
            if (count <= 0) null else AppStrings.plural(R.plurals.ads_blocked, count, count)
    }
}
