package com.darkflix.tv.playback

/** State of the video found inside an embedded page. */
data class EmbedPlayback(val positionMs: Long, val durationMs: Long, val isPlaying: Boolean) {
    /** Long enough to be the film or the episode itself ([contentMinDurationMs]): shorter is likely an advert. */
    fun isContent(minDurationMs: Long): Boolean = durationMs >= minDurationMs

    companion object {
        /** A video this long is a film or an episode, whatever the title's runtime. */
        const val FULL_LENGTH_MS = 10 * 60_000L

        /** Shorter than this is taken for an advert even when the title is short. */
        const val MIN_CONTENT_MS = 2 * 60_000L

        /**
         * The shortest video that can be the title itself: half its runtime when known, so a five-minute
         * episode counts. Unknown, a film needs [FULL_LENGTH_MS] and an episode, which may be a short one,
         * [MIN_CONTENT_MS].
         */
        fun contentMinDurationMs(runtimeMinutes: Int?, isEpisode: Boolean = false): Long =
            runtimeMinutes?.takeIf { it > 0 }?.let { (it * 60_000L / 2).coerceIn(MIN_CONTENT_MS, FULL_LENGTH_MS) }
                ?: if (isEpisode) MIN_CONTENT_MS else FULL_LENGTH_MS

        /**
         * "Lecture auto" gives up on a page when, after a while, the title's video never played and the
         * viewer did nothing. An advert or a player held behind a check ("go to the site for the CAPTCHA")
         * shows a video too, so a video alone does not count; sound only counts when no video was seen, for a
         * player drawn where the page script cannot look.
         */
        fun isStuck(
            failed: Boolean,
            viewerActed: Boolean,
            fullLengthPlayed: Boolean,
            sawVideo: Boolean,
            soundPlaying: Boolean,
        ): Boolean = !failed && !viewerActed && !fullLengthPlayed && (sawVideo || !soundPlaying)
    }
}

