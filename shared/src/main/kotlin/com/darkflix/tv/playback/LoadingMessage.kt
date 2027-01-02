package com.darkflix.tv.playback

/**
 * Once the picture has shown, a wait shorter than this is not said: a seek or a hiccup goes by without
 * "Chargement du flux…" over the video. Before the first picture of a stream it is said at once.
 *
 * A seek is not only a matter of connection: with everything already downloaded, a TV still took up to
 * 2.2 s to decode from the previous key frame to the new position.
 */
const val LOADING_MESSAGE_DELAY_MS = 3_000L
