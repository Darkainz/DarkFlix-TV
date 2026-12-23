package com.darkflix.tv.playback

/**
 * What the embedded web player does, on top of [AdBlocker], so that video embeds behave like they
 * do in a normal browser and their pop-ups and click-jacking layers stay out of the way.
 * Everything here is pure text so it can be unit-tested; the WebView only evaluates the scripts.
 */
object EmbedHardening {

    /**
     * The user agent a browser would send: the Android WebView marker "; wv)" and the "Version/x.y"
     * token are removed, because several embeds refuse or degrade for a WebView. Anything else is kept.
     */
    fun browserUserAgent(webViewUserAgent: String): String =
        webViewUserAgent
            .replace("; wv)", ")")
            .replace(Regex("""\sVersion/\d+(\.\d+)*"""), "")

    /**
     * Stops pop-ups without breaking pages that test for them: `window.open` returns a stand-in window
     * (so "pop-up blocked" checks pass) and opens nothing. Clicks on links that would leave the page in a
     * new tab are neutralised the same way.
     */
    val POPUP_GUARD_SCRIPT: String = """
        (() => {
          if (window.__dfxGuard) return;
          window.__dfxGuard = true;
          const stub = () => ({
            closed: false, focus() {}, blur() {}, close() { this.closed = true; },
            postMessage() {}, document: { write() {}, close() {} }, location: { href: '' },
          });
          window.open = () => stub();
          document.addEventListener('click', e => {
            const a = e.target && e.target.closest ? e.target.closest('a[target="_blank"]') : null;
            if (a) { e.preventDefault(); e.stopPropagation(); }
          }, true);
        })();
    """.trimIndent()

    /**
     * Touch devices only. Many players show their controls (settings, subtitles, speed...) on a mouse move
     * and never on a tap: a finger produces no pointer move, so the controls stay hidden. Every touch also
     * sends the page a mouse move at the same point, as a hovering mouse would, then the tap goes on as usual.
     * Runs in every frame: the controls live inside the player's own iframe.
     */
    val TOUCH_HOVER_SCRIPT: String = """
        (() => {
          if (window.__dfxTouchHover) return;
          window.__dfxTouchHover = true;
          const hover = e => {
            const t = e.touches && e.touches[0];
            if (!t) return;
            const target = document.elementFromPoint(t.clientX, t.clientY) || document.body;
            const base = { bubbles: true, cancelable: true, view: window, clientX: t.clientX, clientY: t.clientY,
              screenX: t.screenX, screenY: t.screenY };
            try {
              const ptr = Object.assign({ pointerType: 'mouse', pointerId: 1, isPrimary: true }, base);
              ['pointerover', 'pointerenter', 'pointermove'].forEach(n => target.dispatchEvent(new PointerEvent(n, ptr)));
            } catch (_) {}
            try {
              ['mouseover', 'mouseenter', 'mousemove'].forEach(n => target.dispatchEvent(new MouseEvent(n, base)));
            } catch (_) {}
          };
          document.addEventListener('touchstart', hover, { capture: true, passive: true });
        })();
    """.trimIndent()

    /**
     * Whether the page has one of its own controls focused (a button, a field, a server list...): OK then
     * goes to it as usual. Otherwise the remote's OK taps the middle of the page, where players put their
     * play button or their "click to verify you are human" check, which a D-pad cannot reach. Only reads.
     */
    val FOCUSED_CONTROL_SCRIPT: String = """
        (() => {
          const e = document.activeElement;
          return !!e && e !== document.body && e !== document.documentElement && e.tagName !== 'IFRAME';
        })()
    """.trimIndent()

    /**
     * Hides the invisible full-screen layers that turn the first click into an ad: fixed elements
     * covering most of the page, without any video, frame or canvas inside, that are transparent or
     * are a bare link. Runs a few times while the page settles; the player's own elements are kept.
     * Layers are hidden, never taken out of the page: a React page that finds one of its nodes gone
     * crashes ("removeChild ... not a child of this node") and shows its own error page instead.
     */
    val OVERLAY_CLEANER_SCRIPT: String = """
        (() => {
          if (window.__dfxClean) return;
          window.__dfxClean = true;
          const sweep = () => {
            const w = window.innerWidth, h = window.innerHeight;
            document.querySelectorAll('body *').forEach(el => {
              const cs = getComputedStyle(el);
              if (cs.position !== 'fixed' && cs.position !== 'absolute') return;
              const r = el.getBoundingClientRect();
              if (r.width < w * 0.6 || r.height < h * 0.6) return;
              if (el.querySelector('video,iframe,canvas,audio') || /player|video|controls/i.test(el.id + ' ' + el.className)) return;
              const clear = parseFloat(cs.opacity) < 0.1 || cs.backgroundColor === 'rgba(0, 0, 0, 0)' || cs.backgroundColor === 'transparent';
              if (clear || el.tagName === 'A') el.style.setProperty('display', 'none', 'important');
            });
          };
          [500, 1500, 3000, 6000, 10000].forEach(ms => setTimeout(sweep, ms));
        })();
    """.trimIndent()

