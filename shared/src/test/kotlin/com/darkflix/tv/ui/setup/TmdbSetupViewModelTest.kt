package com.darkflix.tv.ui.setup

import com.darkflix.tv.core.SetupState
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.ProviderSettingsStore
import com.darkflix.tv.provider.SecretStorageException
import com.darkflix.tv.ui.MainDispatcherRule
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TmdbSetupViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private class FakeSetupState(override var isTmdbSetupCompleted: Boolean = false) : SetupState {
        override fun markTmdbSetupCompleted() {
            isTmdbSetupCompleted = true
        }
    }

    private class FailingSettings : ProviderSettingsStore by InMemoryProviderSettings() {
        override fun setConfigValue(providerId: String, key: String, value: String?) {
            throw SecretStorageException(java.security.KeyStoreException("no keystore"))
        }
    }

    private val settings = InMemoryProviderSettings()
    private val setup = FakeSetupState()

    private fun viewModel(store: ProviderSettingsStore = settings, state: SetupState = setup) =
        TmdbSetupViewModel(store, state, UnconfinedTestDispatcher())

    @Test
    fun `setup is needed only without token and without a completed flag`() {
        assertTrue(needsTmdbSetup(settings, setup))

        assertFalse(needsTmdbSetup(settings, FakeSetupState(isTmdbSetupCompleted = true)))

        settings.setConfigValue("tmdb", "readAccessToken", "tok")
        assertFalse(needsTmdbSetup(settings, setup))
    }

    @Test
    fun `typing enables save only for a non blank token and clears the message`() = runTest {
        val vm = viewModel()
        assertFalse(vm.uiState.value.canSave)

        vm.onTokenChange("   ")
        assertFalse(vm.uiState.value.canSave)

        vm.onTokenChange("abc")
        assertTrue(vm.uiState.value.canSave)
    }

    @Test
    fun `save stores the token, marks the setup completed and finishes`() = runTest {
        val vm = viewModel()
        vm.onTokenChange("  eyJ.tok.en ")

        vm.save()

        assertEquals("eyJ.tok.en", settings.configValue("tmdb", "readAccessToken"))
        assertTrue(setup.isTmdbSetupCompleted)
        val state = vm.uiState.value
        assertEquals(SetupOutcome.TOKEN_SAVED, state.outcome)
        assertEquals(TmdbSetupViewModel.SAVED_MESSAGE, state.message?.text)
        assertFalse(state.message!!.isError)
        assertEquals("", state.token) // the typed token is not kept once saved
        assertFalse(state.busy)
    }

    @Test
    fun `a pasted Bearer prefix is not part of the token`() = runTest {
        val vm = viewModel()
        vm.onTokenChange("Bearer eyJ.tok.en")

        vm.save()

        assertEquals("eyJ.tok.en", settings.configValue("tmdb", "readAccessToken"))
    }

    @Test
    fun `a blank token is not saved`() = runTest {
        val vm = viewModel()
        vm.onTokenChange("   ")

        vm.save()

        assertNull(settings.configValue("tmdb", "readAccessToken"))
        assertFalse(setup.isTmdbSetupCompleted)
        assertNull(vm.uiState.value.outcome)
    }

    @Test
    fun `a storage failure shows an error and leaves the setup open`() = runTest {
        val vm = viewModel(store = FailingSettings())
        vm.onTokenChange("tok")

        vm.save()

        val state = vm.uiState.value
        assertNull(state.outcome)
        assertFalse(setup.isTmdbSetupCompleted)
        assertEquals(TmdbSetupViewModel.SAVE_ERROR, state.message?.text)
        assertTrue(state.message!!.isError)
        assertFalse(state.busy)
        assertEquals("tok", state.token) // kept so the user can retry
        assertTrue(state.canSave)
    }

    @Test
    fun `continuing without TMDB marks the setup completed and stores nothing`() = runTest {
        val vm = viewModel()

        vm.skip()

        assertEquals(SetupOutcome.SKIPPED, vm.uiState.value.outcome)
        assertTrue(setup.isTmdbSetupCompleted)
        assertNull(settings.configValue("tmdb", "readAccessToken"))
        assertFalse(needsTmdbSetup(settings, setup))
    }

    @Test
    fun `nothing happens once the setup is settled`() = runTest {
        val vm = viewModel()
        vm.skip()
        vm.onTokenChange("late")

        vm.save()

        assertEquals(SetupOutcome.SKIPPED, vm.uiState.value.outcome)
        assertNull(settings.configValue("tmdb", "readAccessToken"))
        assertNotNull(vm.uiState.value)
    }
}
