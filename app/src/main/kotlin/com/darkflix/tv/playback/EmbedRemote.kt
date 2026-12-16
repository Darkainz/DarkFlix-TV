package com.darkflix.tv.playback

/** State of the video found inside an embedded page. */
data class EmbedPlayback(val positionMs: Long, val durationMs: Long, val isPlaying: Boolean)

/** Subtitle tracks of the page's video; [active] is -1 when none is shown. */
data class EmbedTracks(val labels: List<String> = emptyList(), val active: Int = -1)

/**
 * Lets the remote control the video of an embedded page, whose own controls expect a mouse. Every frame
 * that holds a video reports it twice a second through [OBJECT_NAME]; the app answers that frame with
 * [TOGGLE], [PLAY], [PAUSE], [UNMUTE] or a [seek], [rate], [fit] or [track] command. The page is untrusted: only numbers are read from it.
 */
object EmbedRemote {
    const val OBJECT_NAME = "darkflixRemote"
    const val TOGGLE = "toggle"
    const val PLAY = "play"
    const val PAUSE = "pause"

    /** Sent to the one frame the app drives: ads and side videos stay muted. */
    const val UNMUTE = "unmute"

    /** Shorter videos are ads or previews: they never take the remote. */
    private const val MIN_DURATION_SECONDS = 60.0
    private const val MAX_DURATION_SECONDS = 86_400.0

    fun seek(deltaMs: Long): String = "seek:${deltaMs / 1000}"

    fun rate(speed: Float): String = "rate:$speed"

    fun fit(css: String): String = "fit:$css"

    /** Shows the subtitle track at [index], or none when negative. */
    fun track(index: Int): String = "track:$index"

    /** Parses "tracks\nactive\nlabel…" sent by the page; null for any other message. */
    fun parseTracks(message: String?): EmbedTracks? {
        val lines = message?.split('\n') ?: return null
        if (lines.size < 2 || lines[0] != "tracks") return null
        val labels = lines.drop(2).take(MAX_TRACKS).map { it.take(MAX_LABEL) }
        val active = lines[1].toIntOrNull()?.takeIf { it in labels.indices } ?: -1
        return EmbedTracks(labels, active)
    }

    private const val MAX_TRACKS = 40
    private const val MAX_LABEL = 32

    /** Parses "position:duration:paused" (seconds, seconds, 0 or 1); null when it is not a film or episode. */
    fun parse(message: String?): EmbedPlayback? {
        val parts = message?.split(':') ?: return null
        if (parts.size != 3) return null
        val duration = parts[1].toDoubleOrNull()
            ?.takeIf { it >= MIN_DURATION_SECONDS && it <= MAX_DURATION_SECONDS } ?: return null
        val position = parts[0].toDoubleOrNull()?.takeIf { it >= 0 && it <= duration + 1 } ?: return null
        val playing = when (parts[2]) {
            "0" -> true
            "1" -> false
            else -> return null
        }
        return EmbedPlayback((position * 1000).toLong(), (duration * 1000).toLong(), playing)
    }

    /** Injected at document start in every frame. */
    val SCRIPT: String = """
        (() => {
          const remote = window.$OBJECT_NAME;
          if (!remote || window.__dfxRemote) return;
          window.__dfxRemote = true;
          // The longest loaded video of the frame: ads and previews are shorter.
          const pick = () => [...document.querySelectorAll('video')]
            .filter(v => v.readyState > 0 && isFinite(v.duration))
            .sort((a, b) => b.duration - a.duration)[0];
          let unmute = false;
          const textTracks = v => [...v.textTracks].filter(t => t.kind === 'subtitles' || t.kind === 'captions');
          const play = v => { const p = v.play(); if (p && p.catch) p.catch(() => {}); };
          // Chosen speed and fit, put back when the frame loads another video.
          let wantedRate = 0, wantedFit = '', seen = null, seenSrc = '';
          const restore = v => {
            if (v === seen && v.currentSrc === seenSrc) return;
            seen = v;
            seenSrc = v.currentSrc;
            if (wantedRate) v.playbackRate = wantedRate;
            if (wantedFit) v.style.setProperty('object-fit', wantedFit, 'important');
          };
          const report = () => {
            const v = pick();
            if (!v) return;
            restore(v);
            // Some embeds start muted and remember it. DarkFlix has no mute control: the TV remote owns the
            // volume, so the sound is switched back on (a few times only, never an endless fight).
            if (unmute && !v.paused && (v.muted || v.volume === 0) && (v.__dfxUnmutes || 0) < 3) {
              v.__dfxUnmutes = (v.__dfxUnmutes || 0) + 1;
              v.muted = false;
              v.volume = 1;
            }
            const tracks = textTracks(v);
            // Posted even when empty, so that a new video does not keep the previous one's list.
            remote.postMessage(['tracks', tracks.findIndex(t => t.mode === 'showing')]
              .concat(tracks.map((t, i) => (t.label || t.language || 'Piste ' + (i + 1)).replace(/\s+/g, ' '))).join('\n'));
            remote.postMessage(v.currentTime + ':' + v.duration + ':' + (v.paused ? 1 : 0));
          };
          remote.onmessage = event => {
            const v = pick();
            if (!v) return;
            const command = String(event.data);
            if (command === '$TOGGLE') {
              if (v.paused) play(v); else v.pause();
            } else if (command === '$PLAY') {
              play(v);
            } else if (command === '$PAUSE') {
              v.pause();
            } else if (command === '$UNMUTE') {
              unmute = true;
            } else if (command.startsWith('rate:')) {
              const rate = Number(command.slice(5));
              if (rate >= 0.25 && rate <= 4) v.playbackRate = wantedRate = rate;
            } else if (command.startsWith('fit:')) {
              const fit = command.slice(4);
              if (['contain', 'cover', 'fill'].includes(fit)) {
                wantedFit = fit;
                v.style.setProperty('object-fit', fit, 'important');
              }
            } else if (command.startsWith('track:')) {
              const wanted = Number(command.slice(6));
              textTracks(v).forEach((t, i) => { t.mode = i === wanted ? 'showing' : 'disabled'; });
            } else if (command.startsWith('seek:')) {
              const seconds = Number(command.slice(5));
              if (isFinite(seconds)) v.currentTime = Math.max(0, Math.min(v.duration, v.currentTime + seconds));
            }
            report();
          };
          setInterval(report, 500);
        })();
    """.trimIndent()
}