/** Subtitle or audio tracks of the page's video; [active] is -1 when none is shown. */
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

    const val MUTE = "mute"

    /** Sent to the one frame the app drives when its audio should be audible. */
    const val UNMUTE = "unmute"

    /** Shorter videos are ads or previews: they never take the remote. */
    private const val MIN_DURATION_SECONDS = 60.0
    private const val MAX_DURATION_SECONDS = 86_400.0

    fun seek(deltaMs: Long): String = "seek:${deltaMs / 1000}"

    fun rate(speed: Float): String = "rate:$speed"

    fun fit(css: String): String = "fit:$css"

    /** Shows the subtitle track at [index], or none when negative. */
    fun track(index: Int): String = "track:$index"

    /** Plays the audio track at [index] of the list the page reported. */
    fun audio(index: Int): String = "audio:$index"

    /** Selects the video quality at [index], or automatic when negative. */
    fun quality(index: Int): String = "quality:$index"

    /** Selects the server at [index] of the list the page reported. */
    fun server(index: Int): String = "server:$index"

    /** Parses "tracks\nactive\nlabel…" sent by the page; null for any other message. */
    fun parseTracks(message: String?): EmbedTracks? = parseList("tracks", message)

    /** Same as [parseTracks], for the page's audio tracks. */
    fun parseAudios(message: String?): EmbedTracks? = parseList("audios", message)

    /** Same as [parseTracks], for the page's video quality levels. */
    fun parseQualities(message: String?): EmbedTracks? = parseList("qualities", message)

    /** Same as [parseTracks], for the page's streaming servers. */
    fun parseServers(message: String?): EmbedTracks? = parseList("servers", message)

    private fun parseList(header: String, message: String?): EmbedTracks? {
        val lines = message?.split('\n') ?: return null
        if (lines.size < 2 || lines[0] != header) return null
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
          let mutedByUser = false;
          // Vidrift draws its own tracks: its documented messages list and select them.
          const vidrift = location.hostname === 'embed.vidrift.net';
          let player = null;
          if (vidrift) {
            window.addEventListener('message', event => {
              if (event.origin === location.origin && event.data && event.data.type === 'vidrift:state') player = event.data;
            });
          }
          // BingeAPI player engine (used by BingeBang / bingeapi.st) exposes servers, qualities, subtitles and audios.
          const bb = () => window.BB_PLAYER && window.BB_PLAYER.engine;
          const levelLabel = l => {
            if (l.label) return String(l.label);
            const h = l.height || 0;
            const w = Math.max(l.width || 0, Math.round(h * 16 / 9));
            if (w >= 2880 || h >= 2160) return '4K';
            if (w >= 1600 || h >= 1080) return '1080p';
            if (w >= 1067 || h >= 720) return '720p';
            if (w >= 747 || h >= 480) return '480p';
            if (h > 0) return h + 'p';
            return l.bitrate ? Math.round(l.bitrate / 1000) + 'k' : 'Auto';
          };
          const bbLevels = engine => {
            const raw = engine.getLevels ? (engine.getLevels() || []) : [];
            const byLabel = new Map();
            raw.forEach(l => {
              if (!l || typeof l.index !== 'number') return;
              const label = levelLabel(l);
              const prev = byLabel.get(label);
              if (!prev || (l.bitrate || 0) > (prev.bitrate || 0)) {
                byLabel.set(label, { index: l.index, label, height: l.height || l.width || 0, bitrate: l.bitrate || 0 });
              }
            });
            return [...byLabel.values()].sort((a, b) => (b.height - a.height) || (b.bitrate - a.bitrate));
          };
          const tell = message => window.postMessage(message, location.origin);
          const options = list => (Array.isArray(list) ? list : []).filter(o => o && o.value !== 'off');
          const send = (header, entries, active) => remote.postMessage([header, active]
            .concat(entries.map(t => String(t).replace(/\s+/g, ' '))).join('\n'));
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
            if (mutedByUser) {
              v.muted = true;
            } else if (unmute && !v.paused && (v.muted || v.volume === 0) && (v.__dfxUnmutes || 0) < 3) {
              v.__dfxUnmutes = (v.__dfxUnmutes || 0) + 1;
              v.muted = false;
              if (v.volume === 0) v.volume = 1;
            }
            remote.postMessage(v.currentTime + ':' + v.duration + ':' + (v.paused ? 1 : 0));
            const engine = bb();
            if (engine) {
              const subTracks = engine.getSubtitleTracks ? (engine.getSubtitleTracks() || []) : [];
              const subIdx = subTracks.findIndex(t => t && t.id === engine._activeSub);
              send('tracks', subTracks.map((t, i) => {
                const base = (t && (t.label || t.lang)) || ('Piste ' + (i + 1));
                return t && t.note && !base.includes(t.note) ? base + ' · ' + t.note : base;
              }), subIdx);
              const audioTracks = engine.getAudioTracks ? (engine.getAudioTracks() || []) : [];
              const curAudio = engine._currentAudio ? engine._currentAudio() : -1;
              let audioIdx = audioTracks.findIndex(t => t && t.index === curAudio);
              if (audioIdx < 0 && curAudio >= 0 && curAudio < audioTracks.length) audioIdx = curAudio;
              send('audios', audioTracks.map((t, i) => t.label || t.name || t.lang || ('Audio ' + (i + 1))), audioIdx);
              const levels = bbLevels(engine);
              const curLvl = engine._currentLevel ? engine._currentLevel() : -1;
              const isAuto = engine._autoLevel ? engine._autoLevel() : curLvl < 0;
              const rawLvls = engine.getLevels ? (engine.getLevels() || []) : [];
              const curRaw = rawLvls.find(l => l && l.index === curLvl);
              const curLabel = curRaw ? levelLabel(curRaw) : '';
              const qIdx = (levels.length > 1 && isAuto) ? -1 : levels.findIndex(l => l.index === curLvl || (curLabel && l.label === curLabel));
              send('qualities', levels.map(l => l.label), qIdx);
              const srvs = Array.isArray(engine.servers) ? engine.servers : [];
              const srvIdx = typeof engine.serverIndex === 'number' ? engine.serverIndex : -1;
              send('servers', srvs.map((s, i) => (s && s.label) || ('Serveur ' + (i + 1))), srvIdx);
              return;
            }
            if (vidrift && !player) tell({ type: 'vidrift:get-state' });
            const tracks = textTracks(v);
            const subtitles = player ? options(player.subtitles) : [];
            const audios = player ? options(player.audios) : [];
            // Posted even when empty, so that a new video does not keep the previous one's list.
            if (subtitles.length) {
              send('tracks', subtitles.map(o => o.label || o.value), subtitles.findIndex(o => o.value === player.subtitle));
            } else {
              send('tracks', tracks.map((t, i) => t.label || t.language || 'Piste ' + (i + 1)),
                tracks.findIndex(t => t.mode === 'showing'));
            }
            send('audios', audios.map(o => o.label || o.value), audios.findIndex(o => o.value === player.audio));
            send('qualities', [], -1);
            send('servers', [], -1);
          };
          remote.onmessage = event => {
            const v = pick();
            if (!v) return;
            const engine = bb();
            const command = String(event.data);
            if (command === '$TOGGLE') {
              if (v.paused) play(v); else v.pause();
            } else if (command === '$PLAY') {
              play(v);
            } else if (command === '$PAUSE') {
              v.pause();
            } else if (command === '$MUTE') {
              mutedByUser = true;
              v.muted = true;
            } else if (command === '$UNMUTE') {
              mutedByUser = false;
              unmute = true;
              v.muted = false;
              if (v.volume === 0) v.volume = 1;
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
              if (engine && engine.setSubtitle) {
                const subTracks = engine.getSubtitleTracks ? (engine.getSubtitleTracks() || []) : [];
                const chosen = wanted >= 0 ? subTracks[wanted] : null;
                const targetId = chosen ? String(chosen.id) : 'off';
                // Clicking BingeAPI's subtitle option updates its internal auto-sub guard so Off persists.
                const openSubs = document.querySelector('[data-open="subs"]');
                let clicked = false;
                if (openSubs) {
                  openSubs.click();
                  const item = [...document.querySelectorAll('[data-sv]')].find(el => el.getAttribute('data-sv') === targetId);
                  if (item) {
                    item.click();
                    clicked = true;
                  } else {
                    const back = document.querySelector('[data-gate-back]');
                    if (back) back.click();
                  }
                }
                if (!clicked) engine.setSubtitle(chosen ? chosen.id : null);
              } else {
                const subtitles = player ? options(player.subtitles) : [];
                if (subtitles.length) {
                  tell({ type: 'vidrift:set', subtitle: wanted < 0 ? 'off' : subtitles[wanted]?.value });
                } else {
                  textTracks(v).forEach((t, i) => { t.mode = i === wanted ? 'showing' : 'disabled'; });
                }
              }
            } else if (command.startsWith('audio:')) {
              const wanted = Number(command.slice(6));
              if (engine && engine.setAudioTrack) {
                const audioTracks = engine.getAudioTracks ? (engine.getAudioTracks() || []) : [];
                const chosen = audioTracks[wanted];
                if (chosen) engine.setAudioTrack(chosen.index);
              } else {
                const chosen = player && options(player.audios)[wanted];
                if (chosen) tell({ type: 'vidrift:set', audio: chosen.value });
              }
            } else if (command.startsWith('quality:')) {
              const wanted = Number(command.slice(8));
              if (engine && engine.setLevel) {
                const levels = bbLevels(engine);
                engine.setLevel(wanted < 0 ? -1 : (levels[wanted] ? levels[wanted].index : -1));
              }
            } else if (command.startsWith('server:')) {
              const wanted = Number(command.slice(7));
              if (engine && Array.isArray(engine.servers) && wanted >= 0 && wanted < engine.servers.length && engine.setServer) {
                engine.setServer(wanted);
              }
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
