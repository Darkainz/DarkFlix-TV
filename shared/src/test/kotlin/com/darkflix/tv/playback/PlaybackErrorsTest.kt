package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackErrorsTest {

    @Test
    fun `specific codes get specific messages, families get generic ones`() {
        assertEquals("Le serveur a refusé la lecture (lien expiré ou accès refusé).", PlaybackErrors.messageFor(2004))
        assertEquals("Erreur réseau pendant la lecture.", PlaybackErrors.messageFor(2008))
        assertEquals("Le flux vidéo est illisible.", PlaybackErrors.messageFor(3001))
        assertEquals("Ce format vidéo n’est pas pris en charge par cet appareil.", PlaybackErrors.messageFor(4003))
        assertEquals("Ce contenu est protégé et ne peut pas être lu ici.", PlaybackErrors.messageFor(6000))
        assertEquals("Impossible de lire ce flux vidéo.", PlaybackErrors.messageFor(1000))
    }

    @Test
    fun `only network problems are worth retrying as is`() {
        assertTrue(PlaybackErrors.isRetryable(2001))
        assertTrue(PlaybackErrors.isRetryable(PlaybackErrors.ERROR_CODE_BEHIND_LIVE_WINDOW))
        assertFalse(PlaybackErrors.isRetryable(4001))
    }

    @Test
    fun `refused missing and unreadable streams automatically try another source`() {
        assertTrue(PlaybackErrors.shouldAutoTryNext(2004))
        assertTrue(PlaybackErrors.shouldAutoTryNext(2005))
        assertTrue(PlaybackErrors.shouldAutoTryNext(PlaybackErrors.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED))
        assertTrue(PlaybackErrors.shouldAutoTryNext(3001))
        assertFalse(PlaybackErrors.shouldAutoTryNext(2001))
        assertFalse(PlaybackErrors.shouldAutoTryNext(4001))
    }
}
