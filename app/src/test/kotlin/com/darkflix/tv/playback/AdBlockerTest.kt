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
        assertTrue("short explicit list", roots.size < 90)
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
    fun `ad scripts of rotating random domains are blocked by their shape`() {
        listOf(
            "//td.antsyunboned.com/rppgkGYgrvkha/70849",
            "https://ww.ozotypealisp.com/sjBVjybE7zvESbX/152820",
            "https://ec.toucansaiawong.com/rJ3NA9oowMc/115547",
            "https://wf.payingisurus.com/rFpYOyL1LLbvfi/132424",
            "https://qq.soakysecrets.com/scxisftzozAJz1/nkLBw",
            "https://jl.zemstvooaken.com/s4a3aHRTLmr/156249",
            "https://collidefungusshutter.com/59/c0/3e/59c03e279ca8925bf8000e7039ff9f16.js",
            "https://collidefungusshutter.com/b3/7d/9c/b37d9c1b6d1a6bbf967b0d95e40ac058.js",
            "https://sxlzbz.com/1/6d1b0b4267d4219b51485ebd5033e353",
            "https://ccopyright.org/15/f72b78c67c152f6f922469f8542abd86?uidm=01a2aef9_1",
            "https://d2pf0ys5xus6n.cloudfront.net/?syfpd=1583529",
            "https://essencereferencetummy.com/on.js",
            "https://ze.pushrodrunways.cyou/r1a2aef4ef0795952/152863",
            "https://ze.pushrodrunways.cyou/rUBqn3ypR8arQC/120175",
            "https://prayed.maltedcrotonssooreyn.cyou/gd/120175?x=1",
            "https://zizitreboant.cyou/cuid/?f=https%3A%2F%2Fvidzy.org",
            "https://deductgreedyheadroom.com/in.js",
        ).forEach { assertTrue(it, AdBlocker.shouldBlock(it)) }
    }

    @Test
    fun `players, media and libraries do not have the shape of an ad`() {
        listOf(
            "https://ansembed.net/embed-505m7lu36ap5.html",
            "https://prx-de-w-3.vmptp.online/hls2/01/02987/505m7lu36ap5_,n,l,.urlset/master.m3u8?t=Z8lH&s=1798230828",
            "https://i1732.imgvm.com/i/01/02987/505m7lu36ap5.jpg",
            "https://pla.uqload.vc/js/script.js",
            "https://strm8.uqload.vc/i/04/02767/bgdxj0ovgw6t.jpg",
            "https://i.doodcdn.io/theme_2/css/style.css",
            "https://ssl.p.jwpcdn.com/player/v/8.36.4/jwplayer.js",
            "https://cdnjs.cloudflare.com/ajax/libs/jquery/3.4.1/jquery.min.js",
            "https://d1234567890abc.cloudfront.net/video/master.m3u8?token=1583529",
            "https://vodix.top/e/AbCdEfGhIj",
            "https://voe.sx/e/abcdefghijkl",
            "https://fr.wikipedia.org/wiki/Accueil",
            "https://cdn.example.com/59/c0/3e/segment1.ts",
        ).forEach { assertFalse(it, AdBlocker.shouldBlock(it)) }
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
