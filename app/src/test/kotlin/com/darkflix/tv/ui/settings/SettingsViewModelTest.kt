package com.darkflix.tv.ui.settings

import com.darkflix.tv.playback.PlayerSettings
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.ProviderConfigField
import com.darkflix.tv.ui.FakeProvider
import com.darkflix.tv.ui.MainDispatcherRule
import com.darkflix.tv.ui.testLibrary
import com.darkflix.tv.ui.testManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class SettingsViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val jellyfin = FakeProvider(
        "jellyfin",
        displayName = "Jellyfin",
        configFields = listOf(
            ProviderConfigField("url", "Adresse du serveur"),
            ProviderConfigField("apiKey", "Clé d’API", secret = true),
        ),
    )

    private fun viewModel(settings: InMemoryProviderSettings, player: MutableStateFlow<PlayerSettings> = MutableStateFlow(PlayerSettings())) =
        SettingsViewModel(
            providerManager = testManager(jellyfin, settings = settings),
            library = testLibrary(),
            providerChanges = settings.changes,
            playerSettings = player,
            updatePlayer = { transform -> player.value = transform(player.value) },
            versionName = "1.0",
        )

    @Test
    fun `secrets are masked and the status line lists missing fields`() = runTest {
        val settings = InMemoryProviderSettings()
        val vm = viewModel(settings)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.setConfigValue("jellyfin", "apiKey", "  s3cr3t ")
        advanceUntilIdle()

        val row = vm.uiState.value.providers.single()
        val key = row.fields.single { it.field.key == "apiKey" }
        assertEquals("••••••••", key.displayValue)
        assertNull(key.editableValue)
        assertEquals("s3cr3t", settings.configValue("jellyfin", "apiKey"))
        assertEquals("Activée · non renseigné : Adresse du serveur", row.statusLine)
    }

    @Test
    fun `disabling a provider updates the row`() = runTest {
        val settings = InMemoryProviderSettings()
        val vm = viewModel(settings)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.setProviderEnabled("jellyfin", false)
        advanceUntilIdle()

        val row = vm.uiState.value.providers.single()
        assertFalse(row.enabled)
        assertEquals("Désactivée", row.statusLine)
    }

    @Test
    fun `player choices cycle and data actions report their result`() = runTest {
        val player = MutableStateFlow(PlayerSettings(maxVideoHeight = null))
        val vm = viewModel(InMemoryProviderSettings(), player)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.updatePlayerSettings { it.copy(maxVideoHeight = SettingsViewModel.next(SettingsViewModel.QUALITY_CHOICES, it.maxVideoHeight)) }
        assertEquals(1080, vm.uiState.value.player.maxVideoHeight)
        assertEquals("Auto", SettingsViewModel.labelOf(SettingsViewModel.QUALITY_CHOICES, null))
        assertEquals(null, SettingsViewModel.next(SettingsViewModel.QUALITY_CHOICES, 480))

        vm.clearCache()
        advanceUntilIdle()
        assertEquals("Cache vidé.", vm.uiState.value.message)
        vm.dismissMessage()
        assertNull(vm.uiState.value.message)
    }
}
