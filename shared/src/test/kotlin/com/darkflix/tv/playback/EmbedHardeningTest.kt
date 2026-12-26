package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbedHardeningTest {

    @Test
    fun `the webview marker and the Version token are removed from the user agent`() {
        val webView = "Mozilla/5.0 (Linux; Android 11; TCL TV Build/RP1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Version/4.0 Chrome/120.0.0.0 Safari/537.36"

        val result = EmbedHardening.browserUserAgent(webView)

        assertFalse(result.contains("; wv"))
        assertFalse(result.contains("Version/"))
        assertEquals(
            "Mozilla/5.0 (Linux; Android 11; TCL TV Build/RP1A) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
            result,
        )
    }

    @Test
    fun `a user agent without a webview marker is left alone`() {
        val ua = "Mozilla/5.0 (Linux; Android 11) Chrome/120.0.0.0 Safari/537.36"

        assertEquals(ua, EmbedHardening.browserUserAgent(ua))
    }

    @Test
    fun `touch hover script answers a touch with a mouse move and runs once per frame`() {
        val script = EmbedHardening.TOUCH_HOVER_SCRIPT

        assertTrue(script.contains("'touchstart'"))
        assertTrue(script.contains("pointerType: 'mouse'"))
        assertTrue(script.contains("'pointermove'"))
        assertTrue(script.contains("'mousemove'"))
        assertTrue(script.contains("window.__dfxTouchHover"))
        // It only adds events: the tap itself is never cancelled.
        assertFalse(script.contains("preventDefault"))
        assertFalse(script.contains("stopPropagation"))
    }

    @Test
    fun `site css applies to the host and its subdomains only`() {
        assertNotNull(EmbedHardening.siteCssScript("vidnest.fun"))
        assertNotNull(EmbedHardening.siteCssScript("player.VidNest.fun."))
        assertNull(EmbedHardening.siteCssScript("notvidnest.fun"))
        assertNull(EmbedHardening.siteCssScript("example.org"))
    }

    @Test
    fun `site css hides the listed selectors and nothing else`() {
        val script = EmbedHardening.siteCssScript("vidnest.fun")!!

        assertTrue(script.contains(".popup-selector,#overlay-id{display:none!important}"))
    }

    @Test
    fun `the popup guard replaces window open and is idempotent`() {
        assertTrue(EmbedHardening.POPUP_GUARD_SCRIPT.contains("window.open ="))
        assertTrue(EmbedHardening.POPUP_GUARD_SCRIPT.contains("__dfxGuard"))
    }

    @Test
    fun `the overlay cleaner keeps anything holding a video, frame or canvas`() {
        assertTrue(EmbedHardening.OVERLAY_CLEANER_SCRIPT.contains("video,iframe,canvas,audio"))
    }

    @Test
    fun `the focus check only reads the page and never clicks for the viewer`() {
        val script = EmbedHardening.FOCUSED_CONTROL_SCRIPT
        assertTrue(script.contains("document.activeElement"))
        // The viewer's own OK press is what taps the page: the script itself must not act.
        assertFalse(script.contains("click"))
        assertFalse(script.contains("dispatchEvent"))
    }

    @Test
    fun `the overlay cleaners hide the page's layers and never take them out of the page`() {
        // A React page crashes ("removeChild ... not a child of this node") when a node it owns is removed
        // behind its back, and then shows its own error page instead of the video.
        listOf(EmbedHardening.OVERLAY_CLEANER_SCRIPT, EmbedHardening.FRAME_OVERLAY_SCRIPT).forEach { script ->
            assertFalse(script.contains(".remove()"))
            assertFalse(script.contains("removeChild"))
            assertTrue(script.contains("setProperty('display', 'none', 'important')"))
        }
        assertFalse(EmbedHardening.OVERLAY_CLEANER_SCRIPT.contains("console.log"))
    }

    @Test
    fun `the frame overlay cleaner targets blank fixed iframes and robot checks, never a video holder`() {
        val script = EmbedHardening.FRAME_OVERLAY_SCRIPT

        assertTrue(script.contains("about:blank"))
        assertTrue(script.contains("1000000000"))
        assertTrue(script.contains("not a robot"))
        assertTrue(script.contains("el.querySelector('video')"))
        assertTrue(script.contains("__dfxFrameClean"))
    }

    @Test
    fun `the frame overlay cleaner leaves genuine captcha widgets and their frames alone`() {
        val script = EmbedHardening.FRAME_OVERLAY_SCRIPT

        assertTrue(script.contains("challenges.cloudflare.com"))
        assertTrue(script.contains("google.com/recaptcha"))
        assertTrue(script.contains("hcaptcha.com"))
        assertTrue(script.contains(".cf-turnstile"))
        assertTrue(script.contains("window.turnstile"))
        assertTrue(script.contains("if (captchaPresent()) return;"))
        assertTrue(script.contains("if (CAPTCHA_HOST.test(location.hostname)) return;"))
        // No blanket exemption for any loaded iframe: a fake overlay holding an ad frame must still go.
        assertFalse(script.contains("iframe[src]:not"))
    }

    @Test
    fun `the frame autoplay plays paused videos then clicks a known play button once`() {
        val script = EmbedHardening.FRAME_AUTOPLAY_SCRIPT

        assertTrue(script.contains("v.play()"))
        assertTrue(script.contains(".jw-icon-display"))
        assertTrue(script.contains("clicked"))
        assertTrue(script.contains("__dfxAutoplay"))
    }

    @Test
    fun `the newly listed ad networks are blocked, look-alikes are not`() {
        assertTrue(AdBlocker.shouldBlock("https://ads.mgid.com/x"))
        assertTrue(AdBlocker.shouldBlock("https://syndication.adcash.com/x"))
        assertFalse(AdBlocker.shouldBlock("https://notmgid.com/"))
        assertTrue(AdBlocker.shouldBlock("https://qj.wriestgarrick.com/rkld2wxxNROX/131425"))
        assertTrue(AdBlocker.shouldBlock("https://wr.exflectsulpha.com/sQGky6uAhbITCsmJ/138977"))
        assertFalse(AdBlocker.shouldBlock("https://aether.ist/config.js"))
    }
}
