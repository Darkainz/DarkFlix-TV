package com.darkflix.tv.desktop.update

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

private class FakeReleases : Releases {
    override var supported = true
    var version: String? = null
    var checkFails = false
    var downloadFails = false
    var checks = 0
    var checkHangs = false
    var downloadStalls = false
    var installed: File? = null
    override suspend fun newer(): String? {
        checks++
        if (checkHangs) awaitCancellation()
        if (checkFails) throw IOException("offline")
        return version
    }
    override fun download(): Flow<Download> = flow {
        emit(Download(40, null))
        if (downloadStalls) awaitCancellation()
        if (downloadFails) throw IOException("cut")
        emit(Download(100, File("setup.exe")))
    }
    var installFails = false
    override fun install(installer: File) {
        if (installFails) throw IOException("blocked")
        installed = installer
    }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DesktopUpdatesTest {
    private val releases = FakeReleases()
    private fun TestScope.updates() = DesktopUpdates(releases, backgroundScope)

    @Test
    fun `finds, downloads and installs a newer version`() = runTest(StandardTestDispatcher()) {
        releases.version = "0.3.8"
        val updates = updates()
        updates.check()
        runCurrent()
        assertEquals(UpdateState.Available("0.3.8"), updates.state.value)
        updates.download()
        runCurrent()
        assertEquals(UpdateState.Ready("0.3.8"), updates.state.value)
        updates.install()
        // Said at once: installing goes on for a while with the window still open.
        assertEquals(UpdateState.Installing("0.3.8"), updates.state.value)
        updates.install()
        updates.check()
        updates.later()
        assertTrue(updates.prompt.value)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(File("setup.exe"), releases.installed)
        assertEquals(UpdateState.Installing("0.3.8"), updates.state.value)
        // Longer than usual: said so, and the offer can be closed.
        advanceTimeBy(90_000)
        runCurrent()
        assertEquals(UpdateState.Installing("0.3.8", overdue = true), updates.state.value)
        updates.later()
        assertFalse(updates.prompt.value)
        // Past the updater's own limit: the installation did not happen, and it is offered again.
        advanceTimeBy(11 * 60_000L)
        runCurrent()
        assertEquals(UpdateState.Ready("0.3.8", installFailed = true), updates.state.value)
        assertTrue(updates.prompt.value)
        updates.install()
        assertEquals(UpdateState.Installing("0.3.8"), updates.state.value)
    }

    @Test
    fun `an installer which cannot start is said at once`() = runTest(StandardTestDispatcher()) {
        releases.version = "0.3.8"
        releases.installFails = true
        val updates = updates()
        updates.check()
        runCurrent()
        updates.download()
        runCurrent()
        updates.install()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(UpdateState.Ready("0.3.8", installFailed = true), updates.state.value)
    }

    @Test
    fun `says when there is nothing newer or it cannot tell`() = runTest(StandardTestDispatcher()) {
        val updates = updates()
        updates.check()
        runCurrent()
        assertEquals(UpdateState.UpToDate, updates.state.value)
        releases.checkFails = true
        updates.check()
        runCurrent()
        assertEquals(UpdateState.CheckFailed, updates.state.value)
    }

    @Test
    fun `a failed download can be tried again`() = runTest(StandardTestDispatcher()) {
        releases.version = "0.3.8"
        releases.downloadFails = true
        val updates = updates()
        updates.check()
        runCurrent()
        updates.download()
        runCurrent()
        assertEquals(UpdateState.DownloadFailed("0.3.8"), updates.state.value)
        releases.downloadFails = false
        updates.download()
        runCurrent()
        assertEquals(UpdateState.Ready("0.3.8"), updates.state.value)
    }

    @Test
    fun `a later check keeps a downloaded update, and one that fails keeps the offer`() = runTest(StandardTestDispatcher()) {
        releases.version = "0.3.8"
        val updates = updates()
        updates.check()
        runCurrent()
        releases.checkFails = true
        updates.check()
        runCurrent()
        assertEquals(UpdateState.Available("0.3.8"), updates.state.value)
        updates.download()
        runCurrent()
        updates.check()
        runCurrent()
        assertEquals(UpdateState.Ready("0.3.8"), updates.state.value)
        assertEquals(2, releases.checks)
    }

    @Test
    fun `checks at the start and every day, and Later hides the offer until the next one`() = runTest(StandardTestDispatcher()) {
        releases.version = "0.3.8"
        val updates = updates()
        updates.start()
        runCurrent()
        assertTrue(updates.prompt.value)
        updates.later()
        assertFalse(updates.prompt.value)
        advanceTimeBy(24 * 60 * 60 * 1000L + 1)
        runCurrent()
        assertEquals(2, releases.checks)
        assertTrue(updates.prompt.value)
    }

    @Test
    fun `a connection which stops answering does not leave it waiting for good`() = runTest(StandardTestDispatcher()) {
        releases.version = "0.3.8"
        releases.checkHangs = true
        val updates = updates()
        updates.check()
        advanceTimeBy(60_001)
        runCurrent()
        assertEquals(UpdateState.CheckFailed, updates.state.value)
        releases.checkHangs = false
        releases.downloadStalls = true
        updates.check()
        runCurrent()
        updates.download()
        advanceTimeBy(60_001)
        runCurrent()
        assertEquals(UpdateState.DownloadFailed("0.3.8"), updates.state.value)
        releases.checkFails = true
        updates.check()
        runCurrent()
        // The offer and its "Retry" stay.
        assertEquals(UpdateState.DownloadFailed("0.3.8"), updates.state.value)
    }

    @Test
    fun `does nothing outside an installed app`() = runTest(StandardTestDispatcher()) {
        releases.supported = false
        val updates = updates()
        updates.start()
        updates.check()
        runCurrent()
        assertEquals(0, releases.checks)
        assertEquals(UpdateState.Idle, updates.state.value)
    }
}
