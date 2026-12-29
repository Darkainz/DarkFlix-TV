package com.darkflix.tv.desktop.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class BackKeysTest {
    private val calls = mutableListOf<String>()
    private val keys = BackKeys().apply { back = { calls += "back" } }

    @Test
    fun theMouseBackButtonGoesBackUnlessThePlayerHadSomethingToClose() {
        keys.mouseBack()
        assertEquals(listOf("back"), calls)

        var panelOpen = true
        keys.playerBack = { panelOpen.also { panelOpen = false } }

        calls.clear()
        keys.mouseBack()
        assertEquals(emptyList<String>(), calls)

        keys.mouseBack()
        assertEquals(listOf("back"), calls)
    }
}
