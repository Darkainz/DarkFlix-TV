package com.darkflix.tv.ui.settings

import com.darkflix.tv.playback.PlayerSettings
import com.darkflix.tv.playback.VideoEnhancement
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.ProviderConfigField
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderSettingsStore
import com.darkflix.tv.provider.SecretStorageException
import com.darkflix.tv.provider.TwoLevelProviderCache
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
import org.junit.Assert.assertTrue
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

    @Test
    fun `the ad blocking switch is on by default and flips only its own setting`() = runTest {
        val player = MutableStateFlow(PlayerSettings(maxVideoHeight = 720))
        val vm = viewModel(InMemoryProviderSettings(), player)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        assertTrue(vm.uiState.value.player.adBlockEnabled)

        vm.updatePlayerSettings(SettingsViewModel::toggleAdBlock)
        assertFalse(vm.uiState.value.player.adBlockEnabled)
        assertEquals(720, vm.uiState.value.player.maxVideoHeight)
        assertTrue(vm.uiState.value.player.autoplayNextEpisode)

        vm.updatePlayerSettings(SettingsViewModel::toggleAdBlock)
        assertTrue(vm.uiState.value.player.adBlockEnabled)
        assertEquals("Bloquer les publicités du lecteur web", SettingsViewModel.AD_BLOCK_TITLE)
        assertTrue(SettingsViewModel.AD_BLOCK_HINT.isNotBlank() && '\n' !in SettingsViewModel.AD_BLOCK_HINT)
    }

    private val tmdb = FakeProvider(
        "tmdb",
        displayName = "TMDB",
        configFields = listOf(ProviderConfigField("readAccessToken", "Jeton de lecture TMDB (v4)", secret = true, hint = "Optionnel si fourni au build")),
    )

    private fun tmdbViewModel(settings: ProviderSettingsStore, onSetup: () -> Unit = {}) = SettingsViewModel(
        providerManager = ProviderManager(listOf(tmdb), settings, TwoLevelProviderCache(store = null), timeoutMillis = 5_000, workContext = kotlin.coroutines.EmptyCoroutineContext),
        library = testLibrary(),
        providerChanges = settings.changes,
        playerSettings = MutableStateFlow(PlayerSettings()),
        updatePlayer = {},
        versionName = "1.0",
        markSetupCompleted = onSetup,
    )

    @Test
    fun `the TMDB card tells whether a token is saved without showing it`() = runTest {
        val settings = InMemoryProviderSettings()
        var setups = 0
        val vm = tmdbViewModel(settings) { setups++ }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        var field = vm.uiState.value.providers.single().fields.single()
        assertEquals("Non renseigné", field.displayValue)
        assertFalse(field.isSet)
        assertEquals(SettingsViewModel.TMDB_TOKEN_HINT, field.field.hint)

        vm.setConfigValue("tmdb", "readAccessToken", "  Bearer eyJ.tok  ")
        advanceUntilIdle()

        field = vm.uiState.value.providers.single().fields.single()
        assertEquals("Jeton enregistré (chiffré)", field.displayValue)
        assertNull(field.editableValue)
        assertEquals("eyJ.tok", settings.configValue("tmdb", "readAccessToken"))
        assertEquals(SettingsViewModel.TOKEN_SAVED_MESSAGE, vm.uiState.value.sourcesMessage)
        assertEquals(1, setups)
    }

    @Test
    fun `removing the TMDB token clears it and confirms`() = runTest {
        val settings = InMemoryProviderSettings()
        settings.setConfigValue("tmdb", "readAccessToken", "tok")
        var setups = 0
        val vm = tmdbViewModel(settings) { setups++ }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.removeTmdbToken()
        advanceUntilIdle()

        assertNull(settings.configValue("tmdb", "readAccessToken"))
        assertEquals("Non renseigné", vm.uiState.value.providers.single().fields.single().displayValue)
        assertEquals(SettingsViewModel.TOKEN_REMOVED_MESSAGE, vm.uiState.value.sourcesMessage)
        assertEquals(1, setups) // removing also settles the first-launch screen
        vm.dismissSourcesMessage()
        assertNull(vm.uiState.value.sourcesMessage)
    }

    @Test
    fun `a secret that cannot be stored securely shows an error and does not settle the setup`() = runTest {
        val failing = object : ProviderSettingsStore by InMemoryProviderSettings() {
            override fun setConfigValue(providerId: String, key: String, value: String?) {
                throw SecretStorageException(java.security.KeyStoreException("no keystore"))
            }
        }
        var setups = 0
        val vm = tmdbViewModel(failing) { setups++ }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.setConfigValue("tmdb", "readAccessToken", "tok")
        advanceUntilIdle()

        assertEquals(SettingsViewModel.STORE_ERROR_MESSAGE, vm.uiState.value.sourcesMessage)
        assertEquals(0, setups)
    }

    @Test
    fun `other providers keep the generic masked display and no source message`() = runTest {
        val settings = InMemoryProviderSettings()
        val vm = viewModel(settings)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.setConfigValue("jellyfin", "apiKey", "k")
        advanceUntilIdle()

        assertNull(vm.uiState.value.sourcesMessage)
        assertEquals("••••••••", vm.uiState.value.providers.single().fields.single { it.field.key == "apiKey" }.displayValue)
    }

    @Test
    fun `settings publish the selected enhancement mode and its french label`() = runTest {
        val player = MutableStateFlow(PlayerSettings())
        val vm = viewModel(InMemoryProviderSettings(), player)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        assertEquals(VideoEnhancement.OFF, vm.uiState.value.player.videoEnhancement)
        assertEquals(
            "Désactivée",
            SettingsViewModel.labelOf(SettingsViewModel.VIDEO_ENHANCEMENT_CHOICES, vm.uiState.value.player.videoEnhancement),
        )

        vm.updatePlayerSettings { it.copy(videoEnhancement = VideoEnhancement.STANDARD) }

        assertEquals(VideoEnhancement.STANDARD, vm.uiState.value.player.videoEnhancement)
        assertEquals(
            "Standard · expérimental",
            SettingsViewModel.labelOf(SettingsViewModel.VIDEO_ENHANCEMENT_CHOICES, vm.uiState.value.player.videoEnhancement),
        )

        vm.updatePlayerSettings { it.copy(videoEnhancement = VideoEnhancement.AUTO) }
        assertEquals(VideoEnhancement.AUTO, vm.uiState.value.player.videoEnhancement)
        assertEquals(
            "Automatique",
            SettingsViewModel.labelOf(SettingsViewModel.VIDEO_ENHANCEMENT_CHOICES, vm.uiState.value.player.videoEnhancement),
        )

        vm.updatePlayerSettings { it.copy(videoEnhancement = VideoEnhancement.OFF) }
        assertEquals(VideoEnhancement.OFF, vm.uiState.value.player.videoEnhancement)
    }

    @Test
    fun `optional config fields keep the provider status enabled when blank`() = runTest {
        val optionalProvider = FakeProvider(
            "bingebang",
            displayName = "BingeBang",
            configFields = listOf(
                ProviderConfigField("embedBaseUrl", "Serveur d’intégration", optional = true),
                ProviderConfigField("servers", "Ordre des serveurs", optional = true),
            ),
        )
        val settings = InMemoryProviderSettings()
        val vm = SettingsViewModel(
            providerManager = testManager(optionalProvider, settings = settings),
            library = testLibrary(),
            providerChanges = settings.changes,
            playerSettings = MutableStateFlow(PlayerSettings()),
            updatePlayer = {},
            versionName = "1.0",
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        val row = vm.uiState.value.providers.single()
        assertEquals("Activée", row.statusLine)
    }

}