    /**
     * Runs at document start in EVERY frame (the ad layers live inside the player's own iframe, out of
     * reach of a script run in the top page). Hides (never takes out of the page), as they appear:
     *  - an empty (`about:blank`/no src) iframe fixed over most of the viewport with a huge z-index: the
     *    injected click-jacking layer;
     *  - a fixed/absolute layer covering most of the viewport, with no video/canvas/audio inside, whose
     *    text is a fake "confirm you are not a robot" check.
     * The player's own elements are never touched: anything holding a video, canvas or audio is kept.
     * A genuine verification is never touched either: nothing runs inside a captcha provider's own frame,
     * and no robot-text layer is removed while a real widget (Cloudflare Turnstile, reCAPTCHA, hCaptcha, ...)
     * is in the page, so the person can complete the check and the video can load.
     */
    val FRAME_OVERLAY_SCRIPT: String = """
        (() => {
          if (window.__dfxFrameClean) return;
          window.__dfxFrameClean = true;
          // A genuine check must stay usable: never run inside a captcha provider's own frame,
          // and never remove a layer while a captcha widget is present in the page.
          const PROVIDERS = '(challenges\\.cloudflare\\.com|hcaptcha\\.com|recaptcha\\.net|arkoselabs\\.com|funcaptcha\\.com|geetest\\.com|mtcaptcha\\.com|smartcaptcha\\.yandex\\.[a-z]+)';
          const CAPTCHA_HOST = new RegExp('(^|\\.)' + PROVIDERS + '$', 'i');
          if (CAPTCHA_HOST.test(location.hostname)) return;
          if (/(^|\.)google\.com$/i.test(location.hostname) && location.pathname.indexOf('/recaptcha') === 0) return;
          const GENUINE = ['challenges.cloudflare.com', 'google.com/recaptcha', 'recaptcha.net', 'hcaptcha.com', 'arkoselabs.com',
            'funcaptcha.com', 'geetest.com', 'mtcaptcha.com', 'smartcaptcha.yandex']
            .map(h => 'iframe[src*="' + h + '"],script[src*="' + h + '"]').join(',')
            + ',.cf-turnstile,.g-recaptcha,.h-captcha,[data-sitekey],#challenge-form,#challenge-stage,'
            + 'input[name="cf-turnstile-response"],[id^="cf-chl-widget"]';
          const captchaPresent = () => !!(window.turnstile || window.grecaptcha || window.hcaptcha || window._cf_chl_opt
            || document.querySelector(GENUINE));
          const ROBOT = /not a robot|pas un robot|n['’]?êtes pas un robot|verify (that )?you are human|vérifiez que vous êtes humain|confirm you.?re not a robot/i;
          const sweep = () => {
            const root = document.documentElement;
            if (!root || !document.body) return;
            const w = window.innerWidth, h = window.innerHeight;
            if (!w || !h) return;
            document.querySelectorAll('body *').forEach(el => {
              const cs = getComputedStyle(el);
              if (cs.position !== 'fixed' && cs.position !== 'absolute') return;
              const r = el.getBoundingClientRect();
              if (r.width < w * 0.6 || r.height < h * 0.6) return;
              if (el.tagName === 'IFRAME') {
                const src = el.getAttribute('src');
                const blank = !src || src === 'about:blank';
                if (blank && cs.position === 'fixed' && (parseInt(cs.zIndex, 10) || 0) >= 1000000000) el.style.setProperty('display', 'none', 'important');
                return;
              }
              if (el.tagName === 'VIDEO' || el.tagName === 'CANVAS' || el.querySelector('video')) return;
              if (captchaPresent()) return;
              if (ROBOT.test(el.innerText || '')) el.style.setProperty('display', 'none', 'important');
            });
          };
          const start = () => {
            sweep();
            new MutationObserver(() => { clearTimeout(window.__dfxT); window.__dfxT = setTimeout(sweep, 150); })
              .observe(document.documentElement, { childList: true, subtree: true });
            setInterval(sweep, 1500);
          };
          if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start); else start();
        })();
    """.trimIndent()

