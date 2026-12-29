package com.nuvio.app.features.cloudstream

import kotlinx.coroutines.flow.StateFlow

data class CloudStreamRepositoryItem(
    val manifest: CloudStreamRepositoryManifest,
    val enabled: Boolean = true,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
)

data class CloudStreamPluginItem(
    val metadata: CloudStreamPluginMetadata,
    val compatibility: CloudStreamCompatibility,
    val installedVersion: Int? = null,
    val installedFileHash: CloudStreamFileHash? = null,
    val installedAtEpochMs: Long = 0L,
    val enabled: Boolean = false,
    val verified: Boolean = false,
    val isInstalling: Boolean = false,
    val errorMessage: String? = null,
) {
    val isInstalled: Boolean
        get() = installedVersion != null

    val hasUpdate: Boolean
        get() = installedVersion != null && metadata.version > installedVersion

    /** Disabling must remain available even if a repository later marks an installed plugin down. */
    val canChangeEnabledState: Boolean
        get() = isInstalled && (enabled || (verified && compatibility.isRunnable && metadata.status.canInstall))

    val isRunnable: Boolean
        get() = isInstalled && enabled && verified && compatibility.isRunnable
}

data class CloudStreamUiState(
    val repositories: List<CloudStreamRepositoryItem> = emptyList(),
    val discoveredRepositories: List<CloudStreamRepositoryManifest> = emptyList(),
    val plugins: List<CloudStreamPluginItem> = emptyList(),
    val registryRevision: Long = 0L,
    val securityWarningAccepted: Boolean = false,
)

/** Exact restored IDs first; legacy URL aliases may resolve only within
 * the same canonical repository and with the same extension internal name. */
internal fun CloudStreamUiState.canonicalProviderId(providerId: String): String {
    if (plugins.any { it.metadata.id.value == providerId }) return providerId
    val delimiter = providerId.lastIndexOf('#')
    if (delimiter <= 0 || delimiter >= providerId.lastIndex) return providerId
    val repository = try { normalizeCloudStreamRepositoryUrl(providerId.substring(0, delimiter)) }
        catch (_: IllegalArgumentException) { return providerId }
    val name = providerId.substring(delimiter + 1)
    return plugins.singleOrNull {
        it.metadata.id.normalizedRepositoryUrl == repository && it.metadata.internalName == name
    }?.metadata?.id?.value ?: providerId
}

internal fun CloudStreamUiState.providerRejection(providerId: String): String? {
    val resolved = canonicalProviderId(providerId)
    val entry = plugins.firstOrNull { it.metadata.id.value == resolved } ?: return "provider-not-found"
    return when {
        repositories.any { !it.enabled && it.manifest.sourceUrl == entry.metadata.repositoryManifestUrl } -> "repository-disabled"
        !entry.isInstalled -> "plugin-not-installed"
        !entry.verified -> "plugin-unverified"
        !entry.compatibility.isRunnable -> "runtime-incompatible"
        !entry.enabled -> "plugin-disabled"
        else -> null
    }
}

internal class CloudStreamProviderUnavailable(val reason: String) :
    IllegalStateException("CloudStream provider unavailable: $reason")

sealed interface AddCloudStreamRepositoryResult {
    data class Success(val repository: CloudStreamRepositoryManifest) : AddCloudStreamRepositoryResult
    data class Error(val message: String) : AddCloudStreamRepositoryResult
}

sealed interface CloudStreamInstallResult {
    data class Success(val plugin: CloudStreamPluginItem) : CloudStreamInstallResult
    data class Error(val message: String) : CloudStreamInstallResult
}

data class CloudStreamBulkInstallFailure(
    val pluginName: String,
    val message: String,
)

data class CloudStreamBulkInstallResult(
    val requestedCount: Int,
    val installedCount: Int,
    val enabledCount: Int,
    val skippedCount: Int,
    val failures: List<CloudStreamBulkInstallFailure> = emptyList(),
)

expect object CloudStreamRepository {
    val uiState: StateFlow<CloudStreamUiState>

    fun initialize()
    fun onProfileChanged(profileId: Int)
    fun clearLocalState()
    fun acceptSecurityWarning()

    suspend fun addRepository(rawUrl: String): AddCloudStreamRepositoryResult
    suspend fun discoverRepositories(rawInput: String): Result<Int>
    fun refreshRepository(manifestUrl: String)
    fun refreshAll()
    fun removeRepository(manifestUrl: String)
    fun setRepositoryEnabled(manifestUrl: String, enabled: Boolean)

    suspend fun installPlugin(pluginId: String): CloudStreamInstallResult
    suspend fun updatePlugin(pluginId: String): CloudStreamInstallResult
    suspend fun installAndEnablePlugins(pluginIds: List<String>): CloudStreamBulkInstallResult
    suspend fun openPluginSettings(pluginId: String): Result<Unit>
    fun setPluginEnabled(pluginId: String, enabled: Boolean)
    fun removePlugin(pluginId: String)

    suspend fun getMainPage(providerId: String, page: Int = 1): Result<List<Pair<String, List<CloudStreamSearchItem>>>>
    suspend fun search(query: String, providerId: String? = null): List<Result<List<CloudStreamSearchItem>>>
    suspend fun loadByExternalId(providerId: String, externalId: String): Result<CloudStreamLoadItem?>
    suspend fun load(providerId: String, data: String): Result<CloudStreamLoadItem>
    suspend fun loadLinks(providerId: String, data: String): Result<List<CloudStreamPlaybackSource>>
}

internal expect object CloudStreamPlatformStorage {
    fun initialize(context: Any?)
    fun setActiveProfile(profileId: Int)
    fun loadState(profileId: Int): String?
    fun saveState(profileId: Int, payload: String)
    fun savePackageAtomically(storageKey: String, bytes: ByteArray, ownerProfileId: Int)
    fun packageExists(storageKey: String): Boolean
    fun migratePackage(oldStorageKey: String, newStorageKey: String): Boolean
    fun packagePath(storageKey: String): String?
    fun deletePackage(storageKey: String)
    fun clearPackages()
    fun clearAllState()
}
