package com.nuvio.app.features.cloudstream

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Resources
import co.touchlab.kermit.Logger
import com.lagradost.api.setContext
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.LiveSearchResponse
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.MovieSearchResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TorrentLoadResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvSeriesSearchResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.fixUrl
import com.lagradost.cloudstream3.actions.VideoClickActionHolder
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.plugins.PluginData
import com.lagradost.cloudstream3.plugins.PluginManager
import com.lagradost.cloudstream3.plugins.RepositoryManager
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData
import com.lagradost.cloudstream3.MainActivity as NativeHostEvents
import com.lagradost.cloudstream3.network.initClient
import com.lagradost.cloudstream3.syncproviders.SyncIdName
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.extractorApis
import com.nuvio.app.core.diagnostics.RuntimeDiagnostics
import com.nuvio.app.core.diagnostics.Observability
import dalvik.system.PathClassLoader
import java.io.File
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.DeviceLanguagePreferences
import com.nuvio.app.features.player.resolvePreferredSubtitleLanguageTargets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal actual object CloudStreamPlatformRuntime {
    actual val supportsAndroidDex: Boolean = true

    private val log = Logger.withTag("CloudStreamDex")
    private val json = Json { ignoreUnknownKeys = true }
    private val loadMutex = Mutex()
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loadedLock = Any()
    private val loaded = linkedMapOf<String, LoadedPlugin>()
    private data class LoadFrame(val id: String, val repository: String, val profile: Int, val settingsOnly: Boolean, var loader: NativeExtensionClassLoader? = null)
    private val loadFrames = ThreadLocal<MutableList<LoadFrame>>()
    private val pendingDependencyLoads = mutableSetOf<Pair<Int, String>>()
    private val nativeRegistryEpoch = java.util.concurrent.atomic.AtomicLong(0L)
    private const val MAX_DEPENDENCY_DEPTH = 8
    private data class LoadFailure(val version: Int?, val hash: String?, val at: Long, val kind: String)
    private val recentLoadFailures = linkedMapOf<String, LoadFailure>()
    private var appContext: Context? = null
    private var activityReference: WeakReference<Activity>? = null
    @Volatile private var hostInitialized = false
    // Hold a profile-aware application context strongly; do not make a destroyed
    // Activity the global preference/network context.
    private var stableHostContext: Context? = null
    private var stableHostProfile: Int? = null

    private fun getContext(): Context? {
        appContext?.let { return it }
        val fallback = runCatching {
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val method = activityThreadClass.getMethod("currentApplication")
            method.invoke(null) as? Context
        }.getOrNull()
        if (fallback != null) {
            initialize(fallback)
            return fallback
        }
        return null
    }

    actual fun initialize(context: Any?) {
        val androidContext = context as? Context ?: return
        val applicationContext = if (androidContext is CloudStreamIdentityContext) {
            androidContext.baseContext.applicationContext
        } else androidContext.applicationContext
        val activity = androidContext as? Activity
        if (activity != null) {
            activityReference = WeakReference(activity)
            CommonActivity.setActivityInstance(activity)
        }
        if (appContext === applicationContext) return
        appContext = applicationContext
        hostInitialized = false
    }

    actual suspend fun provider(plugin: CloudStreamPluginItem): CloudStreamProvider? {
        if (!plugin.enabled || plugin.compatibility.runtimeKind != CloudStreamRuntimeKind.AndroidDex) return null
        return withContext(Dispatchers.IO) {
            var loadedNow = false
            val loadedPlugin = loadMutex.withLock {
                synchronized(loadedLock) {
                    val pluginId = plugin.metadata.id.value
                    val previous = loaded[pluginId]?.takeUnless { it.settingsOnly }.also { existing ->
                        if (existing == null) loaded.remove(pluginId)?.unload()
                    }
                    previous ?: run {
                        val hash = plugin.installedFileHash?.wireValue ?: plugin.metadata.fileHash?.wireValue
                        val prior = recentLoadFailures[pluginId]
                        if (prior != null && prior.version == plugin.installedVersion && prior.hash == hash &&
                            android.os.SystemClock.elapsedRealtime() - prior.at < 30_000L
                        ) {
                            Observability.event("cloudstream", "plugin-init-backoff", "WARN",
                                mapOf("pluginFingerprint" to pluginId.hashCode().toLong()), prior.kind)
                            throw CloudStreamProviderUnavailable(prior.kind)
                        }
                        try {
                            loadPlugin(plugin).also {
                                recentLoadFailures.remove(pluginId)
                                loaded[pluginId] = it
                                CloudStreamExtensionConfigBridge.notifyNativeSettingsChanged()
                                loadedNow = true
                            }
                        } catch (cancel: kotlinx.coroutines.CancellationException) {
                            throw cancel
                        } catch (failure: Throwable) {
                            if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
                            CloudStreamHostLinkage.report("load", failure)
                            recentLoadFailures[pluginId] = LoadFailure(plugin.installedVersion, hash,
                                android.os.SystemClock.elapsedRealtime(), (failure as? CloudStreamProviderUnavailable)?.reason
                                    ?: CloudStreamHostLinkage.classify(failure)?.reason ?: failure.javaClass.simpleName)
                            while (recentLoadFailures.size > 32) recentLoadFailures.remove(recentLoadFailures.keys.first())
                            throw failure
                        }
                    }
                }

            }
            if (loadedNow) {
                // Reconcile synchronous repository registrations immediately, then give
                // asynchronous bootstrap plugins a bounded background window to publish
                // RepositoryManager entries just like the real CloudStream host does.
                publishPluginLoaded(loadedPlugin)
                syncNativeRepositories()
                if (loadedPlugin.providers.isEmpty()) {
                    backgroundScope.launch {
                        repeat(NATIVE_REPOSITORY_SYNC_ATTEMPTS - 1) {
                            delay(NATIVE_REPOSITORY_SYNC_DELAY_MS)
                            if (!isCurrent(loadedPlugin)) return@launch
                            syncNativeRepositories()
                        }
                    }
                }
            }
            fun currentProvider(): CloudStreamProvider? {
                return synchronized(loadedLock) {
                    if (loaded[plugin.metadata.id.value] !== loadedPlugin)
                        throw CloudStreamProviderUnavailable("registry-changed")
                    loadedPlugin.provider
                }
            }
            currentProvider()?.let { return@withContext it }
            // Async registration is legitimate for native plugins; give an empty
            // registration a brief bounded window without retaining the load mutex.
            repeat(4) {
                delay(250L)
                currentProvider()?.let { return@withContext it }
            }
            Observability.event("cloudstream", "native-no-mainapi", "INFO",
                mapOf("pluginFingerprint" to plugin.metadata.id.value.hashCode().toLong()))
            null
        }
    }

    actual suspend fun openSettings(plugin: CloudStreamPluginItem): Result<Unit> = runCatching {
        val activity = activityReference?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
            ?: CommonActivity.activity?.takeUnless { it.isFinishing || it.isDestroyed }
            ?: error("The app activity is not available. Reopen Nuvio and try again.")
        CommonActivity.setActivityInstance(activity)
        val loadedPlugin = settingsPlugin(plugin, activity)
        val configurablePlugin = loadedPlugin.instance as? Plugin
            ?: error("This extension does not expose a settings screen")
        val openSettings = configurablePlugin.openSettings
            ?: error("This extension does not provide configurable settings")
        withContext(Dispatchers.Main.immediate) {
            CommonActivity.setActivityInstance(activity)
            check(!activity.isFinishing && !activity.isDestroyed) { "The settings Activity was closed; reopen settings." }
            val thread = Thread.currentThread()
            val previousLoader = thread.contextClassLoader
            val mainActivity = activity as? com.nuvio.app.MainActivity
            val previousUiLoader = mainActivity?.nativeExtensionUiClassLoader
            try {
                thread.contextClassLoader = configurablePlugin.javaClass.classLoader
                mainActivity?.nativeExtensionUiClassLoader = configurablePlugin.javaClass.classLoader
                // Keep Activity inflation compatible for nested/asynchronously opened dialogs too.
                try {
                    openSettings.invoke(activity)
                } catch (failure: Throwable) {
                    mainActivity?.nativeExtensionUiClassLoader = previousUiLoader
                    if (failure is kotlinx.coroutines.CancellationException || failure is VirtualMachineError || failure is ThreadDeath) throw failure
                    val reason = CloudStreamHostLinkage.classify(failure)?.reason ?: failure.javaClass.simpleName
                    throw IllegalStateException("Native settings failed: $reason", failure)
                }
            } finally {
                thread.contextClassLoader = previousLoader
            }
        }
        RuntimeDiagnostics.recordLog("CloudStream plugin-settings-opened id=${plugin.metadata.id.value}")
    }.onFailure { error ->
        if (error is kotlinx.coroutines.CancellationException || error is VirtualMachineError || error is ThreadDeath) throw error
        CloudStreamHostLinkage.report("settings", error)
        Observability.event("cloudstream", "settings-failure", "WARN", code = (error.cause ?: error).javaClass.simpleName)
        RuntimeDiagnostics.recordLog(
            "CloudStream plugin-settings-failure id=${plugin.metadata.id.value} error=${error.message?.take(180)}",
        )
        log.w(error) { "Could not open CloudStream native settings for ${plugin.metadata.internalName}; cause=${error.javaClass.name}" }
    }

    actual suspend fun registerNativeRepository(url: String, name: String, iconUrl: String?) {
        val normalized = url.trim()
        if (normalized.isBlank()) return
        val context = getContext() ?: return
        // Repository registration can happen before the first plugin load. In that path
        // CloudStreamApp.context has not yet been installed by prepareHostContext(), and
        // RepositoryManager.setKey() would silently become a no-op.
        if (CloudStreamApp.context == null) {
            prepareHostContext(context)
        }
        runCatching {
            prepareHostContext(context)
            RepositoryManager.addRepository(RepositoryData(iconUrl, name, normalized))
            RuntimeDiagnostics.updateCloudStreamNativeRepositories(RepositoryManager.getRepositories().size)
        }.onFailure { error ->
            if (error is kotlinx.coroutines.CancellationException) throw error
            Observability.event("cloudstream", "native-repository-register-failure", "WARN", code = error.javaClass.simpleName)
        }
    }

    actual suspend fun removeNativeRepository(url: String) {
        val context = getContext() ?: return
        val normalized = url.trim()
        if (normalized.isBlank()) return
        prepareHostContext(context)
        val repository = RepositoryManager.getRepositories().firstOrNull { it.url.trim() == normalized } ?: return
        RepositoryManager.removeRepository(context, repository)
        RuntimeDiagnostics.updateCloudStreamNativeRepositories(RepositoryManager.getRepositories().size)
    }

    private fun isCurrent(plugin: LoadedPlugin): Boolean =
        synchronized(loadedLock) { loaded[plugin.id] === plugin }

    private fun publishPluginLoaded(plugin: LoadedPlugin) {
        if (plugin.settingsOnly) return
        backgroundScope.launch(Dispatchers.Main.immediate) {
            if (isCurrent(plugin) && PluginManager.loadedOnlinePlugins) NativeHostEvents.afterPluginsLoadedEvent(false)
        }
    }

    private var repositorySyncJob: Job? = null
    private var repositorySyncPending = false
    @Synchronized
    private fun scheduleRepositorySync() {
        repositorySyncPending = true
        if (repositorySyncJob?.isActive == true) return
        val profile = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
        repositorySyncJob = backgroundScope.launch {
            while (true) {
                delay(100)
                val pending = synchronized(this@CloudStreamPlatformRuntime) {
                    if (!repositorySyncPending) {
                        repositorySyncJob = null
                        false
                    } else {
                        repositorySyncPending = false
                        true
                    }
                }
                if (!pending || profile != com.nuvio.app.features.profiles.ProfileRepository.activeProfileId) break
                syncNativeRepositories()
            }
        }
    }

    internal fun nativeRepositoryChanged() = scheduleRepositorySync()

    actual fun unload(pluginId: String) {
        synchronized(loadedLock) { recentLoadFailures.remove(pluginId); loaded.remove(pluginId) }?.unload()
    }

    internal data class PluginInspectionData(
        val hasNativeSettings: Boolean,
        val instance: BasePlugin,
        val providers: List<MainAPI>,
        val extractors: List<com.lagradost.cloudstream3.utils.ExtractorApi>,
    )

    internal fun currentAppContext(): Context? = getContext()?.let { if (sharedViewer()) CloudStreamIdentityContext(it) else it }
    private fun sharedViewer() = com.nuvio.app.features.library.spaceOwner(
        com.nuvio.app.features.profiles.ProfileRepository.activeProfileId,"CloudStream") != null

    internal fun unloadByFilePath(filePath: String) {
        val target = File(filePath).absolutePath
        val matchedIds = synchronized(loadedLock) {
            loaded.entries
                .filter { (_, lp) -> lp.path == target }
                .map { it.key }
        }
        matchedIds.forEach { unload(it) }
    }

    internal suspend fun inspectPluginDetails(
        plugin: CloudStreamPluginItem,
    ): PluginInspectionData {
        provider(plugin)
        val loadedPlugin = synchronized(loadedLock) { loaded[plugin.metadata.id.value] }
            ?: error("CloudStream extension could not be loaded")
        val hasNative = (loadedPlugin.instance as? Plugin)?.openSettings != null
        return PluginInspectionData(
            hasNativeSettings = hasNative,
            instance = loadedPlugin.instance,
            providers = loadedPlugin.providers,
            extractors = loadedPlugin.extractors,
        )
    }

    /** Settings use the extension's own instance/resources/preferences, even while disabled.
     * Disabled providers are removed from global registries and never exposed to source lookup. */
    private suspend fun settingsPlugin(item: CloudStreamPluginItem, activity: Activity): LoadedPlugin =
        withContext(Dispatchers.IO) {
            loadMutex.withLock {
                val existing = synchronized(loadedLock) { loaded[item.metadata.id.value] }
                if (existing != null && existing.settingsOnly == !item.enabled &&
                    (existing.boundActivity == null || existing.boundActivity.get() === activity)) return@withLock existing
                synchronized(loadedLock) { loaded.remove(item.metadata.id.value) }?.unload()
                val next = loadPlugin(item, settingsOnly = !item.enabled)
                synchronized(loadedLock) { loaded[item.metadata.id.value] = next }
                CloudStreamExtensionConfigBridge.notifyNativeSettingsChanged()
                next
            }
        }

    internal suspend fun reloadInstalledPlugin(context: Context, apiName: String): Boolean = runCatching {
        initialize(context)
        val state = CloudStreamRepository.uiState.value
        val profile = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
        val stack = loadFrames.get().orEmpty()
        val requester = stack.lastOrNull()
        if (requester?.settingsOnly == true || (requester != null && requester.profile != profile)) return@runCatching false
        val candidates = state.plugins.filter { it.isInstalled && it.verified && it.compatibility.isRunnable &&
            it.compatibility.runtimeKind == CloudStreamRuntimeKind.AndroidDex }.mapNotNull { item ->
            val path = CloudStreamPlatformStorage.packagePath(item.metadata.id.storageKey) ?: return@mapNotNull null
            CloudStreamDependencyResolution.Candidate(item.metadata.id.value, item.metadata.internalName,
                item.metadata.id.normalizedRepositoryUrl, File(path).absolutePath, item.metadata.packageUrl)
        }
        val selected = CloudStreamDependencyResolution.resolve(apiName, requester?.repository, candidates)
            ?: return@runCatching false
        val item = state.plugins.singleOrNull { it.metadata.id.value == selected.id } ?: return@runCatching false
        if (!item.enabled || state.providerRejection(selected.id) != null) return@runCatching false
        if (stack.any { it.id == selected.id } || stack.size >= MAX_DEPENDENCY_DEPTH) {
            Observability.event("cloudstream", "native-dependency-cycle-or-depth", "WARN")
            return@runCatching false
        }
        if (PluginManager.isReady(selected.path)) {
            requester?.loader?.addDependency(synchronized(loadedLock) { loaded[selected.id]?.instance?.javaClass?.classLoader })
            return@runCatching true
        }

        if (requester != null) {
            // A synchronous request on the same loader thread is already inside
            // loadMutex. Reenter the JVM registry monitor, not the coroutine mutex.
            // This makes the requested plugin truly available before loadSinglePlugin returns.
            val dependency = synchronized(loadedLock) {
                loaded[selected.id]?.takeUnless { it.settingsOnly }?.let { return@synchronized it }
                loaded.remove(selected.id)?.unload()
                val next = loadPlugin(item)
                if (profile != com.nuvio.app.features.profiles.ProfileRepository.activeProfileId) {
                    next.unload()
                    return@synchronized null
                }
                loaded[selected.id] = next
                CloudStreamExtensionConfigBridge.notifyNativeSettingsChanged()
                recentLoadFailures.remove(selected.id)
                next
            } ?: return@runCatching false
            requester.loader?.addDependency(dependency.instance.javaClass.classLoader)
            publishPluginLoaded(dependency)
            scheduleRepositorySync()
            return@runCatching PluginManager.isReady(selected.path)
        }
        // A different thread may have been launched by the plugin's load() and
        // the initializer may be awaiting it. Never block on the held mutex.
        if (PluginManager.currentlyLoading != null) {
            val epoch = nativeRegistryEpoch.get()
            val key = profile to selected.id
            val queued = synchronized(pendingDependencyLoads) {
                if (pendingDependencyLoads.size >= 32) false else pendingDependencyLoads.add(key)
            }
            if (queued) backgroundScope.launch {
                try {
                    val current = CloudStreamRepository.uiState.value
                    val target = current.plugins.singleOrNull { it.metadata.id.value == selected.id }
                    if (epoch == nativeRegistryEpoch.get() &&
                        profile == com.nuvio.app.features.profiles.ProfileRepository.activeProfileId &&
                        target != null && current.providerRejection(selected.id) == null) provider(target)
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (failure: Throwable) {
                    if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
                    CloudStreamHostLinkage.report("dependency-load", failure)
                } finally {
                    if (epoch == nativeRegistryEpoch.get()) synchronized(pendingDependencyLoads) { pendingDependencyLoads.remove(key) }
                }
            }
            return@runCatching false // queued is not equivalent to successfully registered
        }
        provider(item)
        PluginManager.isReady(selected.path)
    }.onFailure {
        if (it is kotlinx.coroutines.CancellationException || it is VirtualMachineError || it is ThreadDeath) throw it
        CloudStreamHostLinkage.report("dependency-load", it)
        log.w(it) { "CloudStream requested plugin reload failed" }
    }.getOrDefault(false)

    internal suspend fun hasNativeSettings(item: CloudStreamPluginItem): Boolean = withContext(Dispatchers.IO) {
        if (!item.isInstalled || !item.verified || !item.compatibility.isRunnable ||
            item.compatibility.runtimeKind != CloudStreamRuntimeKind.AndroidDex) return@withContext false
        // A list row may be composed for dozens of plugins. Never execute their
        // load() methods merely to decide whether to display a settings affordance.
        if (synchronized(loadedLock) { (loaded[item.metadata.id.value]?.instance as? Plugin)?.openSettings != null }) return@withContext true
        // The setter reference is a capability hint, not evidence a callback
        // actually registered; openSettings revalidates after explicit user action.
        CloudStreamDexSettingsIndex.forPlugin(item).referencesSettingsSetter
    }

    actual fun completeInitialLoad() {
        PluginManager.markInitialLoadFinished()
        backgroundScope.launch(Dispatchers.Main.immediate) {
            if (PluginManager.loadedOnlinePlugins) {
                NativeHostEvents.mainPluginsLoadedEvent(PluginManager.plugins.isNotEmpty())
                NativeHostEvents.afterPluginsLoadedEvent(false)
            }
        }
    }

    actual fun clear() {
        nativeRegistryEpoch.incrementAndGet()
        synchronized(pendingDependencyLoads) { pendingDependencyLoads.clear() }
        CloudStreamExtractedLinkStore.clear()
        val plugins = synchronized(loadedLock) {
            loaded.values.toList().also {
                loaded.clear()
                recentLoadFailures.clear()
            }
        }
        plugins.forEach(LoadedPlugin::unload)
        // The shared CloudStream HTTP client belongs to the host process, not the plugin registry.
        // Clearing/unloading plugins must not force the next provider load to recreate it.
        synchronized(this) {
            repositorySyncJob?.cancel()
            repositorySyncJob = null
            repositorySyncPending = false
            stableHostContext = null
            stableHostProfile = null
        }
        PluginManager.clear()
    }

    private fun loadPlugin(item: CloudStreamPluginItem, settingsOnly: Boolean = false): LoadedPlugin {
        val profile = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
        val stack = loadFrames.get() ?: mutableListOf<LoadFrame>().also(loadFrames::set)
        check(stack.size < MAX_DEPENDENCY_DEPTH && stack.none { it.id == item.metadata.id.value }) {
            "Native extension dependency cycle"
        }
        val previous = PluginManager.currentlyLoading
        stack += LoadFrame(item.metadata.id.value, item.metadata.id.normalizedRepositoryUrl, profile, settingsOnly)
        PluginManager.currentlyLoading = item.metadata.internalName
        try {
            val next = loadPluginBody(item, settingsOnly)
            if (profile != com.nuvio.app.features.profiles.ProfileRepository.activeProfileId) {
                next.unload()
                throw CloudStreamProviderUnavailable("profile-changed")
            }
            if (!settingsOnly) PluginManager.markReady(next.path)
            return next
        } catch (failure: Throwable) {
            NativeExtensionOwnership.retire(stack.lastOrNull()?.loader)
            throw failure
        } finally {
            stack.removeAt(stack.lastIndex)
            if (stack.isEmpty()) loadFrames.remove()
            PluginManager.currentlyLoading = previous
        }
    }

    private fun loadPluginBody(item: CloudStreamPluginItem, settingsOnly: Boolean): LoadedPlugin {
        val context = requireNotNull(getContext()) { "CloudStream Android runtime is not initialized" }
        prepareHostContext(context)
        val filePath = requireNotNull(CloudStreamPlatformStorage.packagePath(item.metadata.id.storageKey)) {
            "Installed CloudStream package is missing"
        }
        val file = File(filePath)
        Observability.event("cloudstream", "package-validation", "DEBUG", mapOf("bytes" to file.length(), "version" to (item.installedVersion ?: -1).toLong(), "pluginFingerprint" to item.metadata.id.value.hashCode().toLong()))
        require(file.isFile) { "Installed CloudStream package is missing" }
        item.metadata.fileSize?.let { expectedSize ->
            if (file.length() != expectedSize) {
                log.w {
                    "Installed CloudStream package metadata size mismatch id=${item.metadata.id.value} " +
                        "expected=$expectedSize actual=${file.length()}"
                }
            }
        }
        (item.installedFileHash ?: item.metadata.fileHash)?.let { expectedHash ->
            require(RepositoryManager.sha256(file).equals(expectedHash.wireValue, ignoreCase = true)) {
                "Installed CloudStream package SHA-256 no longer matches metadata"
            }
        }
        require(file.setReadOnly() || !file.canWrite()) { "CloudStream package could not be made read-only" }

        var hasBundledResources = false
        val manifest = ZipFile(file).use { archive ->
            hasBundledResources = archive.getEntry("resources.arsc") != null
            val entry = archive.getEntry("manifest.json")
                ?: throw CloudStreamProviderUnavailable("package-manifest-missing")
            require(entry.size in 1L..65_536L) { "Native extension manifest exceeds its size limit" }
            val bytes = ByteArray(entry.size.toInt())
            archive.getInputStream(entry).use { input ->
                var offset = 0
                while (offset < bytes.size) {
                    val n = input.read(bytes, offset, bytes.size - offset)
                    check(n > 0) { "Truncated native extension manifest" }
                    offset += n
                }
                check(input.read() == -1) { "Native extension manifest exceeds its declared size" }
            }
            json.decodeFromString<CloudStreamCs3Manifest>(bytes.toString(Charsets.UTF_8))
        }
        val pluginClassName = manifest.pluginClassName?.takeIf(String::isNotBlank)
            ?: throw CloudStreamProviderUnavailable("package-entrypoint-missing")
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        val loader = NativeExtensionClassLoader(file.absolutePath, nativeLibDir, context.applicationContext.classLoader)
        loadFrames.get()?.lastOrNull()?.loader = loader
        NativeExtensionOwnership.register(loader, settingsOnly)
        // StreamBoost registers a delayed Fragment callback during initialization.
        // Catching exceptions around the settings dialog alone cannot guard it.
        if (pluginClassName.startsWith("com.streamboost.", ignoreCase = true)) {
            // Probe without static initialization. A plugin with no player hook
            // can still expose a catalogue or native settings under this namespace.
            val needsPlayer = try {
                Class.forName("com.streamboost.PlayerHook", false, loader)
                true
            } catch (_: ClassNotFoundException) {
                false
            } catch (_: LinkageError) {
                // Linking the hook itself can require the missing host player.
                true
            }
            if (needsPlayer && runCatching {
                    Class.forName("com.lagradost.cloudstream3.ui.player.GeneratorPlayer", false, loader)
                }.isFailure) {
                Observability.event("cloudstream", "native-host-incompatible", "WARN",
                    mapOf("pluginFingerprint" to item.metadata.id.value.hashCode().toLong()), code = "missing-generator-player")
                throw CloudStreamProviderUnavailable("missing-generator-player")
            }
        }
        Observability.event("cloudstream", "class-load-start", "DEBUG", mapOf("pluginFingerprint" to item.metadata.id.value.hashCode().toLong()))
        val pluginClass = loader.loadClass(pluginClassName)
        Observability.event("cloudstream", "class-load-success", "DEBUG", mapOf("pluginFingerprint" to item.metadata.id.value.hashCode().toLong()))
        require(BasePlugin::class.java.isAssignableFrom(pluginClass)) {
            "CloudStream entry point does not extend BasePlugin"
        }

        @Suppress("UNCHECKED_CAST")
        val instance = (pluginClass as Class<out BasePlugin>).getDeclaredConstructor().newInstance()
        instance.filename = file.absolutePath
        val identityContext = CloudStreamIdentityContext(context)
        val liveActivity = activityReference?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
            ?: CommonActivity.activity?.takeUnless { it.isFinishing || it.isDestroyed }
        val pluginHostContext: Context = if (sharedViewer()) identityContext else liveActivity ?: identityContext
        applyHostCompatibilityDefaults(pluginClassName)
        if (manifest.requiresResources || hasBundledResources) {
            runCatching { instance.attachResources(pluginHostContext, file) }
                .getOrElse { err -> throw IllegalStateException("Native extension resources could not be loaded: ${item.metadata.internalName}", err) }
        }

        val pluginData = PluginData(
            internalName = item.metadata.internalName,
            url = item.metadata.packageUrl,
            isOnline = true,
            filePath = file.absolutePath,
            version = manifest.version ?: item.metadata.version,
        )
        // The real CloudStream host registers the plugin before invoking load(). Some
        // extensions inspect PluginManager during load(), so keep that lifecycle ordering.
        PluginManager.register(pluginData, instance)
        try {
            log.i { "[CS-DYN] plugin-load-start id=" + item.metadata.id.value }
            RuntimeDiagnostics.recordLog("CloudStream plugin-load-start id=" + item.metadata.id.value)
            val thread = Thread.currentThread()
            val previousLoader = thread.contextClassLoader
            try {
                thread.contextClassLoader = loader
                if (instance is Plugin) instance.load(pluginHostContext) else instance.load()
            } finally {
                thread.contextClassLoader = previousLoader
            }
            val providers = APIHolder.allProviders
                .filter { it.sourcePlugin == file.absolutePath }
                .distinct()
            RuntimeDiagnostics.recordLog(
                "cs-provider-register plugin=" + item.metadata.id.value + " count=" + providers.size,
            )
            // CloudStream plugins are allowed to be repository/bootstrap plugins with no MainAPI.
            // Some real plugins (for example MegaRepo) perform their work from an async coroutine
            // launched by load(). The upstream CloudStream host considers load() successful here;
            // rejecting zero providers would incorrectly break those plugins in Mew.
            RuntimeDiagnostics.recordLog(
                "CloudStream plugin-load-success id=" + item.metadata.id.value + " providers=" + providers.size,
            )
            val registeredExtractors = extractorApis
                .filter { it.sourcePlugin == file.absolutePath }
                .distinct()
            Observability.event("cloudstream", "plugin-registration", metrics = mapOf("providers" to providers.size.toLong(), "extractors" to registeredExtractors.size.toLong(), "version" to (item.installedVersion ?: -1).toLong(), "pluginFingerprint" to item.metadata.id.value.hashCode().toLong()))
            log.i {
                "Loaded ${item.metadata.internalName}: ${providers.size} provider(s), " +
                    "${registeredExtractors.size} extractor(s)"
            }
            if (settingsOnly) {
                APIHolder.allProviders.removeAll(providers.toSet())
                providers.forEach(APIHolder::removePluginMapping)
                extractorApis.removeAll(registeredExtractors.toSet())
                VideoClickActionHolder.removeOwnedBy(file.absolutePath)
            }
            return LoadedPlugin(
                settingsOnly = settingsOnly,
                id = item.metadata.id.value,
                path = file.absolutePath,
                boundActivity = liveActivity?.let(::WeakReference),
                instance = instance,
                providers = providers,
                extractors = registeredExtractors,
            ).also { plugin ->
                if (!settingsOnly) plugin.provider
            }
        } catch (error: Throwable) {
            Observability.event("cloudstream", "plugin-initialization-failure", "ERROR", code = error.javaClass.simpleName)
            RuntimeDiagnostics.recordLog(
                "CloudStream plugin-load-failure id=" + item.metadata.id.value + " error=" + error.message,
            )
            log.e(error) { "Failed to load ${item.metadata.internalName}" }
            if (error !is VirtualMachineError && error !is ThreadDeath) {
                runCatching { instance.beforeUnload() }
            }
            APIHolder.allProviders.filter { it.sourcePlugin == file.absolutePath }.forEach { api ->
                APIHolder.allProviders.remove(api)
                APIHolder.removePluginMapping(api)
            }
            extractorApis.withLock { extractorApis.removeAll { it.sourcePlugin == file.absolutePath } }
            VideoClickActionHolder.removeOwnedBy(file.absolutePath)
            NativeHostEvents.removePluginObservers(loader)
            PluginManager.unregister(file.absolutePath)
            throw error
        }
    }

    @Synchronized
    private fun prepareHostContext(context: Context) {
        activityReference?.get()?.let(CommonActivity::setActivityInstance)
        val profile = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
        val stable = stableHostContext?.takeIf { stableHostProfile == profile }
            ?: (if (sharedViewer()) CloudStreamIdentityContext(context.applicationContext) else context.applicationContext).also {
                stableHostContext = it
                stableHostProfile = profile
            }
        CloudStreamApp.context = stable
        setContext(WeakReference(stable))

        if (hostInitialized) return

        // CloudStream normally initializes NiceHttp from its Application lifecycle.
        // Mew does not run that Application, so initialize the shared client explicitly
        // before any third-party extension can call app.get().
        app.initClient(context)
        // Mew invokes MainAPI directly rather than through CloudStream's APIRepository.
        // That removes the upstream 120s provider execution guard, so the shared NiceHttp
        // client must not inherit a shorter runtime default from the embedded CloudStream AAR.
        app.defaultTimeOut = DEFAULT_HTTP_TIMEOUT_SECONDS
        hostInitialized = true
        RuntimeDiagnostics.recordLog(
            "CloudStream HTTP client initialized defaultTimeoutSeconds=${app.defaultTimeOut}",
        )

    }

    /**
     * CloudStream's RepositoryManager persists repositories registered by extensions, but the
     * upstream API does not expose a repository-added callback. Read that native registry after
     * plugin loading and reconcile only repositories Mew does not already own.
     */
    private suspend fun syncNativeRepositories() {
        val nativeRepositories = RepositoryManager.getRepositories()
            .map { it.url.trim() }.filter(String::isNotBlank).distinct()
        RuntimeDiagnostics.updateCloudStreamNativeRepositories(nativeRepositories.size)
        RuntimeDiagnostics.recordLog("CloudStream native-repository-registry-count count=${nativeRepositories.size}")
        log.d { "[CS-DYN] native repository registry count=${nativeRepositories.size}" }

        val knownUrls = CloudStreamRepository.uiState.value.repositories
            .asSequence()
            .map { it.manifest.sourceUrl.trim() }
            .filter(String::isNotBlank)
            .toHashSet()

        nativeRepositories
            .asSequence()
            .filter { it !in knownUrls }
            .distinct()
            .forEach { url -> importDynamicRepository(url) }
    }

    private suspend fun importDynamicRepository(url: String) {
        val normalized = url.trim()
        if (normalized.isBlank()) return

        log.i { "[CS-DYN] repository-import-start url=$normalized" }
        RuntimeDiagnostics.recordLog("CloudStream repository-import-start url=" + normalized)
        val result = runCatching { CloudStreamRepository.addRepository(normalized) }
            .getOrElse { error ->
                log.w(error) {
                    "[CS-DYN] repository-import-failed url=$normalized error=" + error.message
                }
                return
            }

        when (result) {
            is AddCloudStreamRepositoryResult.Success -> {
                log.i { "[CS-DYN] repository-import-success url=$normalized" }
                RuntimeDiagnostics.recordLog("CloudStream repository-import-success url=" + normalized)
            }
            is AddCloudStreamRepositoryResult.Error -> {
                log.w {
                    "[CS-DYN] repository-import-failed url=$normalized error=" + result.message
                }
                RuntimeDiagnostics.recordLog(
                    "CloudStream repository-import-failed url=" + normalized + " error=" + result.message,
                )
            }
        }
        log.i {
            "[CS-DYN] repository-state-count count=" +
                CloudStreamRepository.uiState.value.repositories.size
        }
    }

    /**
     * CineStream's optional Simkl catalogue eagerly constructs CloudStream account-sync APIs.
     * Those APIs are application services rather than extension APIs and are intentionally not
     * embedded in Nuvio. The catalogue does not participate in CineStream's source extraction;
     * disabling it lets the primary CineStream/TMDB catalogues and every built-in link provider
     * load exactly as configured by the extension.
     */
    private fun applyHostCompatibilityDefaults(pluginClassName: String) {
        val ctx = getContext() ?: return
        if (pluginClassName == CINESTREAM_PLUGIN_CLASS) {
            val preferences = (stableHostContext ?: ctx).getSharedPreferences(
                com.lagradost.cloudstream3.utils.PREFERENCES_NAME,
                Context.MODE_PRIVATE,
            )
            if (!preferences.contains(CINESTREAM_SIMKL_PROVIDER_KEY)) {
                CloudStreamApp.setKey(CINESTREAM_SIMKL_PROVIDER_KEY, false)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun BasePlugin.attachResources(context: Context, file: File) {
        val plugin = this as? Plugin ?: return
        val assets = AssetManager::class.java.getDeclaredConstructor().newInstance()
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val publicResources = runCatching {
                val provider = android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use {
                    android.content.res.loader.ResourcesProvider.loadFromApk(it)
                }
                val loader = android.content.res.loader.ResourcesLoader().apply { addProvider(provider) }
                Resources(assets, context.resources.displayMetrics, context.resources.configuration).apply { addLoaders(loader) }
            }.getOrNull()
            if (publicResources != null) {
                plugin.resources = publicResources
                Observability.event("cloudstream", "native-resources-attached", code = "resources-loader")
                return
            }
        }
        val cookie = AssetManager::class.java.getMethod("addAssetPath", String::class.java)
            .invoke(assets, file.absolutePath) as Int
        check(cookie != 0) { "Android rejected native extension resources" }
        plugin.resources = Resources(
            assets,
            context.resources.displayMetrics,
            context.resources.configuration,
        )
        Observability.event("cloudstream", "native-resources-attached", code = "legacy-assets")
    }

    private const val DEFAULT_HTTP_TIMEOUT_SECONDS = 60L
    private const val NATIVE_REPOSITORY_SYNC_ATTEMPTS = 16
    private const val NATIVE_REPOSITORY_SYNC_DELAY_MS = 500L

    private const val CINESTREAM_PLUGIN_CLASS = "com.megix.CineStream"
    private const val CINESTREAM_SIMKL_PROVIDER_KEY = "ProviderSimkl"

    private data class LoadedPlugin(
        val settingsOnly: Boolean = false,
        val id: String,
        val path: String,
        val boundActivity: WeakReference<Activity>? = null,
        val instance: BasePlugin,
        val providers: List<MainAPI>,
        val extractors: List<com.lagradost.cloudstream3.utils.ExtractorApi>,
    ) {
        private val initializedProviders = mutableSetOf<MainAPI>()
        private val initFailures = mutableMapOf<MainAPI, Long>()
        private var adapterProviders: List<MainAPI> = emptyList()
        private var adapter: CloudStreamProvider? = null

        // Bootstrap extensions can register APIs after load() returns. Re-read by
        // sourcePlugin instead of permanently caching the initial empty list.
        val provider: CloudStreamProvider?
            @Synchronized get() {
                if (settingsOnly) return null
                val retired = APIHolder.allProviders.filter { it.sourcePlugin == path && NativeExtensionOwnership.isRetired(it.javaClass.classLoader) }
                retired.forEach { APIHolder.allProviders.remove(it); APIHolder.removePluginMapping(it) }
                val registered = APIHolder.allProviders.filter { it.sourcePlugin == path && !NativeExtensionOwnership.isRetired(it.javaClass.classLoader) }.distinct()
                val now = android.os.SystemClock.elapsedRealtime()
                initializedProviders.retainAll(registered.toSet())
                initFailures.keys.retainAll(registered.toSet())
                registered.forEach { api ->
                    if (api !in initializedProviders && (initFailures[api]?.let { now - it >= 30_000L } != false)) {
                        try {
                            api.init()
                            initializedProviders.add(api)
                            initFailures.remove(api)
                        } catch (error: Throwable) {
                            if (error is VirtualMachineError || error is ThreadDeath ||
                                error is kotlinx.coroutines.CancellationException) throw error
                            initFailures[api] = now
                            CloudStreamHostLinkage.report("provider-init", error)
                            Observability.event("cloudstream", "native-api-init-failed", "WARN",
                                mapOf("pluginFingerprint" to id.hashCode().toLong(),
                                    "apiFingerprint" to api.javaClass.name.hashCode().toLong()), error.javaClass.simpleName)
                        }
                    }
                }
                val current = registered.filter { it in initializedProviders }
                if (current != adapterProviders) {
                    adapterProviders = current
                    adapter = current.takeIf { it.isNotEmpty() }?.let { AndroidDexCloudStreamProvider(id, it) }
                }
                return adapter
            }

        fun unload() {
            val loader = instance.javaClass.classLoader
            NativeExtensionOwnership.retire(loader)
            Observability.event("cloudstream", "native-unload", metrics = mapOf("providers" to providers.size.toLong(), "extractors" to extractors.size.toLong()))
            CloudStreamExtractedLinkStore.clearOwner(id)
            com.nuvio.app.features.player.ProviderPlaybackTransport.clearOwner(id)
            runCatching { instance.beforeUnload() }
            APIHolder.allProviders.filter { it.sourcePlugin == path }.forEach { api ->
                APIHolder.allProviders.remove(api)
                APIHolder.removePluginMapping(api)
            }
            extractorApis.withLock { extractorApis.removeAll { it.sourcePlugin == path } }
            VideoClickActionHolder.removeOwnedBy(path)
            NativeHostEvents.removePluginObservers(instance.javaClass.classLoader)
            PluginManager.unregister(path)
            CloudStreamExtensionConfigBridge.notifyNativeSettingsChanged()
            (CommonActivity.activity as? com.nuvio.app.MainActivity)?.let { activity ->
                activity.runOnUiThread {
                    if (activity.nativeExtensionUiClassLoader === loader) activity.nativeExtensionUiClassLoader = null
                    // Only remove fragments belonging to the unloaded extension; never
                    // remove a host fragment or another plugin's UI.
                    if (!activity.isDestroyed) {
                        val manager = activity.supportFragmentManager
                        val owned = manager.fragments.filter { it.javaClass.classLoader === loader }
                        if (owned.isNotEmpty()) runCatching {
                            val tx = manager.beginTransaction()
                            owned.forEach { tx.remove(it) }
                            tx.commitAllowingStateLoss()
                        }
                    }
                }
            }
        }
    }
}

private class CloudStreamIdentityContext(base: Context) : ContextWrapper(base) {
    private val viewer = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
    private val scoped = com.nuvio.app.features.library.spaceOwner(viewer,"CloudStream") != null
    override fun getSharedPreferences(name: String?, mode: Int): android.content.SharedPreferences =
        super.getSharedPreferences(if (scoped && name?.startsWith("nuvio_cloudstream_ext_overrides") != true) "cs_viewer_${viewer}_$name" else name,mode)
    override fun getPackageName(): String = CLOUDSTREAM_PACKAGE_NAME
    override fun getApplicationContext(): Context = this

    companion object {
        private const val CLOUDSTREAM_PACKAGE_NAME = "com.lagradost.cloudstream3"
    }
}

private class AndroidDexCloudStreamProvider(
    override val id: String,
    private val providers: List<MainAPI>,
) : CloudStreamProvider {
    private val log = Logger.withTag("CloudStreamProvider")

    override suspend fun getMainPage(
        page: Int,
    ): List<Pair<String, List<CloudStreamSearchItem>>> = withContext(Dispatchers.IO) {
        val activeList = CloudStreamExtensionConfigStore.activeProviders(id, providers)
        if (activeList.isEmpty()) return@withContext emptyList()
        val eligibleProviders = activeList
            .filter { api ->
                api.hasMainPage || api.mainPage.any { it.name.isNotBlank() || it.data.isNotBlank() }
            }
            .ifEmpty { activeList }
        // Multi-API packages like StreamPlay register sibling variants (StreamPlayLite,
        // StreamPlayTorrent) with identical mainPage definitions. Deduplicate identical
        // (name, data) catalogue endpoints across sibling APIs and bound per-API initial
        // home rows so Home loads quickly without timing out.
        val seenEndpoints = HashSet<String>()
        val apiPlans = eligibleProviders.mapNotNull { api ->
            val rawRequests = api.mainPage
                .filter { it.name.isNotBlank() || it.data.isNotBlank() }
                .ifEmpty {
                    if (api.hasMainPage) {
                        listOf(com.lagradost.cloudstream3.MainPageData(api.name, api.mainUrl, false))
                    } else {
                        emptyList()
                    }
                }
            val deduped = rawRequests.filter { req ->
                val key = "${req.name.trim().lowercase()}::${req.data.trim()}"
                req.data.isBlank() || seenEndpoints.add(key)
            }.take(if (eligibleProviders.size > 1 && page <= 1) 12 else 24)
            if (deduped.isEmpty()) null else (api to deduped)
        }
        val requestGate = Semaphore(6)
        var lastError: Throwable? = null
        val orderedBuckets = arrayOfNulls<List<Pair<String, List<CloudStreamSearchItem>>>>(apiPlans.size)

        coroutineScope {
            apiPlans.mapIndexed { planIndex, (api, requests) ->
                async {
                    val apiSections = Collections.synchronizedList(
                        mutableListOf<Pair<String, List<CloudStreamSearchItem>>>(),
                    )
                    suspend fun loadRequest(data: com.lagradost.cloudstream3.MainPageData) {
                        requestGate.withPermit {
                            runCatching {
                                withTimeout(stageTimeout(api.getMainPageTimeoutMs, DEFAULT_MAIN_PAGE_SECTION_TIMEOUT_MS)) {
                                    api.getMainPage(
                                        page.coerceAtLeast(1),
                                        MainPageRequest(data.name, data.data, data.horizontalImages),
                                    )
                                }
                            }.onSuccess { response ->
                                response?.items.orEmpty().forEach { section ->
                                    val title = if (apiPlans.size > 1) "${api.name} · ${section.name}" else section.name
                                    val items = section.list.map { it.toNuvioSearchItem(api) }
                                    if (items.isNotEmpty()) {
                                        apiSections += title to items
                                    }
                                }
                            }.onFailure { error ->
                                currentCoroutineContext().ensureActive()
                                if (error is VirtualMachineError || error is ThreadDeath) throw error
                                Observability.event("cloudstream", "native-mainpage-failed", "WARN",
                                    mapOf("pluginFingerprint" to id.hashCode().toLong(), "apiFingerprint" to api.javaClass.name.hashCode().toLong()), error.javaClass.simpleName)
                                synchronized(orderedBuckets) { lastError = error }
                                log.w(error) { "CloudStream main page failed api=${api.name} section=${data.name}" }
                            }
                        }
                    }

                    if (api.sequentialMainPage) {
                        requests.forEachIndexed { index, data ->
                            if (index > 0 && api.sequentialMainPageDelay > 0) {
                                delay(api.sequentialMainPageDelay)
                            }
                            loadRequest(data)
                        }
                    } else {
                        requests.map { data -> async { loadRequest(data) } }.awaitAll()
                    }
                    orderedBuckets[planIndex] = synchronized(apiSections) { apiSections.toList() }
                }
            }.awaitAll()
        }

        val merged = orderedBuckets.filterNotNull().flatten()
        if (merged.isEmpty()) throw lastError ?: return@withContext emptyList()
        merged
    }

    override suspend fun search(query: String): List<CloudStreamSearchItem> = withContext(Dispatchers.IO) {
        val activeList = CloudStreamExtensionConfigStore.activeProviders(id, providers)
        if (activeList.isEmpty()) return@withContext emptyList()
        val apiGate = Semaphore(CLOUDSTREAM_API_CONCURRENCY)
        var lastError: Throwable? = null
        val sanitizedQuery = query.replace('&', ' ').replace('#', ' ').replace(Regex("\\s+"), " ").trim()
        val orderedResults = arrayOfNulls<List<CloudStreamSearchItem>>(activeList.size)

        coroutineScope {
            activeList.mapIndexed { index, api ->
                async {
                    apiGate.withPermit {
                        val effectiveQuery = query.trim()
                        runCatching {
                            withTimeout(stageTimeout(api.searchTimeoutMs, DEFAULT_DISCOVERY_TIMEOUT_MS)) {
                                val results = try {
                                    api.search(effectiveQuery, 1)?.items.orEmpty()
                                } catch (missing: NotImplementedError) {
                                    if (!api.hasQuickSearch) throw missing
                                    emptyList()
                                }
                                when {
                                    results.isNotEmpty() -> results
                                    api.hasQuickSearch -> api.quickSearch(effectiveQuery).orEmpty()
                                    sanitizedQuery.isNotBlank() && sanitizedQuery != effectiveQuery ->
                                        api.search(sanitizedQuery, 1)?.items.orEmpty()
                                    else -> results
                                }
                            }
                        }.onSuccess { items ->
                            log.d {
                                "CloudStream search api=${api.name} query=$effectiveQuery returned=${items.size} " +
                                    "sample=${items.take(3).joinToString { it.name }}"
                            }
                            val mappedItems = items.map { it.toNuvioSearchItem(api) }
                            orderedResults[index] = mappedItems
                        }.onFailure { error ->
                            currentCoroutineContext().ensureActive()
                            if (error is VirtualMachineError || error is ThreadDeath) throw error
                            Observability.event("cloudstream", "native-search-failed", "WARN",
                                mapOf("pluginFingerprint" to id.hashCode().toLong(), "apiFingerprint" to api.javaClass.name.hashCode().toLong()), error.javaClass.simpleName)
                            synchronized(orderedResults) { lastError = error }
                            log.w(error) { "CloudStream search failed api=${api.name}" }
                        }
                    }
                }
            }.awaitAll()
        }

        val merged = orderedResults.filterNotNull().flatten().distinctBy { it.data }
        if (merged.isEmpty()) throw lastError ?: return@withContext emptyList()
        merged
    }
    override suspend fun loadByExternalId(externalId: String): CloudStreamLoadItem? = withContext(Dispatchers.IO) {
        val syncName = when {
            externalId.matches(IMDB_ID_REGEX) -> SyncIdName.Imdb
            else -> return@withContext null
        }
        CloudStreamExtensionConfigStore.activeProviders(id, providers).firstNotNullOfOrNull { api ->
            if (syncName !in api.supportedSyncNames) return@firstNotNullOfOrNull null
            runCatching {
                val url = withTimeout(stageTimeout(api.loadTimeoutMs, DEFAULT_LOAD_TIMEOUT_MS)) {
                    api.getLoadUrl(syncName, externalId)
                }?.takeIf(String::isNotBlank) ?: return@runCatching null
                withTimeout(stageTimeout(api.loadTimeoutMs, DEFAULT_LOAD_TIMEOUT_MS)) {
                    api.load(url)
                }?.toNuvioLoadItem(api)
            }.onFailure { error ->
                currentCoroutineContext().ensureActive()
                if (error is VirtualMachineError || error is ThreadDeath) throw error
                Observability.event("cloudstream", "native-external-id-failed", "WARN",
                    mapOf("pluginFingerprint" to id.hashCode().toLong(), "apiFingerprint" to api.javaClass.name.hashCode().toLong()), error.javaClass.simpleName)
                log.w(error) { "CloudStream external-id load failed api=${api.name} id=$externalId" }
            }.getOrNull()
        }
    }

    override suspend fun load(data: String): CloudStreamLoadItem = withContext(Dispatchers.IO) {
        val route = decodeAndroidDexRoute(data)
        val api = findProvider(route.providerClassName)
        val effectiveTimeoutMs = loadStageTimeout(api.loadTimeoutMs)
        RuntimeDiagnostics.recordLog(
            "cs-load-timeout-config provider=${api.name} hintMs=${api.loadTimeoutMs} effectiveMs=$effectiveTimeoutMs",
        )
        val raw = route.data
        val fixed = if (raw.startsWith("/") || (raw.contains('/') &&
            !raw.contains("://") && !raw.trimStart().startsWith("{") && !raw.trimStart().startsWith("["))) {
            api.fixUrl(raw)
        } else raw
        val response = try {
            withTimeout(effectiveTimeoutMs) {
                var primaryFailure: Throwable? = null
                val primary = try {
                    api.load(raw)
                } catch (error: Throwable) {
                    if (error is kotlinx.coroutines.CancellationException || error is VirtualMachineError ||
                        error is ThreadDeath || fixed == raw) throw error
                    primaryFailure = error
                    null
                }
                primary ?: if (fixed != raw) {
                    Observability.event("cloudstream", "detail-relative-route-fallback", "DEBUG",
                        mapOf("pluginFingerprint" to id.hashCode().toLong()), primaryFailure?.javaClass?.simpleName)
                    api.load(fixed) ?: primaryFailure?.let { throw it }
                } else null
            } ?: error("CloudStream provider returned no details")
        } catch (error: Throwable) {
            currentCoroutineContext().ensureActive()
            if (error is VirtualMachineError || error is ThreadDeath) throw error
            Observability.event("cloudstream", "native-detail-failed", "WARN",
                mapOf("pluginFingerprint" to id.hashCode().toLong(), "apiFingerprint" to api.javaClass.name.hashCode().toLong(),
                    "routeLength" to raw.length.toLong()), error.javaClass.simpleName)
            throw error
        }
        currentCoroutineContext().ensureActive()
        response.toNuvioLoadItem(api)
    }

    override suspend fun loadLinks(data: String): List<CloudStreamPlaybackSource> = withContext(Dispatchers.IO) {
        val variants = decodeLanguageVariants(data)
        if (variants == null) return@withContext loadSingleRoute(data)
        val sources = mutableListOf<CloudStreamPlaybackSource>()
        var lastFailure: Exception? = null
        for ((variant, route) in variants) {
            val previous = sources.toList()
            fun tagged(items: List<CloudStreamPlaybackSource>) =
                items.map { it.copy(name = it.name + " · " + variant) }
            try {
                sources += tagged(loadSingleRoute(route) { partial ->
                    CloudStreamLiveLinkHub.publish(id, data, previous + tagged(partial), false)
                })
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                lastFailure = failure
            }
        }
        if (sources.isEmpty()) lastFailure?.let { throw it }
        if (sources.isNotEmpty()) CloudStreamLiveLinkHub.publish(id, data, sources.toList(), true)
        sources
    }

    private suspend fun loadSingleRoute(
        data: String,
        onPartial: ((List<CloudStreamPlaybackSource>) -> Unit)? = null,
    ): List<CloudStreamPlaybackSource> = withContext(Dispatchers.IO) {
        val route = decodeAndroidDexRoute(data)
        require(route.data.isNotEmpty() && route.data != "[]" && route.data != "about:blank") {
            "CloudStream provider supplied invalid playback data"
        }
        val api = findProvider(route.providerClassName)
        val callbackLock = Any()
        val routeJob = currentCoroutineContext()[Job]
        val extractionProfile = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
        val settings = PlayerSettingsRepository.uiState.value
        val subtitles = CloudStreamSubtitleAccumulator(resolvePreferredSubtitleLanguageTargets(
            settings.preferredSubtitleLanguage, settings.secondaryPreferredSubtitleLanguage,
            DeviceLanguagePreferences.preferredLanguageCodes(),
        ))
        val links = linkedMapOf<List<Any?>, CloudStreamPlaybackSource>()
        var lastPublishedAt = Long.MIN_VALUE
        var rejectedLinks = 0L
        var acceptingCallbacks = true
        var failure: Throwable? = null

        // Call only under callbackLock, so an older snapshot can never replace a
        // newer one when several extractor coroutines finish at the same time.
        fun sourceFromLink(link: ExtractorLink, actionHandle: Long?): CloudStreamPlaybackSource {
            val parsed = parseCloudStreamPlaybackUrl(link.url)
            val headers = cloudStreamRequestHeaders(parsed.headers, link.headers, link.referer)
            val mediaHeaders = if (headers.keys.any { it.equals("User-Agent", true) }) headers
                else headers + ("User-Agent" to USER_AGENT)
            return CloudStreamPlaybackSource(
                name = link.name.ifBlank { link.source },
                extractorLabel = link.source.takeIf { it.isNotBlank() },
                url = link.url,
                quality = link.quality.takeIf { it > 0 },
                referer = link.referer.takeIf(String::isNotBlank),
                headers = mediaHeaders,
                isHls = link.type == ExtractorLinkType.M3U8,
                isDash = link.type == ExtractorLinkType.DASH,
                nativeActionHandle = actionHandle,
                needsProviderTransport = CloudStreamExtractedLinkStore.requiresProviderTransport(
                    providers.firstOrNull { it.name == link.source } ?: api),
            )
        }

        fun snapshotSources(): List<CloudStreamPlaybackSource> {
            val subSnap = subtitles.snapshot()
            return links.values.map { source -> source.copy(subtitles = subSnap) }
        }

        fun publishPartial() {
            if (links.isEmpty()) return
            val now = android.os.SystemClock.elapsedRealtime()
            if (lastPublishedAt != Long.MIN_VALUE && now - lastPublishedAt < 200L) return
            lastPublishedAt = now
            val partial = snapshotSources()
            if (partial.isNotEmpty()) {
                CloudStreamLiveLinkHub.publish(id, data, partial, false)
                onPartial?.invoke(partial)
            }
        }

        val completed = try {
            withTimeoutOrNull(cloudStreamStageTimeout(api.loadLinksTimeoutMs)) {
                try {
                    api.loadLinks(
                        data = route.data,
                        isCasting = false,
                        subtitleCallback = { subtitle ->
                            synchronized(callbackLock) {
                                if (acceptingCallbacks && routeJob?.isActive != false && subtitle.url.isNotBlank()) {
                                    val entry = CloudStreamSubtitle(
                                        url = subtitle.url,
                                        language = subtitle.langTag?.takeUnless { it.isBlank() || it.equals("und", true) } ?: subtitle.lang,
                                        name = subtitle.lang,
                                        headers = subtitle.headers.orEmpty(),
                                    )
                                    if (subtitles.offer(entry)) publishPartial()
                                }
                            }
                        },
                        callback = { link ->
                            synchronized(callbackLock) {
                                if (acceptingCallbacks && routeJob?.isActive != false && link.url.isNotBlank() &&
                                    parseCloudStreamPlaybackUrl(link.url).url.isNotBlank()) {
                                    val key = listOf(link.url, link.referer, link.quality, link.type, link.headers)
                                    if (key !in links) {
                                        if (links.size < 512) {
                                            val handle = CloudStreamExtractedLinkStore.put(
                                                link, id, providers.firstOrNull { it.name == link.source } ?: api,
                                                api.name, route.data, extractionProfile,
                                            )
                                            links[key] = sourceFromLink(link, handle)
                                            publishPartial()
                                        } else rejectedLinks++
                                    }
                                }
                            }
                        },
                    )
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    // Do not turn linking/network exceptions into an unexplained empty result.
                    if (error is VirtualMachineError || error is ThreadDeath) throw error
                    failure = error
                    CloudStreamHostLinkage.report("extraction", error)
                    log.w(error) { "CloudStream loadLinks failed provider=${api.name} type=${error.javaClass.simpleName}" }
                    false
                }
            }
        } finally {
            synchronized(callbackLock) { acceptingCallbacks = false }
        }

        currentCoroutineContext().ensureActive()
        val finalSources = synchronized(callbackLock) { snapshotSources() }
        Observability.event("cloudstream", "extraction-subtitle-summary", "INFO",
            mapOf("retained" to subtitles.size.toLong(), "duplicates" to subtitles.duplicates,
                "replaced" to subtitles.replaced, "rejected" to subtitles.rejected,
                "pluginFingerprint" to id.hashCode().toLong()))
        if (rejectedLinks > 0 || subtitles.rejected > 0) {
            Observability.event("cloudstream", "extraction-capacity-reached", "WARN",
                mapOf("linksRejected" to rejectedLinks, "subtitlesRejected" to subtitles.rejected))
        }
        if (finalSources.isNotEmpty()) CloudStreamLiveLinkHub.publish(id, data, finalSources, true)
        RuntimeDiagnostics.recordLog(
            "cs-load-links-result provider=${api.name} returned=${completed ?: "timeout"} " +
                "links=${finalSources.size} subtitles=${subtitles.size} errorType=${failure?.javaClass?.simpleName.orEmpty()}",
        )
        if (finalSources.isEmpty()) {
            val cause = failure
            if (cause != null) throw IllegalStateException(
                "CloudStream ${api.name}: ${cause.javaClass.simpleName} while extracting sources", cause,
            )
            error("CloudStream provider returned no playable links (provider=${api.name}, completed=${completed ?: "timeout"})")
        }
        finalSources
    }

    private fun findProvider(className: String): MainAPI =
        providers.firstOrNull { it.javaClass.name == className }
            ?.let { registered ->
                CloudStreamExtensionConfigStore.activeProviders(id, listOf(registered)).firstOrNull()
                    ?: throw CloudStreamProviderUnavailable("provider-route-disabled")
            }
            ?: throw CloudStreamProviderUnavailable("provider-route-unregistered")

    private fun SearchResponse.toNuvioSearchItem(api: MainAPI): CloudStreamSearchItem =
        CloudStreamSearchItem(
            providerId = this@AndroidDexCloudStreamProvider.id,
            data = encodeAndroidDexRoute(api.javaClass.name, url),
            name = name,
            type = type.toNuvioTvType(),
            posterUrl = posterUrl,
            year = when (this) {
                is AnimeSearchResponse -> year
                is MovieSearchResponse -> year
                is TvSeriesSearchResponse -> year
                is LiveSearchResponse -> null
                else -> null
            },
        )

    private fun LoadResponse.toNuvioLoadItem(api: MainAPI): CloudStreamLoadItem {
        val playbackData = when (this) {
            is MovieLoadResponse -> dataUrl
            is LiveStreamLoadResponse -> dataUrl
            is TorrentLoadResponse -> magnet ?: torrent ?: url
            else -> url
        }
        val episodes = when (this) {
            is TvSeriesLoadResponse -> episodes.map { episode -> episode.toNuvioEpisode(api) }
            is AnimeLoadResponse -> groupLanguageVariants(episodes.flatMap { (status, values) ->
                values.map { episode -> status.name to episode.toNuvioEpisode(api) }
            })
            else -> emptyList()
        }
        return CloudStreamLoadItem(
            providerId = id,
            data = encodeAndroidDexRoute(api.javaClass.name, playbackData),
            name = name,
            type = type.toNuvioTvType(),
            posterUrl = posterUrl,
            backgroundUrl = backgroundPosterUrl,
            description = plot,
            year = year,
            ratingPercent = score?.toInt(100),
            tags = tags.orEmpty(),
            episodes = episodes,
        )
    }

    private fun com.lagradost.cloudstream3.Episode.toNuvioEpisode(
        api: MainAPI,
        variant: String? = null,
    ): CloudStreamEpisode {
        val baseName = name?.takeIf(String::isNotBlank) ?: "Episode ${episode ?: ""}".trim()
        val displayName = listOfNotNull(baseName.takeIf(String::isNotBlank), variant).joinToString(" · ")
            .ifBlank { "Episode ${episode ?: ""}".trim() }
        return CloudStreamEpisode(
            data = encodeAndroidDexRoute(api.javaClass.name, data),
            name = displayName,
            season = season,
            episode = episode,
            posterUrl = posterUrl,
            description = description,
        )
    }

    private companion object {
        private val IMDB_ID_REGEX = Regex("^tt\\d{5,12}$", RegexOption.IGNORE_CASE)
        private fun stageTimeout(providerHint: Long?, hostMaximum: Long): Long =
            providerHint?.coerceIn(5_000L, hostMaximum) ?: hostMaximum

        /**
         * CloudStream's current host uses 120s as the default load timeout and clamps
         * provider hints between 5s and 8 minutes. The bundled runtime AAR can expose
         * its legacy 5s default through MainAPI.loadTimeoutMs even when the provider
         * does not explicitly request a 5s timeout. Treat that exact legacy default
         * as unspecified so CS3 providers retain the upstream detail-load behavior.
         */
        private fun loadStageTimeout(providerHint: Long?): Long {
            val effectiveHint = providerHint?.takeUnless { it == LEGACY_RUNTIME_DEFAULT_LOAD_TIMEOUT_MS }
            return (effectiveHint ?: DEFAULT_LOAD_TIMEOUT_MS).coerceIn(
                MIN_PROVIDER_TIMEOUT_MS,
                MAX_LOAD_TIMEOUT_MS,
            )
        }

        private const val CLOUDSTREAM_API_CONCURRENCY = 8
        private const val DEFAULT_MAIN_PAGE_SECTION_TIMEOUT_MS = 15_000L
        private const val DEFAULT_DISCOVERY_TIMEOUT_MS = 14_000L
        private const val DEFAULT_LOAD_TIMEOUT_MS = CLOUDSTREAM_DEFAULT_STAGE_TIMEOUT_MS
        private const val LEGACY_RUNTIME_DEFAULT_LOAD_TIMEOUT_MS = 5_000L
        private const val MIN_PROVIDER_TIMEOUT_MS = 5_000L
        private const val MAX_LOAD_TIMEOUT_MS = 480_000L
    }
}

private data class AndroidDexRoute(val providerClassName: String, val data: String)

private fun encodeAndroidDexRoute(providerClassName: String, data: String): String =
    "nuvio-cs-api:${providerClassName.length}:$providerClassName$data"

private fun decodeAndroidDexRoute(value: String): AndroidDexRoute {
    val payload = value.removePrefix("nuvio-cs-api:")
    require(payload != value) { "Invalid CloudStream provider route" }
    val separator = payload.indexOf(':')
    require(separator > 0) { "Invalid CloudStream provider route" }
    val providerLength = payload.substring(0, separator).toIntOrNull()
        ?: error("Invalid CloudStream provider route")
    val content = payload.substring(separator + 1)
    require(providerLength in 1..content.length) { "Invalid CloudStream provider route" }
    return AndroidDexRoute(
        providerClassName = content.substring(0, providerLength),
        data = content.substring(providerLength),
    )
}

private fun TvType?.toNuvioTvType(): CloudStreamTvType = when (this) {
    TvType.Movie -> CloudStreamTvType.Movie
    TvType.AnimeMovie -> CloudStreamTvType.AnimeMovie
    TvType.TvSeries -> CloudStreamTvType.TvSeries
    TvType.Cartoon -> CloudStreamTvType.Cartoon
    TvType.Anime -> CloudStreamTvType.Anime
    TvType.OVA -> CloudStreamTvType.Ova
    TvType.Torrent -> CloudStreamTvType.Torrent
    TvType.Documentary -> CloudStreamTvType.Documentary
    TvType.AsianDrama -> CloudStreamTvType.AsianDrama
    TvType.Live -> CloudStreamTvType.Live
    TvType.Music, TvType.Audio, TvType.AudioBook, TvType.Podcast -> CloudStreamTvType.Music
    else -> CloudStreamTvType.Other
}