    /**
     * Starts playback in EVERY frame (embeds nest the real player in an iframe, out of reach of a script
     * run in the top page). Every second, for about a minute: a paused video with data is played; when the
     * browser still refuses, the player's own big "play" button is clicked, once. Stops as soon as a video
     * plays. Ad layers are hidden by [FRAME_OVERLAY_SCRIPT]; only well-known player play buttons are clicked.
     * A Vidstack player creates its video only once asked to play: it is asked through its own API.
     */
    val FRAME_AUTOPLAY_SCRIPT: String = """
        (() => {
          if (window.__dfxAutoplay) return;
          window.__dfxAutoplay = true;
          // In priority order: JW Player's first container is its "rewind" icon, so the display icon comes first.
          const PLAY_BUTTONS = ['.jw-icon-display', '.vjs-big-play-button', '.plyr__control--overlaid', '.ytp-large-play-button',
            '.fp-play', '.play-button', 'button[aria-label="Play" i]', '[aria-label="Play video" i]'];
          let tries = 0, steady = 0, clicked = false;
          const vidstack = () => {
            const player = document.querySelector('media-player');
            return player && typeof player.play === 'function' && player.state ? player : null;
          };
          const startVidstack = player => {
            if (!player || player.paused === false || !player.state.source) return false;
            const p = player.play();
            if (p && p.catch) p.catch(() => {});
            return true;
          };
          // Its play button is out of the remote's reach: OK (Enter) starts a Vidstack player that waits.
          document.addEventListener('keydown', event => {
            if (event.key !== 'Enter' && event.key !== ' ') return;
            // A control of the page that has focus keeps its own OK.
            const focus = event.target;
            if (focus && focus.closest && focus.closest('button, a, input, select, textarea, [role="button"], [role="menuitem"]')
              && !focus.closest('media-play-button')) return;
            if ([...document.querySelectorAll('video')].some(v => !v.paused)) return;
            if (startVidstack(vidstack())) event.preventDefault();
          }, true);
          const tick = () => {
            const videos = [...document.querySelectorAll('video')];
            // Vodix's player sometimes fails to start on a slow device and only says so: a reload, twice at
            // most, gets it going.
            if (!videos.length && document.querySelector('.vx-message[role="alert"]')) {
              // Without storage the count could not be kept, so no reload at all rather than endless ones.
              let reloads = 2;
              try {
                reloads = Number(sessionStorage.getItem('__dfxReloads')) || 0;
                sessionStorage.setItem('__dfxReloads', String(reloads + 1));
              } catch (e) { reloads = 2; }
              if (reloads < 2) {
                clearInterval(timer);
                location.reload();
                return;
              }
            }
            const player = vidstack();
            if (videos.some(v => !v.paused && v.currentTime > 0) || (player && player.paused === false && player.currentTime > 0)) {
              if (++steady >= 5) clearInterval(timer);
              return;
            }
            steady = 0;
            videos.forEach(v => {
              if (v.paused && v.readyState >= 1) { const p = v.play(); if (p && p.catch) p.catch(() => {}); }
            });
            // Asked again every second like a paused video above: too early, before its source is ready, it refuses.
            startVidstack(player);
            if (!clicked && tries >= 2) {
              for (const sel of PLAY_BUTTONS) {
                const btn = document.querySelector(sel);
                if (btn) { clicked = true; btn.click(); break; }
              }
            }
            if (++tries > 60) clearInterval(timer);
          };
          const timer = setInterval(tick, 1000);
        })();
    """.trimIndent()

    /**
     * CSS rules for sites whose pages are known to put their own pop-up layers over the video, keyed by
     * host (subdomains match). Only selectors of overlays are listed, never the player itself.
     */
    val SITE_HIDE_SELECTORS: Map<String, List<String>> = mapOf(
        "vidnest.fun" to listOf(".popup-selector", "#overlay-id"),
        "frembed.cv" to listOf(".popup-selector"),
    )

    /** `<style>` injection script for [host], or null when no site rule applies. */
    fun siteCssScript(host: String): String? {
        val normalized = host.lowercase().trimEnd('.')
        val selectors = SITE_HIDE_SELECTORS.entries
            .filter { (site, _) -> normalized == site || normalized.endsWith(".$site") }
            .flatMap { it.value }
        if (selectors.isEmpty()) return null
        val css = selectors.joinToString(",") + "{display:none!important}"
        return "(() => { const s = document.createElement('style'); s.textContent = '$css'; document.documentElement.appendChild(s); })();"
    }
}
