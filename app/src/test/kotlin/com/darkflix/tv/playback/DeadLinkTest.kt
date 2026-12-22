package com.darkflix.tv.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeadLinkTest {

    @Test
    fun `a missing page is dead`() {
        assertTrue(DeadLink.isDead(404, "<html>Not Found</html>", complete = true))
        assertTrue(DeadLink.isDead(410, "", complete = true))
    }

    @Test
    fun `a short page saying the file is gone is dead`() {
        assertTrue(DeadLink.isDead(200, "<p>This video is no longer available</p>", complete = true))
        assertTrue(DeadLink.isDead(200, "Video unavailable", complete = true))
        assertTrue(DeadLink.isDead(200, "<h1>Fichier introuvable</h1>", complete = true))
    }

    @Test
    fun `a player page that mentions an error somewhere is kept`() {
        val start = "<script>var labels={notFound:'File not found'}</script>" + "x".repeat(2_000)
        assertFalse(DeadLink.isDead(200, start.take(2_001), complete = false))
        assertFalse(DeadLink.isDead(200, "File not found", complete = false))
    }

    @Test
    fun `an unclear answer is kept`() {
        assertFalse(DeadLink.isDead(500, "Video unavailable", complete = true))
        assertFalse(DeadLink.isDead(403, "", complete = true))
        assertFalse(DeadLink.isDead(200, "<video src='a.mp4'></video>", complete = true))
    }
}
