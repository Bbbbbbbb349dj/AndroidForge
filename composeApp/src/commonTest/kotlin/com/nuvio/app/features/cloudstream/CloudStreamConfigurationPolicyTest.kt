package com.nuvio.app.features.cloudstream

import kotlin.test.*

class CloudStreamConfigurationPolicyTest {
    private val empty = CloudStreamPluginConfigSnapshot("id", "Test", false, "prefs")
    @Test fun noConfigurationDoesNotGetASettingsButton() { assertFalse(empty.hasConfiguration) }
    @Test fun nativeSettingsAreSupported() { assertTrue(empty.copy(hasNativeSettings = true).hasConfiguration) }
    @Test fun providerOverridesAndPreferencesAreSupported() {
        assertTrue(empty.copy(subProviders = listOf(CloudStreamSubProviderConfig("api", "name", "https://example.org", "", "en", true))).hasConfiguration)
        assertTrue(empty.copy(preferences = listOf(CloudStreamPreferenceEntry("p", "k", "v", "string"))).hasConfiguration)
    }
    @Test fun readOnlyExtractorsAloneDoNotGetASettingsButton() {
        val source = CloudStreamInternalSource("id", "Test", "Extractor", canToggle = false)
        assertFalse(empty.copy(internalSources = listOf(source)).hasConfiguration)
        assertTrue(empty.copy(internalSources = listOf(source.copy(canToggle = true))).hasConfiguration)
    }
    @Test fun disablingRemainsPossibleWhenInstalledExtensionBecomesDownOrUnverified() {
        val meta = CloudStreamRepositoryParser.parsePluginList("https://example.com/repo.json", "https://example.com/plugins.json",
            """[{"name":"Example","internalName":"Example","url":"https://example.com/p.cs3","version":1,"status":0}]""").single()
        val item = CloudStreamPluginItem(meta, CloudStreamCompatibilityResolver.resolve(meta, true), installedVersion = 1, enabled = true, verified = false)
        assertTrue(item.canChangeEnabledState)
        assertFalse(item.copy(enabled = false).canChangeEnabledState)
        assertFalse(item.copy(installedVersion = null).canChangeEnabledState)
    }
}
