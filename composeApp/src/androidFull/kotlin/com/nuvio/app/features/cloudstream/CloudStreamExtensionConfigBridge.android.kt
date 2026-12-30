package com.nuvio.app.features.cloudstream

import android.content.Context
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.utils.ExtractorApi
import java.io.File
import java.util.WeakHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object CloudStreamExtensionConfigStore {
    private const val CONFIG_PREFS = "nuvio_cloudstream_ext_overrides"
    private const val KEY_PREFER_NUVIO_UI = "prefer_nuvio_settings_ui"
    private val defaultMainUrls = WeakHashMap<MainAPI, String>()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(if (com.nuvio.app.features.profiles.ProfileRepository.activeProfileId == 1) CONFIG_PREFS else CONFIG_PREFS + "_p" + com.nuvio.app.features.profiles.ProfileRepository.activeProfileId, Context.MODE_PRIVATE)

    private fun enabledKey(pluginId: String, apiClassName: String) =
        "enabled::$pluginId::$apiClassName"

    private fun urlKey(pluginId: String, apiClassName: String) =
        "mainUrl::$pluginId::$apiClassName"

    fun preferNuvioSettingsUi(context: Context?): Boolean {
        val ctx = context ?: return false
        return prefs(ctx).getBoolean(KEY_PREFER_NUVIO_UI, false)
    }

    fun setPreferNuvioSettingsUi(context: Context?, enabled: Boolean) {
        val ctx = context ?: return
        prefs(ctx).edit().putBoolean(KEY_PREFER_NUVIO_UI, enabled).apply()
    }

    fun recordDefaultUrl(pluginId: String, api: MainAPI): String = synchronized(defaultMainUrls) {
        // A new package instance may have a changed upstream default URL.
        // Keep only weak instance identities, not permanent old URLs across updates.
        defaultMainUrls.getOrPut(api) { api.mainUrl }
    }

    fun isSubProviderEnabled(context: Context?, pluginId: String, apiClassName: String): Boolean {
        val ctx = context ?: return true
        return prefs(ctx).getBoolean(enabledKey(pluginId, apiClassName), true)
    }

    fun getOverrideMainUrl(context: Context?, pluginId: String, apiClassName: String): String {
        val ctx = context ?: return ""
        return prefs(ctx).getString(urlKey(pluginId, apiClassName), "")?.trim().orEmpty()
    }

    fun setSubProviderConfig(
        context: Context,
        pluginId: String,
        apiClassName: String,
        enabled: Boolean,
        overrideMainUrl: String,
    ) {
        prefs(context).edit()
            .putBoolean(enabledKey(pluginId, apiClassName), enabled)
            .putString(urlKey(pluginId, apiClassName), overrideMainUrl.trim().trimEnd('/'))
            .apply()
    }

    fun applyOverrideToApi(pluginId: String, api: MainAPI) {
        val defaultUrl = recordDefaultUrl(pluginId, api)
        val ctx = CloudStreamPlatformRuntime.currentAppContext() ?: CloudStreamApp.context
        val overrideUrl = getOverrideMainUrl(ctx, pluginId, api.javaClass.name)
        val desired = overrideUrl.ifBlank { defaultUrl }
        if (desired.isNotBlank() && api.mainUrl != desired) {
            runCatching { api.mainUrl = desired }
        }
    }

    fun activeProviders(pluginId: String, providers: List<MainAPI>): List<MainAPI> {
        val ctx = CloudStreamPlatformRuntime.currentAppContext() ?: CloudStreamApp.context
        providers.forEach { api -> applyOverrideToApi(pluginId, api) }
        return providers.filter { api ->
            isSubProviderEnabled(ctx, pluginId, api.javaClass.name)
        }
    }
}

