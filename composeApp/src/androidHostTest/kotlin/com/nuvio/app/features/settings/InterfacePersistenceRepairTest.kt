package com.nuvio.app.features.settings

import android.app.Application
import android.content.Context
import com.nuvio.app.features.player.PlayerSettingsStorage
import kotlinx.serialization.json.buildJsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Storage/repository integration only: does not exercise Compose clicks or physical playback. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfacePersistenceRepairTest {
    @BeforeTest
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_theme_settings", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("nuvio_player_settings", Context.MODE_PRIVATE).edit().clear().commit()
        ThemeSettingsStorage.initialize(context)
        PlayerSettingsStorage.initialize(context)
        InterfaceStyleRepository.select(InterfaceStyle.Original)
    }

    @Test
    fun legacyModernSelectionMigratesOnlyTheDeviceInterfaceKey() {
        val context = RuntimeEnvironment.getApplication()
        ThemeSettingsStorage.saveSelectedTheme("CUSTOM")
        ThemeSettingsStorage.saveCustomThemeFirstColor("#123456")
        ThemeSettingsStorage.saveAmoledEnabled(true)
        ThemeSettingsStorage.saveNavBarStyle("classic")
        ThemeSettingsStorage.saveNavBarPosition("top")
        ThemeSettingsStorage.saveNavBarGlass("saved-glass-configuration")
        ThemeSettingsStorage.saveLiquidGlassEffectsEnabled(false)
        PlayerSettingsStorage.saveResizeMode("fit")
        PlayerSettingsStorage.savePlayerControlGlassEnabled(true)
        PlayerSettingsStorage.savePreferredAudioLanguage("ja")
        PlayerSettingsStorage.savePreferredSubtitleLanguage("hi")
        PlayerSettingsStorage.saveSecondaryPreferredSubtitleLanguage("ja")
        PlayerSettingsStorage.saveSubtitleAppearance("saved-subtitle-appearance")
        val theme = context.getSharedPreferences("nuvio_theme_settings", Context.MODE_PRIVATE)
        val player = context.getSharedPreferences("nuvio_player_settings", Context.MODE_PRIVATE)
        val expectedTheme = theme.all.filterKeys { it != "device_interface_style_v1" }
        val expectedPlayer = player.all.toMap()
        repeat(4) {
            InterfaceStyleRepository.select(InterfaceStyle.Modern)
            assertEquals(InterfaceStyle.Original, InterfaceStyleRepository.style.value)
            assertEquals("original", ThemeSettingsStorage.loadInterfaceStyle())
            InterfaceStyleRepository.restoreOriginal()
            assertEquals(InterfaceStyle.Original, InterfaceStyleRepository.style.value)
            assertEquals("original", ThemeSettingsStorage.loadInterfaceStyle())
            assertEquals(expectedTheme, theme.all.filterKeys { it != "device_interface_style_v1" })
            assertEquals(expectedPlayer, player.all)
        }
    }

    @Test
    fun legacyChoicesRestoreOriginalWithoutChangingPlayerPreferences() {
        InterfaceStyle.entries.forEach { style ->
            InterfaceStyleRepository.select(style)
            ThemeSettingsStorage.initialize(RuntimeEnvironment.getApplication())
            assertEquals(InterfaceStyle.Original, InterfaceStyle.decode(ThemeSettingsStorage.loadInterfaceStyle()))
        }
    }

    @Test
    fun cloudThemeReplacementDoesNotSelectAnInterface() {
        InterfaceStyle.entries.forEach { style ->
            InterfaceStyleRepository.select(style)
            assertFalse(ThemeSettingsStorage.exportToSyncPayload().toString().contains("device_interface_style"))
            ThemeSettingsStorage.replaceFromSyncPayload(buildJsonObject {})
            assertEquals(InterfaceStyle.Original, InterfaceStyleRepository.style.value)
            assertEquals(InterfaceStyle.Original, InterfaceStyle.decode(ThemeSettingsStorage.loadInterfaceStyle()))
        }
    }
}
