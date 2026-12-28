package com.darkflix.tv.desktop.web

import com.darkflix.tv.playback.EmbedHardening
import com.darkflix.tv.playback.EmbedRemote
import java.util.UUID

/**
 * The script a web reader's page gets, in every frame, before its own. Windows' web view shows neither a
 * page's requests nor its frames to the app, so the frames report to the top page, which the app reads.
 */
object WebScripts {
    /**
     * A human verification is left exactly as it is: nothing is added inside a captcha provider's frame.
     * A challenge page on the source's own address gets its `window.open` back once parsed.
     */
    private val SKIP_CHECKS = """
        const host = location.hostname;
        if (/(^|\.)(challenges\.cloudflare\.com|hcaptcha\.com|recaptcha\.net|arkoselabs\.com|funcaptcha\.com|geetest\.com|mtcaptcha\.com|smartcaptcha\.yandex\.[a-z]+)$/i.test(host)) return;
        if (/(^|\.)google\.com$/i.test(host) && location.pathname.indexOf('/recaptcha') === 0) return;
    """.trimIndent()

    /**
     * Frame to top page: messages out, commands back to the frame that reported a video. Each message
     * carries KEY, which only this script knows, so a page or an advert frame cannot make up a key press
     * or a stream address. It stops casual forging, not every trick: what comes out is still untrusted.
     */
    private val BRIDGE = """
        if (window.__dfxBridge) return;
        window.__dfxBridge = true;
        const top = window.top;
        const id = Math.random().toString(36).slice(2);
        const post = top.postMessage.bind(top);
        // Kept from the start: a page that replaces these later could otherwise read the key.
        const call = Function.prototype.call;
        const stop = call.bind(Event.prototype.stopImmediatePropagation);
        const dataOf = call.bind(Object.getOwnPropertyDescriptor(MessageEvent.prototype, 'data').get);
        const send = (kind, data) => { try { post({ __dfx: kind, key: KEY, id: id, data: data }, '*'); } catch (e) {} };
        if (window === top) {
          const out = [], frames = new Map();
          Object.defineProperty(window, '__dfxTake', { value: () => JSON.stringify(out.splice(0, out.length)) });
          Object.defineProperty(window, '__dfxSend', { value: (frame, command) => { const w = frames.get(frame); if (w) w.postMessage({ __dfxCommand: command }, '*'); } });
          window.addEventListener('message', e => {
            const m = dataOf(e);
            if (!m || m.key !== KEY) return;
            // Listening first: the page's own listeners never see the key.
            stop(e);
            if (typeof m.__dfx !== 'string' || typeof m.data !== 'string' || m.data.length > 4000) return;
            if (e.source && typeof m.id === 'string') frames.set(m.id, e.source);
            if (out.length < 400) out.push({ kind: m.__dfx, frame: String(m.id), data: m.data });
          }, true);
        }
        // Not on window: a page or advert frame cannot send a video report under the key.
        const darkflixRemote = { postMessage: message => send('video', String(message)), onmessage: null };
        window.addEventListener('message', e => {
          if (e.source !== top || !e.data || typeof e.data.__dfxCommand !== 'string') return;
          const handler = darkflixRemote.onmessage;
          if (handler) handler({ data: e.data.__dfxCommand });
        });
    """.trimIndent()

    /** Tells the app which playlists and subtitles the page asks for, so the video can play natively. */
    private val CAPTURE = """
        const seen = new Set();
        const tell = address => {
          try {
            if (!address) return;
            const url = new URL(address, location.href);
            if (!/\.(m3u8|vtt)$/i.test(url.pathname) || seen.has(url.href) || seen.size > 40) return;
            seen.add(url.href);
            send('address', JSON.stringify({ url: url.href, origin: location.origin }));
          } catch (e) {}
        };
        // Nothing of the browser's is replaced: a human check that finds it changed may never pass.
        document.addEventListener('loadstart', e => tell(e.target && e.target.currentSrc), true);
        try { new PerformanceObserver(list => list.getEntries().forEach(e => tell(e.name))).observe({ type: 'resource', buffered: true }); } catch (e) {}
    """.trimIndent()

    /**
     * The player's keys while the page has the keyboard. Space and the arrows are taken from the page only
     * in a frame holding a real video, so menus and checks keep theirs.
     */
    private val KEYS = """
        window.addEventListener('keydown', e => {
          if (!e.isTrusted || e.ctrlKey || e.metaKey || e.altKey) return;
          send('acted', '');
          const t = e.target;
          if (t && t.closest && t.closest('input, textarea, select, [contenteditable="true"]')) return;
          const k = e.key;
          const film = [...document.querySelectorAll('video')].some(v => v.duration > 120);
          if (k === 'Escape' || k === '?' || /^[fmn]$/i.test(k) || (film && (k === ' ' || k === 'ArrowLeft' || k === 'ArrowRight'))) {
            e.preventDefault();
            e.stopImmediatePropagation();
            send('key', k);
          }
        }, true);
        window.addEventListener('pointerdown', e => { if (e.isTrusted) send('acted', ''); }, true);
        let movedAt = 0, seenX = -1, seenY = -1;
        window.addEventListener('mousemove', e => {
          if (!e.isTrusted || (e.screenX === seenX && e.screenY === seenY)) return;
          seenX = e.screenX;
          seenY = e.screenY;
          if (Date.now() - movedAt > 500) { movedAt = Date.now(); send('moved', ''); }
        }, true);
    """.trimIndent()

    private fun guarded(body: String) = "try {\n$body\n} catch (e) {}"

    /** [blockAds] adds the layer cleaner; [capture] is off when the captured stream already failed. */
    fun forPage(blockAds: Boolean, capture: Boolean, key: String = UUID.randomUUID().toString()): String = buildString {
        require(key.all { it.isLetterOrDigit() || it == '-' })
        append("(() => {\n").append(SKIP_CHECKS).append('\n')
        append("const KEY = '").append(key).append("';\n")
        // Not wrapped like the others: the parts after it use its names.
        append(BRIDGE)
        append('\n')
        if (capture) append(guarded(CAPTURE)).append('\n')
        append(guarded(KEYS)).append('\n')
        // A challenge page on the source's own address gets its window.open back.
        append("const opening = window.open;\n")
        append("window.addEventListener('DOMContentLoaded', () => { if (window._cf_chl_opt) window.open = opening; });\n")
        append(guarded(EmbedHardening.POPUP_GUARD_SCRIPT + ";")).append('\n')
        if (blockAds) append(guarded(EmbedHardening.FRAME_OVERLAY_SCRIPT + ";")).append('\n')
        append(guarded(EmbedHardening.FRAME_AUTOPLAY_SCRIPT + ";")).append('\n')
        val remote = EmbedRemote.OBJECT_NAME
        append(guarded(EmbedRemote.SCRIPT.replace("window.$remote", remote) + ";")).append('\n')
        append("})();")
    }
}
