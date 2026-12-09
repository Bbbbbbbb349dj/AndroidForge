package com.nuvio.app.features.plugins

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.cloudstream.*
import com.nuvio.app.features.settings.InterfaceStyle
import com.nuvio.app.features.settings.InterfaceStyleRepository
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** Real Compose controls/callbacks in every style; not installed-plugin runtime/persistence proof. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CloudStreamInlineControlsTest {
    @get:Rule val compose = createComposeRule()
    @Test fun settingsCapabilityAndEnableControlsAreConsistentAcrossStyles() {
        val meta = CloudStreamRepositoryParser.parsePluginList("https://example.com/repo.json", "https://example.com/plugins.json",
            """[{"name":"Example","internalName":"Example","url":"https://example.com/p.cs3","version":1,"status":1}]""").single()
        val plugin = mutableStateOf(CloudStreamPluginItem(meta, CloudStreamCompatibilityResolver.resolve(meta, true),
            installedVersion = 1, enabled = true, verified = true))
        val configurable = mutableStateOf(false)
        var settings = 0
        var toggles = 0
        compose.setContent {
            NuvioTheme {
                ExtensionInstalledControls(plugin.value, configurable.value, onConfigure = { settings++ }, onToggle = {
                    toggles++; plugin.value = plugin.value.copy(enabled = it)
                })
            }
        }
        InterfaceStyle.entries.forEach { style ->
            compose.runOnIdle { InterfaceStyleRepository.select(style); configurable.value = false }
            compose.onNodeWithContentDescription("Settings for Example").assertDoesNotExist()
            compose.onNodeWithContentDescription("Enable Example").assertIsOn().performClick().assertIsOff()
            compose.onNodeWithContentDescription("Enable Example").performClick().assertIsOn()
            compose.runOnIdle { configurable.value = true }
            compose.onNodeWithContentDescription("Settings for Example").performClick()
        }
        compose.runOnIdle { assertEquals(3, settings); assertEquals(6, toggles) }
    }
}
