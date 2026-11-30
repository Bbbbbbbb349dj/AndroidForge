package com.nuvio.app.features.settings

import android.app.Application
import android.content.Context
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.PlayerSettingsStorage
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlayerPreferencesV125Test {
    @BeforeTest fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_enhanced_settings", Context.MODE_PRIVATE).edit().clear().commit()
        NuvioEnhancedSettingsStorage.initialize(context)
    }

    @Test fun safeDefaultsForExistingProfiles() {
        val settings = NuvioEnhancedSettingsRepository.uiState.value
        assertFalse(settings.pictureInPictureEnabled)
        assertTrue(settings.showChaptersButton)
        assertEquals("Ocean", settings.playerControlTheme)
    }

    @Test fun independentPreferencesSurviveStorageReinitialization() {
        val repository = NuvioEnhancedSettingsRepository
        repository.setPictureInPictureEnabled(true)
        repository.setShowChaptersButton(false)
        repository.setCustomPlayerControlColor(0x123ABC)
        NuvioEnhancedSettingsStorage.initialize(RuntimeEnvironment.getApplication())
        val loaded = repository.uiState.value
        assertTrue(loaded.pictureInPictureEnabled)
        assertFalse(loaded.showChaptersButton)
        assertEquals("Custom", loaded.playerControlTheme)
        assertEquals(0x123ABC, loaded.customPlayerControlColor)
        repository.setPlayerControlTheme("Rose")
        repository.setPictureInPictureEnabled(false)
        NuvioEnhancedSettingsStorage.initialize(RuntimeEnvironment.getApplication())
        assertFalse(repository.uiState.value.pictureInPictureEnabled)
        assertFalse(repository.uiState.value.showChaptersButton)
        assertEquals("Rose", repository.uiState.value.playerControlTheme)
        assertEquals(0x123ABC, repository.uiState.value.customPlayerControlColor)
        assertEquals(0xFF9DCB, PlayerControlThemes.color(repository.uiState.value))
    }

    @Test fun playerThemesNeverOverwriteGlassBackground() {
        PlayerSettingsStorage.initialize(RuntimeEnvironment.getApplication())
        for (glass in listOf(false, true)) {
            PlayerSettingsRepository.setPlayerControlGlassEnabled(glass)
            val before = PlayerSettingsStorage.loadPlayerControlGlassEnabled()
            PlayerControlThemes.names.forEach { NuvioEnhancedSettingsRepository.setPlayerControlTheme(it) }
            NuvioEnhancedSettingsRepository.setCustomPlayerControlColor(0x345678)
            NuvioEnhancedSettingsRepository.setPictureInPictureEnabled(true)
            NuvioEnhancedSettingsRepository.setShowChaptersButton(false)
            assertEquals(before, PlayerSettingsStorage.loadPlayerControlGlassEnabled())
            assertEquals(glass, PlayerSettingsRepository.uiState.value.playerControlGlassEnabled)
        }
    }

    @Test fun backArrowCornerPersistsIndependentlyOfPipAndChapters() {
        val repository = NuvioEnhancedSettingsRepository
        assertFalse(repository.uiState.value.playerBackButtonOnRight)
        repository.setPlayerBackButtonOnRight(true)
        repository.setPictureInPictureEnabled(true)
        repository.setShowChaptersButton(false)
        NuvioEnhancedSettingsStorage.initialize(RuntimeEnvironment.getApplication())
        assertTrue(repository.uiState.value.playerBackButtonOnRight)
        assertTrue(repository.uiState.value.pictureInPictureEnabled)
        assertFalse(repository.uiState.value.showChaptersButton)
        repository.setPlayerBackButtonOnRight(false)
        NuvioEnhancedSettingsStorage.initialize(RuntimeEnvironment.getApplication())
        assertFalse(repository.uiState.value.playerBackButtonOnRight)
        assertTrue(repository.uiState.value.pictureInPictureEnabled)
        assertFalse(repository.uiState.value.showChaptersButton)
    }

    @Test fun unknownThemeFallsBackAndCustomColorIsRgb() {
        NuvioEnhancedSettingsRepository.setPlayerControlTheme("unknown")
        assertEquals("Ocean", NuvioEnhancedSettingsRepository.uiState.value.playerControlTheme)
        NuvioEnhancedSettingsRepository.setCustomPlayerControlColor(0xAA123456.toInt())
        assertEquals(0x123456, PlayerControlThemes.color(NuvioEnhancedSettingsRepository.uiState.value))
    }
}
