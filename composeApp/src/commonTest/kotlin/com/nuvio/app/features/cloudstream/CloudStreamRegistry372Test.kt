package com.nuvio.app.features.cloudstream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CloudStreamRegistry372Test {
    private val url = "https://example.invalid/repo.json"
    private val id = CloudStreamPluginId(url, "Provider")
    private val metadata = CloudStreamPluginMetadata(
        id, url, "$url/plugin.cs3", CloudStreamPluginStatus.Ok, 1,
        "Provider", "Provider", emptyList(), null, null, null, null,
        emptyList(), emptyList(), null, 1, null,
    )
    private val plugin = CloudStreamPluginItem(
        metadata,
        CloudStreamCompatibility(CloudStreamRuntimeKind.AndroidDex, CloudStreamPlatformSupport.AndroidOnly, reason = "test"),
        installedVersion = 1, enabled = true, verified = true,
    )
    private val repo = CloudStreamRepositoryItem(
        CloudStreamRepositoryManifest(url, "test", null, null, 1, emptyList()),
    )
    private fun state(item: CloudStreamPluginItem = plugin, repository: CloudStreamRepositoryItem = repo) =
        CloudStreamUiState(repositories = listOf(repository), plugins = listOf(item))

    @Test fun availabilityIsExactAndHonorsRepositoryState() {
        assertNull(state().providerRejection(id.value))
        assertEquals("provider-not-found", state().providerRejection("https://other.invalid/repo.json#Provider"))
        assertEquals("repository-disabled", state(repository = repo.copy(enabled = false)).providerRejection(id.value))
        assertEquals("plugin-disabled", state(plugin.copy(enabled = false)).providerRejection(id.value))
        assertEquals("plugin-unverified", state(plugin.copy(verified = false)).providerRejection(id.value))
        assertEquals("plugin-not-installed", state(plugin.copy(installedVersion = null)).providerRejection(id.value))
        assertEquals("runtime-incompatible", state(plugin.copy(compatibility = plugin.compatibility.copy(
            runtimeKind = CloudStreamRuntimeKind.UnsupportedAndroidDex))).providerRejection(id.value))
    }
}
