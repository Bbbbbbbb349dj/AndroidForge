package com.lagradost.cloudstream3.plugins

import java.io.File
import android.content.Context
import com.nuvio.app.features.cloudstream.CloudStreamRepository
import com.nuvio.app.features.cloudstream.CloudStreamPlatformStorage
import com.nuvio.app.features.cloudstream.CloudStreamPlatformRuntime
import com.nuvio.app.features.cloudstream.CloudStreamPluginId
import com.nuvio.app.features.cloudstream.normalizeCloudStreamRepositoryUrl
import kotlinx.serialization.Serializable
import kotlinx.coroutines.sync.Mutex

const val PLUGINS_KEY = "PLUGINS_KEY"
const val PLUGINS_KEY_LOCAL = "PLUGINS_KEY_LOCAL"
const val PLUGIN_VERSION_NOT_SET = Int.MIN_VALUE
const val PLUGIN_VERSION_ALWAYS_UPDATE = -1
const val EXTENSIONS_CHANNEL_ID = "cloudstream3.extensions"
const val EXTENSIONS_CHANNEL_NAME = "Extensions"
const val EXTENSIONS_CHANNEL_DESCRIPT = "Extension notification channel"

/**
 * Small compatibility surface for providers that inspect the CloudStream plugin registry.
 * Nuvio owns download/update state; downloaded plugins cannot invoke CloudStream's app UI.
 */
@Serializable
data class PluginData(
    val internalName: String,
    val url: String?,
    val isOnline: Boolean,
    val filePath: String,
    val version: Int,
) {
    fun toSitePlugin(): SitePlugin = SitePlugin(
        filePath, 1, maxOf(1, version), 1, internalName, internalName,
        emptyList(), File(filePath).name, null, null, null, null,
        File(filePath).length(), null,
    )
}

object PluginManager {
    const val TAG = "PluginManager"
    val lock = Mutex()
    @Volatile private var initialLoadFinished = false

    internal fun markInitialLoadFinished() {
        initialLoadFinished = true
    }

    private val localPluginData = linkedMapOf<String, PluginData>()
    private val onlinePluginData = linkedMapOf<String, PluginData>()
    private val loadedPlugins = linkedMapOf<String, BasePlugin>()
    private val completedPaths = mutableSetOf<String>()

    @Volatile var currentlyLoading: String? = null
    val plugins: Map<String, BasePlugin> get() = synchronized(this) { loadedPlugins.toMap() }
    val urlPlugins: Map<String, BasePlugin> get() = synchronized(this) {
        (onlinePluginData.values + localPluginData.values).mapNotNull { data ->
            loadedPlugins[data.filePath]?.let { (data.url ?: data.filePath) to it }
        }.toMap()
    }
    val pluginsLocal: Array<PluginData> get() = synchronized(this) { localPluginData.values.toTypedArray() }
    // Same JVM getter as upstream getPluginsOnline(); include installed packages even
    // if disabled or not yet class-loaded. Nuvio remains the owner of installation.
    val pluginsOnline: Array<PluginData> get() {
        val state = CloudStreamRepository.uiState.value
        return state.plugins.mapNotNull { item ->
            val version = item.installedVersion ?: return@mapNotNull null
            val path = CloudStreamPlatformStorage.expectedPackagePath(item.metadata.id.storageKey)
            if (!File(path).isFile) return@mapNotNull null
            PluginData(item.metadata.internalName, item.metadata.packageUrl, true, path, version)
        }.toTypedArray()
    }
    val loadedLocalPlugins: Boolean get() = synchronized(this) { localPluginData.isNotEmpty() }
    val loadedOnlinePlugins: Boolean get() = initialLoadFinished

    fun register(data: PluginData, plugin: BasePlugin) = synchronized(this) {
        completedPaths.remove(data.filePath)
        loadedPlugins[data.filePath] = plugin
        if (data.isOnline) onlinePluginData[data.filePath] = data else localPluginData[data.filePath] = data
    }

    internal fun markReady(filePath: String): Unit = synchronized(this) {
        if (filePath in loadedPlugins) completedPaths.add(filePath)
        Unit
    }
    internal fun isReady(filePath: String): Boolean = synchronized(this) { filePath in completedPaths }

    fun unregister(filePath: String) = synchronized(this) {
        completedPaths.remove(filePath)
        loadedPlugins.remove(filePath)
        localPluginData.remove(filePath)
        onlinePluginData.remove(filePath)
    }

    // The runtime owns beforeUnload and registry cleanup: never invoke it twice.
    fun unloadPlugin(absolutePath: String) {
        CloudStreamPlatformRuntime.unloadByFilePath(absolutePath)
    }

    fun getPluginSanitizedFileName(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(100) + "." + name.hashCode()

    fun getPluginPath(context: Context, internalName: String, repositoryUrl: String): File {
        val normalized = normalizeCloudStreamRepositoryUrl(repositoryUrl)
        val storageKey = CloudStreamPluginId(normalized, internalName).storageKey
        return File(CloudStreamPlatformStorage.expectedPackagePath(storageKey))
    }

    suspend fun loadSinglePlugin(context: android.content.Context, apiName: String): Boolean =
        com.nuvio.app.features.cloudstream.CloudStreamPlatformRuntime.reloadInstalledPlugin(context, apiName)

    /** Nuvio owns installed packages; plugins may request deletion but cannot mutate host state. */
    suspend fun deletePlugin(file: File): Boolean = false

    fun clear() = synchronized(this) {
        currentlyLoading = null
        initialLoadFinished = false
        loadedPlugins.clear()
        completedPaths.clear()
        localPluginData.clear()
        onlinePluginData.clear()
    }
}