internal actual object CloudStreamExtensionConfigBridge {
    actual val isSupported: Boolean = true
    private val revision = MutableStateFlow(0L)
    actual val configurationRevision: kotlinx.coroutines.flow.StateFlow<Long> = revision
    internal fun notifyNativeSettingsChanged() { revision.update { it + 1 } }

    private const val KEY_DISABLED_PROVIDERS = "disabled_providers"

    private val HIDDEN_RAW_PREF_KEYS = setOf(
        "disabled_providers",
        "provider_test_status",
        "provider_profiles",
        "enabled_plugins_set",
    )

    actual fun preferNuvioSettingsUi(): Boolean =
        CloudStreamExtensionConfigStore.preferNuvioSettingsUi(
            CloudStreamPlatformRuntime.currentAppContext() ?: CloudStreamApp.context,
        )

    actual fun setPreferNuvioSettingsUi(enabled: Boolean) {
        CloudStreamExtensionConfigStore.setPreferNuvioSettingsUi(
            CloudStreamPlatformRuntime.currentAppContext() ?: CloudStreamApp.context,
            enabled,
        )
    }

    /** The inline gear represents ONLY a registered extension-native settings callback. */
    actual suspend fun supportsConfiguration(plugin: CloudStreamPluginItem): Boolean =
        CloudStreamPlatformRuntime.hasNativeSettings(plugin)

    actual suspend fun inspect(plugin: CloudStreamPluginItem): Result<CloudStreamPluginConfigSnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                val ctx = requireNotNull(CloudStreamPlatformRuntime.currentAppContext()) {
                    "Android context is not ready"
                }
                val details = CloudStreamPlatformRuntime.inspectPluginDetails(plugin)
                val providers = details.providers
                val subProviders = providers.map { api ->
                    val defaultUrl = CloudStreamExtensionConfigStore.recordDefaultUrl(plugin.metadata.id.value, api)
                    val overrideUrl = CloudStreamExtensionConfigStore.getOverrideMainUrl(
                        ctx,
                        plugin.metadata.id.value,
                        api.javaClass.name,
                    )
                    val enabled = CloudStreamExtensionConfigStore.isSubProviderEnabled(
                        ctx,
                        plugin.metadata.id.value,
                        api.javaClass.name,
                    )
                    CloudStreamExtensionConfigStore.applyOverrideToApi(plugin.metadata.id.value, api)
                    CloudStreamSubProviderConfig(
                        apiClassName = api.javaClass.name,
                        name = api.name,
                        defaultMainUrl = defaultUrl,
                        overrideMainUrl = overrideUrl,
                        lang = api.lang,
                        enabled = enabled,
                        supportedTypes = api.supportedTypes.map { it.name },
                    )
                }

                val dexScan = CloudStreamDexSettingsIndex.forPlugin(plugin)
                val internalClean = plugin.metadata.internalName.removeSuffix("Plugin").trim()
                    .ifBlank { plugin.metadata.name.trim() }
                val sharedPrefsDir = File(ctx.applicationInfo.dataDir, "shared_prefs")
                val existingMatchingFiles = sharedPrefsDir.listFiles()
                    ?.mapNotNull { f -> f.name.removeSuffix(".xml").takeIf { f.name.endsWith(".xml") } }
                    ?.filter { name ->
                        name.equals(internalClean, ignoreCase = true) ||
                            name.equals(plugin.metadata.internalName, ignoreCase = true) ||
                            name.equals(plugin.metadata.name, ignoreCase = true) ||
                            name.contains(internalClean, ignoreCase = true)
                    }
                    .orEmpty()

                val candidateFiles = (
                    existingMatchingFiles +
                        listOf(internalClean) +
                        dexScan.preferenceFiles +
                        listOf(plugin.metadata.internalName, plugin.metadata.name)
                    )
                    .map { it.trim() }
                    .filter(::safePreferenceFile)
                    .distinct()
                    .take(24)

                val primaryPrefFile = candidateFiles.firstOrNull() ?: internalClean.ifBlank { "PluginPrefs" }
                val disabledSet = candidateFiles
                    .flatMap { name ->
                        ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
                            .getStringSet(KEY_DISABLED_PROVIDERS, emptySet())
                            .orEmpty()
                    }
                    .toSet()

                val internalSources = discoverInternalSources(
                    pluginInstance = details.instance,
                    providers = providers,
                    extractors = details.extractors,
                    subProviders = subProviders,
                    dexClassCandidates = dexScan.providerListClasses,
                    disabledIds = disabledSet,
                )

                val entries = mutableListOf<CloudStreamPreferenceEntry>()
                val seenKeys = HashSet<String>()

                for (prefName in candidateFiles) {
                    val sp = ctx.getSharedPreferences(prefName, Context.MODE_PRIVATE)
                    sp.all.entries.sortedBy { it.key }.take(128).forEach { (key, rawVal) ->
                        if (entries.size >= 256 || key in HIDDEN_RAW_PREF_KEYS || rawVal is Set<*>) return@forEach
                        val valueType = when (rawVal) {
                            is Boolean -> "boolean"
                            is Int -> "int"
                            is Long -> "long"
                            is Float -> "float"
                            is String -> "string"
                            else -> return@forEach
                        }
                        if (seenKeys.add("$prefName::$key")) {
                            entries += CloudStreamPreferenceEntry(
                                prefFile = prefName,
                                key = key,
                                value = rawVal?.toString().orEmpty(),
                                valueType = valueType,
                                isDiscoveredHint = false,
                            )
                        }
                    }
                }

                // DataStore entries are JSON-backed and folder-qualified. Preserve
                // their actual storage provenance rather than writing to SharedPreferences.
                if (safePreferenceFile(internalClean)) {
                    val dataStoreTarget = DATASTORE_PREFIX + internalClean
                    CloudStreamApp.getKeys(internalClean).orEmpty().take(128).forEach { fullKey ->
                        val shortKey = fullKey.removePrefix("$internalClean/")
                        if (entries.size >= 256 || shortKey in HIDDEN_RAW_PREF_KEYS || shortKey.isBlank()) return@forEach
                        val raw = CloudStreamApp.getKey<Any>(fullKey)
                        val valueType = when (raw) {
                            is Boolean -> "boolean"
                            is Int -> "int"
                            is Long -> "long"
                            is Float, is Double -> "double"
                            is String -> "string"
                            else -> return@forEach
                        }
                        if (seenKeys.add("$dataStoreTarget::$shortKey")) {
                            entries += CloudStreamPreferenceEntry(
                                prefFile = dataStoreTarget, key = shortKey, value = raw.toString(),
                                valueType = valueType, isDiscoveredHint = false,
                            )
                        }
                    }
                }

                dexScan.preferenceKeys
                    .filterNot { it in HIDDEN_RAW_PREF_KEYS }
                    .take(14)
                    .forEach { hintKey ->
                        if (entries.none { it.key.equals(hintKey, ignoreCase = true) } &&
                            seenKeys.add("$primaryPrefFile::$hintKey")
                        ) {
                            val guessedType = when {
                                hintKey.contains("concurrency", true) || hintKey.endsWith("_count", true) -> "int"
                                hintKey.startsWith("enable", true) ||
                                    hintKey.startsWith("disable", true) ||
                                    hintKey.startsWith("is_", true) ||
                                    hintKey.startsWith("use_", true) ||
                                    hintKey.contains("adult", true) ||
                                    hintKey.contains("nsfw", true) -> "boolean"
                                else -> "string"
                            }
                            entries += CloudStreamPreferenceEntry(
                                prefFile = primaryPrefFile,
                                key = hintKey,
                                value = when (guessedType) {
                                    "boolean" -> "false"
                                    "int" -> "6"
                                    else -> ""
                                },
                                valueType = guessedType,
                                isDiscoveredHint = true,
                            )
                        }
                    }

                CloudStreamPluginConfigSnapshot(
                    pluginId = plugin.metadata.id.value,
                    pluginName = plugin.metadata.name,
                    hasNativeSettings = details.hasNativeSettings,
                    defaultPrefFile = primaryPrefFile,
                    candidatePrefFiles = candidateFiles,
                    subProviders = subProviders,
                    internalSources = internalSources,
                    preferences = entries,
                )
            }.onFailure { if (it is CancellationException || it is VirtualMachineError || it is ThreadDeath) throw it }
        }

    private fun discoverInternalSources(
        pluginInstance: Any,
        providers: List<MainAPI>,
        extractors: List<ExtractorApi>,
        subProviders: List<CloudStreamSubProviderConfig>,
        dexClassCandidates: List<String>,
        disabledIds: Set<String>,
    ): List<CloudStreamInternalSource> {
        val out = mutableListOf<CloudStreamInternalSource>()
        val seenIds = HashSet<String>()

        val loader = pluginInstance.javaClass.classLoader
        val pkg = pluginInstance.javaClass.`package`?.name.orEmpty()
        val classNames = buildList {
            if (pkg.isNotBlank()) {
                add("$pkg.ProvidersListKt")
                add("$pkg.ProviderListKt")
            }
            addAll(dexClassCandidates)
        }.distinct().take(8)

        if (loader != null && pkg.isNotBlank()) {
            for (clsName in classNames) {
                if (!clsName.startsWith("$pkg.") && clsName.substringBeforeLast('.') != pkg.substringBeforeLast('.')) continue
                val listObj = try {
                    val cls = Class.forName(clsName, false, loader)
                    if (cls.classLoader !== loader) continue
                    val getter = cls.declaredMethods.firstOrNull { m ->
                        java.lang.reflect.Modifier.isStatic(m.modifiers) && m.parameterCount == 0 &&
                            (m.name == "getProviders" || m.name == "buildProviders") &&
                            List::class.java.isAssignableFrom(m.returnType)
                    }
                    getter?.isAccessible = true
                    getter?.invoke(null) as? List<*>
                } catch (failure: Throwable) {
                    if (failure is VirtualMachineError || failure is ThreadDeath || failure is CancellationException) throw failure
                    CloudStreamHostLinkage.report("settings-discovery", failure)
                    null
                }

                listObj?.asSequence()?.take(256)?.forEach { item ->
                    if (item == null) return@forEach
                    val id = runCatching {
                        item.javaClass.getMethod("getId").invoke(item) as? String
                    }.getOrNull()?.trim().orEmpty()
                    val name = runCatching {
                        item.javaClass.getMethod("getName").invoke(item) as? String
                    }.getOrNull()?.trim().orEmpty()
                    if (id.isNotEmpty() && seenIds.add("scraper::$id")) {
                        out += CloudStreamInternalSource(
                            id = id,
                            name = name.ifEmpty { id },
                            kind = "Scraper",
                            enabled = id !in disabledIds,
                            canToggle = true,
                        )
                    }
                }
            }
        }

        subProviders.forEach { sub ->
            val key = "api::${sub.apiClassName}"
            if (seenIds.add(key)) {
                val typesLabel = sub.supportedTypes.take(2).joinToString("/")
                out += CloudStreamInternalSource(
                    id = key,
                    name = if (typesLabel.isNotBlank()) "${sub.name} ($typesLabel)" else sub.name,
                    kind = "Provider",
                    enabled = sub.enabled,
                    canToggle = true,
                )
            }
        }

        extractors
            .distinctBy { it.name.lowercase() }
            .sortedBy { it.name.lowercase() }
            .forEach { ext ->
                val extKey = "extractor::${ext.name}"
                if (ext.name.isNotBlank() && seenIds.add(extKey)) {
                    out += CloudStreamInternalSource(
                        id = extKey,
                        name = ext.name,
                        kind = "Extractor",
                        enabled = true,
                        canToggle = false,
                    )
                }
            }

        return out
    }

    actual suspend fun updateSubProvider(
        plugin: CloudStreamPluginItem,
        apiClassName: String,
        enabled: Boolean,
        overrideMainUrl: String,
    ): Result<CloudStreamPluginConfigSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val ctx = requireNotNull(CloudStreamPlatformRuntime.currentAppContext()) {
                "Android context is not ready"
            }
            CloudStreamExtensionConfigStore.setSubProviderConfig(
                context = ctx,
                pluginId = plugin.metadata.id.value,
                apiClassName = apiClassName,
                enabled = enabled,
                overrideMainUrl = overrideMainUrl,
            )
            inspect(plugin).getOrThrow()
        }
    }

    actual suspend fun toggleInternalSource(
        plugin: CloudStreamPluginItem,
        prefFile: String,
        sourceId: String,
        enabled: Boolean,
    ): Result<CloudStreamPluginConfigSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val profile = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
            val ctx = requireNotNull(CloudStreamPlatformRuntime.currentAppContext()) {
                "Android context is not ready"
            }
            if (sourceId.startsWith("api::")) {
                val apiClassName = sourceId.removePrefix("api::")
                val currentUrl = CloudStreamExtensionConfigStore.getOverrideMainUrl(
                    ctx,
                    plugin.metadata.id.value,
                    apiClassName,
                )
                CloudStreamExtensionConfigStore.setSubProviderConfig(
                    context = ctx,
                    pluginId = plugin.metadata.id.value,
                    apiClassName = apiClassName,
                    enabled = enabled,
                    overrideMainUrl = currentUrl,
                )
                return@runCatching inspect(plugin).getOrThrow()
            }

            val target = validatedTarget(plugin, prefFile, profile)
            require(!target.startsWith(DATASTORE_PREFIX)) { "Scraper settings require a preference file" }
            val targets = listOf(target)

            targets.forEach { fileName ->
                val sp = ctx.getSharedPreferences(fileName, Context.MODE_PRIVATE)
                val updated = HashSet(sp.getStringSet(KEY_DISABLED_PROVIDERS, emptySet()).orEmpty())
                if (enabled) updated.remove(sourceId) else updated.add(sourceId)
                sp.edit().putStringSet(KEY_DISABLED_PROVIDERS, updated).apply()
            }
            inspect(plugin).getOrThrow()
        }
    }

    actual suspend fun setAllInternalSources(
        plugin: CloudStreamPluginItem,
        prefFile: String,
        sourceIds: List<String>,
        enabled: Boolean,
    ): Result<CloudStreamPluginConfigSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val profile = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
            val ctx = requireNotNull(CloudStreamPlatformRuntime.currentAppContext()) {
                "Android context is not ready"
            }
            val scraperIds = sourceIds.filterNot { it.startsWith("api::") || it.startsWith("extractor::") }
            val apiIds = sourceIds.filter { it.startsWith("api::") }.map { it.removePrefix("api::") }

            apiIds.forEach { apiClassName ->
                val currentUrl = CloudStreamExtensionConfigStore.getOverrideMainUrl(
                    ctx,
                    plugin.metadata.id.value,
                    apiClassName,
                )
                CloudStreamExtensionConfigStore.setSubProviderConfig(
                    context = ctx,
                    pluginId = plugin.metadata.id.value,
                    apiClassName = apiClassName,
                    enabled = enabled,
                    overrideMainUrl = currentUrl,
                )
            }

            if (scraperIds.isNotEmpty()) {
                val target = validatedTarget(plugin, prefFile, profile)
                require(!target.startsWith(DATASTORE_PREFIX)) { "Scraper settings require a preference file" }
                val targets = listOf(target)

                targets.forEach { fileName ->
                    val sp = ctx.getSharedPreferences(fileName, Context.MODE_PRIVATE)
                    val updated = HashSet(sp.getStringSet(KEY_DISABLED_PROVIDERS, emptySet()).orEmpty())
                    if (enabled) updated.removeAll(scraperIds.toSet()) else updated.addAll(scraperIds)
                    sp.edit().putStringSet(KEY_DISABLED_PROVIDERS, updated).apply()
                }
            }
            inspect(plugin).getOrThrow()
        }
    }

    actual suspend fun savePreference(
        plugin: CloudStreamPluginItem,
        prefFile: String,
        key: String,
        value: String,
        valueType: String,
    ): Result<CloudStreamPluginConfigSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val profile = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
            val ctx = requireNotNull(CloudStreamPlatformRuntime.currentAppContext()) { "Android context is not ready" }
            val cleanKey = key.trim().takeIf { it.isNotEmpty() && it.length <= 256 }
                ?: error("Invalid preference key")
            val target = validatedTarget(plugin, prefFile, profile)
            val parsed: Any = when (valueType.lowercase()) {
                "boolean" -> when (value.lowercase()) { "true", "1" -> true; "false", "0" -> false; else -> error("Invalid boolean") }
                "int" -> value.trim().toIntOrNull() ?: error("Invalid integer")
                "long" -> value.trim().toLongOrNull() ?: error("Invalid long integer")
                "float" -> value.trim().toFloatOrNull()?.takeIf { it.isFinite() } ?: error("Invalid number")
                "double" -> value.trim().toDoubleOrNull()?.takeIf { it.isFinite() } ?: error("Invalid number")
                else -> value
            }
            check(profile == com.nuvio.app.features.profiles.ProfileRepository.activeProfileId) { "Profile changed" }
            if (target.startsWith(DATASTORE_PREFIX)) {
                // Use the original JSON folder/key, not an unqualified global key.
                with(com.lagradost.cloudstream3.utils.DataStore) { ctx.setKey(target.removePrefix(DATASTORE_PREFIX), cleanKey, parsed) }
            } else {
                val editor = ctx.getSharedPreferences(target, Context.MODE_PRIVATE).edit()
                when (parsed) {
                    is Boolean -> editor.putBoolean(cleanKey, parsed)
                    is Int -> editor.putInt(cleanKey, parsed)
                    is Long -> editor.putLong(cleanKey, parsed)
                    is Float -> editor.putFloat(cleanKey, parsed)
                    is Double -> error("SharedPreferences does not support Double; choose a supported type")
                    is String -> editor.putString(cleanKey, parsed)
                }
                editor.apply()
            }
            CloudStreamPlatformRuntime.unload(plugin.metadata.id.value)
            inspect(plugin).getOrThrow()
        }
    }

    actual suspend fun deletePreference(
        plugin: CloudStreamPluginItem,
        prefFile: String,
        key: String,
    ): Result<CloudStreamPluginConfigSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val profile = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
            val ctx = requireNotNull(CloudStreamPlatformRuntime.currentAppContext()) { "Android context is not ready" }
            val cleanKey = key.trim().takeIf { it.isNotEmpty() && it.length <= 256 } ?: error("Invalid preference key")
            val target = validatedTarget(plugin, prefFile, profile)
            check(profile == com.nuvio.app.features.profiles.ProfileRepository.activeProfileId) { "Profile changed" }
            if (target.startsWith(DATASTORE_PREFIX)) {
                with(com.lagradost.cloudstream3.utils.DataStore) { ctx.removeKey(target.removePrefix(DATASTORE_PREFIX), cleanKey) }
            } else {
                ctx.getSharedPreferences(target, Context.MODE_PRIVATE).edit().remove(cleanKey).apply()
            }
            CloudStreamPlatformRuntime.unload(plugin.metadata.id.value)
            inspect(plugin).getOrThrow()
        }
    }

    /** Only a storage target present in the current extension's inspection may be edited. */
    private suspend fun validatedTarget(plugin: CloudStreamPluginItem, target: String, profile: Int): String {
        val snapshot = inspect(plugin).getOrThrow()
        check(profile == com.nuvio.app.features.profiles.ProfileRepository.activeProfileId) { "Profile changed" }
        val requested = target.trim().ifBlank { snapshot.defaultPrefFile }
        if (requested.startsWith(DATASTORE_PREFIX)) {
            require(snapshot.preferences.any { it.prefFile == requested }) { "Unknown extension DataStore folder" }
        } else {
            require(safePreferenceFile(requested) && requested in snapshot.candidatePrefFiles) { "Unknown extension preference file" }
        }
        return requested
    }

    private const val DATASTORE_PREFIX = "CloudStream DataStore:"
    private fun safePreferenceFile(name: String): Boolean =
        name.length in 1..100 && name.matches(Regex("[A-Za-z0-9_. -]+")) &&
            name != "." && name != ".." &&
            !name.startsWith("nuvio_", true) && !name.startsWith("androidx.", true) &&
            !name.startsWith("com.nuvio.", true) && !name.equals("rebuild_preference", true)

    actual suspend fun reloadPlugin(plugin: CloudStreamPluginItem): Result<CloudStreamPluginConfigSnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                CloudStreamPlatformRuntime.unload(plugin.metadata.id.value)
                inspect(plugin).getOrThrow()
            }
        }

}
