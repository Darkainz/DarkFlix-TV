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

    @Test
    fun `a long page that only says the file is gone is dead`() {
        // Seen on real hosts: a few thousand bytes of scripts and styles around one sentence.
        val script = "<script>var a='" + "x".repeat(20_000) + "';</script><style>.a{color:red}</style>"
        assertTrue(DeadLink.isDead(200, "<title>Video not found | Host</title>$script<h1>Not Found</h1>", complete = true))
        assertTrue(DeadLink.isDead(200, "$script<div><b>File Not Found</b></div>", complete = true))
        assertTrue(DeadLink.isDead(200, "$script<h1>This domain is for sale</h1>", complete = true))
    }

    @Test
    fun `a long page with a player is kept whatever it says`() {
        val filler = "<script>" + "x".repeat(5_000) + "</script>"
        assertFalse(DeadLink.isDead(200, "$filler<video id='v'></video><p>File not found</p>", complete = true))
        assertFalse(DeadLink.isDead(200, "$filler<iframe src='/e/1'></iframe><p>File not found</p>", complete = true))
    }

    @Test
    fun `an error text kept in a script, a style or a comment does not count`() {
        val filler = "x".repeat(3_000)
        assertFalse(DeadLink.isDead(200, "<script>var e='File not found $filler'</script><div id='player'></div>", complete = true))
        assertFalse(DeadLink.isDead(200, "<!-- file not found $filler --><div id='player'></div>", complete = true))
        assertFalse(DeadLink.isDead(200, "<noscript>File not found</noscript><p>$filler</p>", complete = true))
    }

    @Test
    fun `an opened page is judged on the text it shows`() {
        assertTrue(DeadLink.saysGone("Video not found | Host | Not Found\nvideo you are looking for is not found."))
        assertTrue(DeadLink.saysGone("404 Not Found | 404\nNot Found\nThe resource requested could not be found on this server!"))
        assertFalse(DeadLink.saysGone(""))
        assertFalse(DeadLink.saysGone("Film | Lecture"))
        assertFalse(DeadLink.saysGone("File not found " + "mot ".repeat(1_000)))
    }

    @Test
    fun `a long page with a lot to read is not a gone page`() {
        assertFalse(DeadLink.isDead(200, "<p>File not found</p><p>${"mot ".repeat(1_000)}</p>", complete = true))
    }
}
