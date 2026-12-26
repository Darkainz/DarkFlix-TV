package com.darkflix.tv.playback

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Plurals
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Host-based blocker for ads and trackers loaded by the embedded web player.
 *
 * A request is blocked when its host is exactly one of [BLOCKED_ROOTS] or a subdomain of one
 * ("stats.g.doubleclick.net" matches "doubleclick.net", "notdoubleclick.net" does not). Matching is
 * case-insensitive and tolerates a trailing dot, a port, user info and any path or query.
 *
 * Networks that rotate random domains are recognised by the shape of their script addresses instead
 * (see [AD_SHAPES]).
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
        // Ad scripts of the free video hosts, some of them pornographic.
        "llvpn.com",
        "uqcdn-ad.com",
        "fastchunk.net",
        "acscdn.com",
        "fozekikikiminu.com",
        "runative-syndicate.com",
        "rtmark.net",
        "usrpubtrck.com",
        "uuidksinc.net",
        "pxltag.com",
        "nresystems.com",
        "yamaexchange.com",
        "cruzswim.org",
        "luugy.com",
        "flushpersist.com",
        "portalfluently.com",
        "protrafficinspector.com",
        "realizationnewestfangs.com",
        "adsco.re",
        "blockadsnot.com",
        "xadsmart.com",
        "ntwkbc21.com",
        "ntwkbc42.com",
        // Measurement and analytics.
        "scorecardresearch.com",
        "moatads.com",
        "hotjar.com",
        "quantserve.com",
        "chartbeat.net",
    )

    /**
     * Shapes of the script addresses of ad networks that change their random domain every few days, which
     * no list of hosts can follow. Each is strict enough to leave players, media and libraries alone: the
     * whole address after the scheme has to match.
     */
    private val AD_SHAPES = listOf(
        // xx.randomword.com/AbCdEfGhIjKl/123456
        Regex("[a-z]{2}\\.[a-z]{8,}\\.[a-z]{2,6}/(?=[a-zA-Z0-9]*[A-Z0-9])[a-zA-Z0-9]{10,24}/(\\d{4,7}|[a-zA-Z]{5})/?"),
        // word.randomword.cyou/gd/123456 and randomword.cyou/cuid/?...
        Regex("([a-z]+\\.)?[a-z]{8,}\\.cyou/(gd/\\d{4,7}|cuid/).*"),
        // randomword.com/ab/cd/ef/abcdef<26 more hexadecimal digits>.js
        Regex("[a-z0-9.-]+/([0-9a-f]{2})/([0-9a-f]{2})/([0-9a-f]{2})/\\1\\2\\3[0-9a-f]{26}\\.js"),
        // randomword.com/1/<32 hexadecimal digits>
        Regex("[a-z]+\\.[a-z]{2,6}/\\d{1,2}/[0-9a-f]{32}(\\?.*)?"),
        // dxxxxxxxxxxxxx.cloudfront.net/?abcde=1234567
        Regex("d[a-z0-9]{10,16}\\.cloudfront\\.net/\\?[a-z]{4,6}=\\d{5,8}"),
        // threerandomwords.com/on.js
        Regex("[a-z]{16,}\\.com/(on|in)\\.js"),
    )

    /**
     * Whether [url] (absolute or protocol-relative) points to a blocked host or has the shape of an ad
     * script. Relative or invalid URLs are never blocked.
     */
    fun shouldBlock(url: String): Boolean = hostOf(url)?.let(::isBlockedHost) == true || hasAdShape(url)

    private fun hasAdShape(url: String): Boolean {
        val address = url.trim().substringAfter("//", "")
        return address.length in 1..MAX_AD_ADDRESS && AD_SHAPES.any { it.matches(address) }
    }

    /** Ad script addresses are short; the long ones of video segments are not worth looking at. */
    private const val MAX_AD_ADDRESS = 400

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
            if (count <= 0) null else AppStrings.plural(Plurals.ads_blocked, count, count)
    }
}
