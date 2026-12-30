package com.darkflix.tv.playback

import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackSessionStoreTest {

    private val store = PlaybackSessionStore()

    private fun request(id: String) =
        PlaybackRequest(Media(id = "test:movie", title = "Film", type = MediaType.MOVIE), null, null, source("a", id))

    @Test
    fun `the newest session is always there`() {
        repeat(200) { number ->
            val key = store.put(request("s$number"))
            assertEquals("s$number", store.get(key)?.source?.id)
        }
    }

    @Test
    fun `the oldest sessions are the ones forgotten`() {
        val keys = (1..25).map { store.put(request("s$it")) }

        keys.take(5).forEach { assertNull(store.get(it)) }
        keys.drop(5).forEach { assertNotNull(store.get(it)) }
    }

    @Test
    fun `the session an open player uses is kept, until it is released`() {
        val open = store.put(request("open"))
        store.hold(open)

        repeat(200) { store.put(request("s$it")) }
        assertEquals("open", store.get(open)?.source?.id)

        store.release(open)
        store.put(request("next"))
        assertNull(store.get(open))
    }
}
