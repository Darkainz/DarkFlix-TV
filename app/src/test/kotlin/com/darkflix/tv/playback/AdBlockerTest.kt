package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockerTest {
    @Test
    fun `exact hosts and subdomains of a listed root are blocked`() {
        assertTrue(AdBlocker.shouldBlock("https://doubleclick.net/pixel"))
        assertTrue(AdBlocker.shouldBlock("https://stats.g.doubleclick.net/j/collect?x=1"))
        assertTrue(AdBlocker.shouldBlock("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js"))
        assertTrue(AdBlocker.shouldBlock("https://imasdk.googleapis.com/js/sdkloader/ima3.js"))
        assertTrue(AdBlocker.shouldBlock("http://www.google-analytics.com/analytics.js"))
    }

    @Test
    fun `look-alike hosts are not blocked`() {
        assertFalse(AdBlocker.shouldBlock("https://notdoubleclick.net/"))
        assertFalse(AdBlocker.shouldBlock("https://doubleclick.net.example.org/"))
        assertFalse(AdBlocker.shouldBlock("https://example.org/doubleclick.net/x"))
        assertFalse(AdBlocker.shouldBlock("https://example.org/?u=https://doubleclick.net"))
        assertFalse(AdBlocker.shouldBlock("https://fakegoogle-analytics.com/"))
    }

    @Test
    fun `a parent domain of a listed host is not blocked`() {
        assertFalse(AdBlocker.shouldBlock("https://google.com/"))
        assertFalse(AdBlocker.shouldBlock("https://www.google.com/search"))
        assertFalse(AdBlocker.shouldBlock("https://googleapis.com/"))
        assertTrue(AdBlocker.shouldBlock("https://adservice.google.com/x"))
    }

    @Test
    fun `case, port, trailing dot and user info do not change the result`() {
        assertTrue(AdBlocker.shouldBlock("HTTPS://Stats.G.DoubleClick.NET/x"))
        assertTrue(AdBlocker.shouldBlock("https://doubleclick.net:8443/x"))
        assertTrue(AdBlocker.shouldBlock("https://doubleclick.net./x"))
        assertTrue(AdBlocker.shouldBlock("https://user:pw@ads.doubleclick.net/x"))
        assertTrue(AdBlocker.shouldBlock("https://doubleclick.net?x=1"))
        assertTrue(AdBlocker.shouldBlock("https://doubleclick.net#frag"))
        assertFalse(AdBlocker.shouldBlock("https://notdoubleclick.net:443/"))
        assertFalse(AdBlocker.shouldBlock("https://doubleclick.net@example.org/"))
    }

    @Test
    fun `protocol-relative urls are checked and relative or invalid ones are not blocked`() {
        assertTrue(AdBlocker.shouldBlock("//ads.doubleclick.net/x.js"))
        assertFalse(AdBlocker.shouldBlock("/ads/doubleclick.net.js"))
        assertFalse(AdBlocker.shouldBlock("doubleclick.net"))
        assertFalse(AdBlocker.shouldBlock(""))
        assertFalse(AdBlocker.shouldBlock("   "))
        assertFalse(AdBlocker.shouldBlock("about:blank"))
        assertFalse(AdBlocker.shouldBlock("https://"))
        assertFalse(AdBlocker.shouldBlock("https://[::1]:8080/"))
    }

    @Test
    fun `urls with characters rejected by java net URI are still analysed`() {
        assertTrue(AdBlocker.shouldBlock("https://ads.doubleclick.net/x?a=b|c&d={e}"))
        assertFalse(AdBlocker.shouldBlock("https://video.example.org/x?a=b|c&d={e}"))
    }

    @Test
    fun `isBlockedHost normalizes its input`() {
        assertTrue(AdBlocker.isBlockedHost(" Ads.DoubleClick.net. "))
        assertFalse(AdBlocker.isBlockedHost(""))
        assertFalse(AdBlocker.isBlockedHost("."))
    }

    @Test
    fun `the list is lowercase, unique and keeps the original LiliWatch hosts`() {
        val roots = AdBlocker.BLOCKED_ROOTS
        assertEquals(roots.size, roots.toSet().size)
        assertTrue(roots.all { it == it.lowercase() && !it.startsWith(".") && "." in it })
        listOf("adservice.google.com", "analytics.google.com", "googlesyndication.com", "imasdk.googleapis.com")
            .forEach { assertTrue(it, it in roots) }
        assertTrue("short explicit list", roots.size < 70)
    }

    @Test
    fun `every listed root and a subdomain of it is blocked`() {
        AdBlocker.BLOCKED_ROOTS.forEach { root ->
            assertTrue(root, AdBlocker.shouldBlock("https://$root/x"))
            assertTrue(root, AdBlocker.shouldBlock("https://cdn.$root/x"))
            assertFalse(root, AdBlocker.shouldBlock("https://not$root/x"))
        }
    }

    @Test
    fun `hostOf extracts the host only`() {
        assertEquals("a.example.org", AdBlocker.hostOf("https://A.Example.org:81/p?q#f"))
        assertNull(AdBlocker.hostOf("mailto:someone@example.org"))
    }

    @Test
    fun `counter counts and words the hint in French`() {
        val counter = AdBlockCounter()
        assertEquals(0, counter.count)
        assertNull(AdBlockCounter.hint(counter.count))
        assertEquals(1, counter.increment())
        assertEquals("1 publicité bloquée", AdBlockCounter.hint(counter.count))
        counter.increment()
        assertEquals("2 publicités bloquées", AdBlockCounter.hint(counter.count))
        assertNull(AdBlockCounter.hint(-1))
    }
}
