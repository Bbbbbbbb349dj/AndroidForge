package com.nuvio.app.features.cloudstream

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.httpGetBytesWithHeaders
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.plugins.currentEpochMillis
import com.nuvio.app.core.diagnostics.RuntimeDiagnostics
import com.nuvio.app.core.diagnostics.Observability
import com.nuvio.app.core.network.SharedRequests
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

actual object CloudStreamRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val log = Logger.withTag("CloudStreamRepo")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _uiState = MutableStateFlow(CloudStreamUiState())
    actual val uiState: StateFlow<CloudStreamUiState> = _uiState.asStateFlow()

    private val initializationLock = SynchronizedObject()
    private var initialized = false
    private var currentProfileId = 1
    private val refreshJobs = mutableMapOf<String, Job>()
    private data class InstallKey(val profile: Int, val generation: Long, val plugin: String)
    private val installGeneration = MutableStateFlow(0L)
    private val installTasks = CloudStreamInstallTasks<InstallKey, CloudStreamInstallResult>(scope)

    private fun activeInstall(key: InstallKey): Boolean =
        key.generation == installGeneration.value && key.profile == currentProfileId &&
            key.profile == ProfileRepository.activeProfileId.coerceAtLeast(1)

    private fun cancelInstalls(predicate: (InstallKey) -> Boolean = { true }) = installTasks.cancelWhere(predicate)

    // Mutex, not synchronized(): the JVM synchronized() function does not
    // exist on Kotlin/Native. Suspend call sites use withLock(); the
    // non-suspend cleanup paths use tryLock(), matching the cache clears.
    private val mainPageFlights = SharedRequests<Result<List<Pair<String, List<CloudStreamSearchItem>>>>>(4)
    private val linkFlights = SharedRequests<Result<List<CloudStreamPlaybackSource>>>(4)
    private val detailFlights = SharedRequests<Result<CloudStreamLoadItem>>(4)
    private val searchFlights = SharedRequests<Result<List<CloudStreamSearchItem>>>(
        parallelism = 4, capacity = 12, ttlMs = 20_000L, cacheable = { it.getOrNull()?.size?.let { count -> count <= 250 } == true },
    )
    // Plain insertion-ordered map: java.util.LinkedHashMap with access order
    // does not exist on Kotlin/Native. LRU order is kept by moving a hit
    // entry to the end on every cache read (see load()/loadLinks()).
    private val loadLinksCache = linkedMapOf<String, CachedCloudStreamLinks>()
    private val loadLinksCacheMutex = Mutex()
    private val loadResultCache = linkedMapOf<String, CachedCloudStreamLoadItem>()
    private val loadResultCacheMutex = Mutex()
    private const val LOAD_LINKS_CACHE_MAX_ENTRIES = 8
    private const val LOAD_LINKS_CACHE_TTL_MS = CLOUDSTREAM_LINK_CACHE_TTL_MS
    private const val LOAD_RESULT_CACHE_MAX_ENTRIES = 32
    private const val LOAD_RESULT_CACHE_TTL_MS = 900_000L
    private const val REPOSITORY_DISCOVERY_CONCURRENCY = 6
    private const val PROVIDER_REQUEST_CONCURRENCY = 4
    // A single slow/blocked extension must not hold the complete search open.
    private const val PROVIDER_SEARCH_TIMEOUT_MS = 28_000L

    actual fun initialize(): Unit = synchronized(initializationLock) {
        val profileId = ProfileRepository.activeProfileId.coerceAtLeast(1)
        if (initialized && currentProfileId == profileId) return
        currentProfileId = profileId
        CloudStreamPlatformStorage.setActiveProfile(profileId)
        val restored = restoreState(profileId)
        _uiState.value = restored
        initialized = true
        // Starting any player is not a cancellation signal for all extension
        // requests: callbacks may still supply alternative sources and subtitles.
        val initialRegistry = registryKey(restored)
        scope.launch {
            restored.plugins
                .filter { restored.providerRejection(it.metadata.id.value) == null }
                .forEach { plugin ->
                    if (initialRegistry != registryKey()) return@launch
                    runCatching { CloudStreamPlatformRuntime.provider(plugin) }
                        .onFailure { if (it is CancellationException) throw it }
                }
            if (initialRegistry == registryKey()) CloudStreamPlatformRuntime.completeInitialLoad()
        }
    }

    actual fun onProfileChanged(profileId: Int): Unit = synchronized(initializationLock) {
        CloudStreamSearchRouteIndex.clear()
        installGeneration.update { it + 1 }
        cancelInstalls()
        refreshJobs.values.forEach { it.cancel() }
        refreshJobs.clear()
        cancelInFlightMainPageRequests()
        cancelInFlightLoadLinksRequests()
        loadLinksCacheMutex.tryLock().let { locked ->
            if (locked) {
                try { loadLinksCache.clear() } finally { loadLinksCacheMutex.unlock() }
            }
        }
        loadResultCacheMutex.tryLock().let { locked ->
            if (locked) {
                try { loadResultCache.clear() } finally { loadResultCacheMutex.unlock() }
            }
        }
        CloudStreamLiveLinkHub.clearAll()
        CloudStreamPlatformRuntime.clear()
        currentProfileId = profileId.coerceAtLeast(1)
        CloudStreamPlatformStorage.setActiveProfile(currentProfileId)
        initialized = false
        _uiState.value = CloudStreamUiState()
    }

    actual fun clearLocalState(): Unit = synchronized(initializationLock) {
        CloudStreamSearchRouteIndex.clear()
        installGeneration.update { it + 1 }
        cancelInstalls()
        refreshJobs.values.forEach { it.cancel() }
        refreshJobs.clear()
        initialized = false
        currentProfileId = 1
        _uiState.value = CloudStreamUiState()
        cancelInFlightMainPageRequests()
        cancelInFlightLoadLinksRequests()
        loadLinksCacheMutex.tryLock().let { locked ->
            if (locked) {
                try { loadLinksCache.clear() } finally { loadLinksCacheMutex.unlock() }
            }
        }
        loadResultCacheMutex.tryLock().let { locked ->
            if (locked) {
                try { loadResultCache.clear() } finally { loadResultCacheMutex.unlock() }
            }
        }
        CloudStreamLiveLinkHub.clearAll()
        CloudStreamPlatformRuntime.clear()
        CloudStreamPlatformStorage.clearPackages()
        CloudStreamPlatformStorage.clearAllState()
    }

    actual fun acceptSecurityWarning() {
        initialize()
        _uiState.update { it.copy(securityWarningAccepted = true) }
        persist()
    }

    actual suspend fun addRepository(rawUrl: String): AddCloudStreamRepositoryResult {
        initialize()
        val manifestUrl = runCatching { resolveCloudStreamRepositoryInput(rawUrl) }
            .getOrElse { return AddCloudStreamRepositoryResult.Error(it.message ?: "Invalid repository URL") }
        if (_uiState.value.repositories.any { it.manifest.sourceUrl == manifestUrl }) {
            return AddCloudStreamRepositoryResult.Error("CloudStream repository is already added")
        }

        return runCatching { fetchRepository(manifestUrl) }
            .fold(
                onSuccess = { (repository, plugins) ->
                    _uiState.update { current ->
                        current.copy(
                            repositories = (current.repositories + CloudStreamRepositoryItem(repository))
                                .distinctBy { it.manifest.sourceUrl },
                            plugins = (current.plugins + plugins.map(::newPluginItem))
                                .distinctBy { it.metadata.id.value }
                                .sortedBy { it.metadata.name.lowercase() },
                        )
                    }
                    CloudStreamPlatformRuntime.registerNativeRepository(
                        url = manifestUrl,
                        name = repository.name,
                        iconUrl = repository.iconUrl,
                    )
                    persist()
                    AddCloudStreamRepositoryResult.Success(repository)
                },
                onFailure = { error ->
                    log.w(error) { "CloudStream repository install failed url=$manifestUrl" }
                    AddCloudStreamRepositoryResult.Error(error.message ?: "Could not load CloudStream repository")
                },
            )
    }

    actual suspend fun discoverRepositories(rawInput: String): Result<Int> {
        initialize()
        val input = rawInput.trim()
        if (input.isBlank()) return Result.failure(IllegalArgumentException("Repository input is empty"))

        return runCatching {
            val databaseUrl = when {
                input.equals("MegaProvider", ignoreCase = true) ||
                    input.equals("MegaRepo", ignoreCase = true) ||
                    input.contains("self-similarity/MegaRepo", ignoreCase = true) ||
                    input.contains("cs-repos/master/repos-db.json", ignoreCase = true) ->
                    "https://raw.githubusercontent.com/recloudstream/cs-repos/master/repos-db.json"
                else -> null
            }

            val repositoryUrls = if (databaseUrl != null) {
                json.parseToJsonElement(httpGetText(databaseUrl)).jsonArray.mapNotNull { element ->
                    when {
                        element is kotlinx.serialization.json.JsonPrimitive -> element.contentOrNull
                        element is kotlinx.serialization.json.JsonObject -> element["url"]?.jsonPrimitive?.contentOrNull
                        else -> null
                    }
                }.map(String::trim).filter(String::isNotBlank).distinct()
            } else {
                listOf(resolveCloudStreamRepositoryInput(input))
            }

            val manifests = coroutineScope {
                val gate = Semaphore(REPOSITORY_DISCOVERY_CONCURRENCY)
                repositoryUrls.map { url ->
                    // Dispatchers.IO is not accessible on Kotlin/Native.
                    async(Dispatchers.Default) {
                        gate.withPermit {
                            runCatching {
                                CloudStreamRepositoryParser.parseRepository(url, httpGetText(url))
                            }.getOrNull()
                        }
                    }
                }.mapNotNull { it.await() }
            }.distinctBy { it.sourceUrl }

            _uiState.update { current ->
                current.copy(
                    discoveredRepositories = manifests.filterNot { discovered ->
                        current.repositories.any { it.manifest.sourceUrl == discovered.sourceUrl }
                    },
                )
            }
            log.i { "CloudStream repository discovery found " + manifests.size + " repositories" }
            manifests.size
        }
    }

    actual fun refreshRepository(manifestUrl: String) {
        initialize()
        val normalizedUrl = runCatching { normalizeCloudStreamRepositoryUrl(manifestUrl) }.getOrNull() ?: return
        if (refreshJobs[normalizedUrl]?.isActive == true) return
        _uiState.update { current ->
            current.copy(
                repositories = current.repositories.map { item ->
                    if (item.manifest.sourceUrl == normalizedUrl) item.copy(isRefreshing = true, errorMessage = null) else item
                },
            )
        }
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                runCatching { fetchRepository(normalizedUrl) }
                    .fold(
                        onSuccess = { (repository, plugins) -> applyRepositoryRefresh(repository, plugins) },
                        onFailure = { error ->
                            log.w(error) { "CloudStream repository refresh failed url=$normalizedUrl" }
                            _uiState.update { current ->
                                current.copy(
                                    repositories = current.repositories.map { item ->
                                        if (item.manifest.sourceUrl == normalizedUrl) {
                                            item.copy(isRefreshing = false, errorMessage = error.message ?: "Refresh failed")
                                        } else item
                                    },
                                )
                            }
                        },
                    )
                persist()
            } finally {
                if (refreshJobs[normalizedUrl] === job) refreshJobs.remove(normalizedUrl)
            }
        }
        refreshJobs[normalizedUrl] = job
        job.start()
    }

    actual fun refreshAll() {
        initialize()
        _uiState.value.repositories.forEach { refreshRepository(it.manifest.sourceUrl) }
    }

    actual fun removeRepository(manifestUrl: String) {
        initialize()
        val normalizedUrl = runCatching { normalizeCloudStreamRepositoryUrl(manifestUrl) }.getOrNull() ?: return
        val removedPlugins = _uiState.value.plugins.filter { it.metadata.repositoryManifestUrl == normalizedUrl }
        val removedIds = removedPlugins.map { it.metadata.id.value }.toSet()
        cancelInstalls { it.plugin in removedIds }
        removedPlugins.forEach {
            CloudStreamPlatformRuntime.unload(it.metadata.id.value)
            CloudStreamPlatformStorage.deletePackage(it.metadata.id.storageKey)
        }
        scope.launch {
            CloudStreamPlatformRuntime.removeNativeRepository(normalizedUrl)
        }
        _uiState.update { current ->
            current.copy(
                repositories = current.repositories.filterNot { it.manifest.sourceUrl == normalizedUrl },
                plugins = current.plugins.filterNot { it.metadata.repositoryManifestUrl == normalizedUrl },
                registryRevision = current.registryRevision + 1,
            )
        }
        persist()
    }

    actual fun setRepositoryEnabled(manifestUrl: String, enabled: Boolean) {
        initialize()
        val normalizedUrl = runCatching { normalizeCloudStreamRepositoryUrl(manifestUrl) }.getOrNull() ?: manifestUrl
        RuntimeDiagnostics.recordLog("cs-repo-enabled url=$normalizedUrl enabled=$enabled")
        val affectedUnloadPluginIds = mutableListOf<String>()
        _uiState.update { current ->
            var changed = false
            val repositories = current.repositories.map { repo ->
                if (repo.manifest.sourceUrl == normalizedUrl && repo.enabled != enabled) {
                    changed = true
                    repo.copy(enabled = enabled)
                } else repo
            }
            val plugins = current.plugins.map { plugin ->
                if (plugin.metadata.repositoryManifestUrl != normalizedUrl) return@map plugin
                if (!enabled) {
                    if (plugin.enabled) {
                        changed = true
                        affectedUnloadPluginIds += plugin.metadata.id.value
                    }
                    plugin.copy(enabled = false)
                } else {
                    val canEnable = plugin.isInstalled && plugin.verified && plugin.compatibility.isRunnable && plugin.metadata.status.canInstall
                    if (plugin.enabled != canEnable) changed = true
                    plugin.copy(enabled = canEnable)
                }
            }
            current.copy(
                repositories = repositories,
                plugins = plugins,
                registryRevision = current.registryRevision + if (changed) 1 else 0,
            )
        }
        if (!enabled) {
            affectedUnloadPluginIds.forEach { pluginId ->
                CloudStreamPlatformRuntime.unload(pluginId)
            }
        }
        persist()
    }

    actual suspend fun installPlugin(pluginId: String): CloudStreamInstallResult = installOrUpdate(pluginId)

    actual suspend fun updatePlugin(pluginId: String): CloudStreamInstallResult = installOrUpdate(pluginId)

    actual suspend fun installAndEnablePlugins(pluginIds: List<String>): CloudStreamBulkInstallResult {
        initialize()
        val profile = currentProfileId
        val generation = installGeneration.value
        // Bulk installs also outlive a closing settings sheet. Never enable in a new profile.
        return scope.async { installAndEnableForProfile(pluginIds, profile, generation) }.await()
    }

    private suspend fun installAndEnableForProfile(pluginIds: List<String>, profile: Int, generation: Long): CloudStreamBulkInstallResult {
        val key = InstallKey(profile, generation, "")
        if (!activeInstall(key)) throw CancellationException("Profile changed")
        val requestedIds = pluginIds.distinct()
        if (requestedIds.isEmpty()) {
            return CloudStreamBulkInstallResult(
                requestedCount = 0,
                installedCount = 0,
                enabledCount = 0,
                skippedCount = 0,
            )
        }
        if (!_uiState.value.securityWarningAccepted) {
            return CloudStreamBulkInstallResult(
                requestedCount = requestedIds.size,
                installedCount = 0,
                enabledCount = 0,
                skippedCount = 0,
                failures = listOf(
                    CloudStreamBulkInstallFailure(
                        pluginName = "CloudStream",
                        message = "Accept the third-party plugin security warning before installation",
                    ),
                ),
            )
        }

        var installedCount = 0
        var enabledCount = 0
        var skippedCount = 0
        val failures = mutableListOf<CloudStreamBulkInstallFailure>()

        requestedIds.forEach { pluginId ->
            currentCoroutineContext().ensureActive()
            if (!activeInstall(key)) throw CancellationException("Profile changed")
            val before = _uiState.value.plugins.firstOrNull { it.metadata.id.value == pluginId }
            if (before == null) {
                failures += CloudStreamBulkInstallFailure(pluginName = pluginId, message = "CloudStream plugin was not found")
                return@forEach
            }
            if (before.isInstalling) {
                skippedCount += 1
                return@forEach
            }
            if (!before.metadata.status.canInstall) {
                failures += CloudStreamBulkInstallFailure(
                    pluginName = before.metadata.name,
                    message = "This CloudStream plugin is marked as down",
                )
                return@forEach
            }
            if (!before.compatibility.isRunnable) {
                failures += CloudStreamBulkInstallFailure(
                    pluginName = before.metadata.name,
                    message = before.compatibility.reason,
                )
                return@forEach
            }

            val needsInstall = !before.isInstalled || before.hasUpdate || !before.verified
            val installResult = if (needsInstall) installOrUpdate(pluginId) else CloudStreamInstallResult.Success(before)
            if (!activeInstall(key)) throw CancellationException("Profile changed")
            when (installResult) {
                is CloudStreamInstallResult.Success -> {
                    if (needsInstall) installedCount += 1
                    setPluginEnabled(pluginId, true)
                    val after = _uiState.value.plugins.firstOrNull { it.metadata.id.value == pluginId }
                    if (after?.isRunnable == true) {
                        enabledCount += 1
                    } else {
                        failures += CloudStreamBulkInstallFailure(
                            pluginName = installResult.plugin.metadata.name,
                            message = "The package was installed, but could not be enabled because verification or compatibility checks failed.",
                        )
                    }
                }
                is CloudStreamInstallResult.Error -> {
                    failures += CloudStreamBulkInstallFailure(
                        pluginName = before.metadata.name,
                        message = installResult.message,
                    )
                }
            }
        }

        return CloudStreamBulkInstallResult(
            requestedCount = requestedIds.size,
            installedCount = installedCount,
            enabledCount = enabledCount,
            skippedCount = skippedCount,
            failures = failures,
        )
    }

    actual fun setPluginEnabled(pluginId: String, enabled: Boolean) {
        initialize()
        RuntimeDiagnostics.recordLog("cs-provider-enabled id=$pluginId enabled=$enabled")
        _uiState.update { current ->
            var changed = false
            val plugins = current.plugins.map { item ->
                if (item.metadata.id.value != pluginId) return@map item
                val nextEnabled = enabled && item.isInstalled && item.verified && item.compatibility.isRunnable &&
                    item.metadata.status.canInstall
                changed = item.enabled != nextEnabled
                item.copy(enabled = nextEnabled, errorMessage = null)
            }
            current.copy(
                plugins = plugins,
                registryRevision = current.registryRevision + if (changed) 1 else 0,
            )
        }
        if (!enabled) {
            CloudStreamPlatformRuntime.unload(pluginId)
        } else {
            val enabledPlugin = _uiState.value.plugins.firstOrNull { it.metadata.id.value == pluginId }
            if (enabledPlugin?.isRunnable == true) {
                scope.launch {
                    runCatching { CloudStreamPlatformRuntime.provider(enabledPlugin) }
                }
            }
        }
        persist()
    }

    actual fun removePlugin(pluginId: String) {
        initialize()
        val plugin = _uiState.value.plugins.firstOrNull { it.metadata.id.value == pluginId } ?: return
        cancelInstalls { it.plugin == pluginId }
        CloudStreamPlatformRuntime.unload(pluginId)
        CloudStreamPlatformStorage.deletePackage(plugin.metadata.id.storageKey)
        _uiState.update { current ->
            current.copy(
                plugins = current.plugins.map { item ->
                    if (item.metadata.id.value == pluginId) {
                        item.copy(
                            installedVersion = null,
                            installedFileHash = null,
                            installedAtEpochMs = 0L,
                            isInstalling = false,
                            enabled = false,
                            verified = false,
                            errorMessage = null,
                        )
                    } else item
                },
                registryRevision = current.registryRevision + 1,
            )
        }
        persist()
    }

    actual suspend fun openPluginSettings(pluginId: String): Result<Unit> {
        initialize()
        val plugin = _uiState.value.plugins.firstOrNull { it.metadata.id.value == pluginId }
            ?: return Result.failure(IllegalArgumentException("CloudStream extension was not found"))
        if (!plugin.isInstalled) {
            return Result.failure(IllegalStateException("Install this extension before opening its settings"))
        }
        if (!plugin.verified || !plugin.compatibility.isRunnable) {
            return Result.failure(IllegalStateException("This extension has not passed the compatibility and package checks"))
        }
        return CloudStreamPlatformRuntime.openSettings(plugin)
    }

    actual suspend fun getMainPage(
        providerId: String,
        page: Int,
    ): Result<List<Pair<String, List<CloudStreamSearchItem>>>> {
        initialize()
        val state = _uiState.value
        state.providerRejection(providerId)?.let { return unavailable(providerId, it) }
        val revisionKey = registryKey(state)
        val normalizedPage = page.coerceAtLeast(1)
        val requestKey = "$revisionKey|$providerId:$normalizedPage"
        RuntimeDiagnostics.recordLog("cs-mainpage-start id=$providerId page=$normalizedPage")

        return mainPageFlights.get(requestKey) {
            providerResult(providerId) { getMainPage(normalizedPage) }
        }.let { result ->
            if (revisionKey != registryKey()) unavailable<List<Pair<String, List<CloudStreamSearchItem>>>>(providerId, "registry-changed") else result
        }
            .onSuccess { sections ->
                if (revisionKey == registryKey()) {
                    val canonical = state.canonicalProviderId(providerId)
                    sections.forEach { (section, items) -> CloudStreamSearchRouteIndex.remember(canonical, section, items) }
                }
                RuntimeDiagnostics.recordLog(
                    "cs-mainpage-success id=$providerId sections=${sections.size} items=${sections.sumOf { it.second.size }}",
                )
            }
            .onFailure { error ->
                RuntimeDiagnostics.recordLog(
                    "cs-mainpage-failure id=$providerId error=${error.message?.take(160)}",
                )
            }
    }
    private fun cancelInFlightMainPageRequests() {
        mainPageFlights.clear()
    }

    actual suspend fun search(
        query: String,
        providerId: String?,
    ): List<Result<List<CloudStreamSearchItem>>> {
        initialize()
        val state = _uiState.value
        if (providerId != null) state.providerRejection(providerId)?.let { return listOf(unavailable(providerId, it)) }
        val requestedId = providerId?.let { state.canonicalProviderId(it) }
        val activeIds = state.plugins.map { it.metadata.id.value }
            .filter { state.providerRejection(it) == null && (providerId == null || it == requestedId) }
        val revisionKey = registryKey(state)
        val startedAt = currentEpochMillis()
        RuntimeDiagnostics.recordLog("cs-search-start providers=${activeIds.size}")
        val results = coroutineScope {
            val gate = Semaphore(PROVIDER_REQUEST_CONCURRENCY)
            activeIds.map { id ->
                async {
                    gate.withPermit {
                        RuntimeDiagnostics.recordLog("cs-search-provider-start id=$id")
                        val providerResult = withTimeoutOrNull(PROVIDER_SEARCH_TIMEOUT_MS) {
                            val key = "$revisionKey|$id|${query.trim()}"
                            searchFlights.get(key) { providerResult(id) { search(query.trim()) } }
                                .let { result -> if (revisionKey != registryKey()) unavailable<List<CloudStreamSearchItem>>(id, "registry-changed") else result }
                        } ?: Result.failure<List<CloudStreamSearchItem>>(
                            IllegalStateException("CloudStream provider search timed out after ${PROVIDER_SEARCH_TIMEOUT_MS}ms"),
                        ).also {
                            RuntimeDiagnostics.recordLog("cs-search-provider-timeout id=$id timeoutMs=$PROVIDER_SEARCH_TIMEOUT_MS")
                        }
                        providerResult
                            .onSuccess { items ->
                                if (revisionKey == registryKey()) CloudStreamSearchRouteIndex.remember(id, query, items)
                                RuntimeDiagnostics.recordLog("cs-search-provider-success id=$id count=${items.size}")
                            }
                            .onFailure { error -> RuntimeDiagnostics.recordLog("cs-search-provider-failure id=$id error=${error.message?.take(160)}") }
                    }
                }
            }.map { it.await() }
        }
        RuntimeDiagnostics.recordLog("cs-search-complete providers=${activeIds.size} successful=${results.count { it.isSuccess }} results=${results.sumOf { it.getOrNull()?.size ?: 0 }} durationMs=${currentEpochMillis() - startedAt}")
        return results
    }

    actual suspend fun load(providerId: String, data: String): Result<CloudStreamLoadItem> {
        initialize()
        val profile = currentProfileId
        val generation = installGeneration.value
        val revision = _uiState.value.registryRevision
        val state = _uiState.value
        state.providerRejection(providerId)?.let { return unavailable(providerId, it) }
        val revisionKey = registryKey(state)
        val prefix = "$revisionKey|$providerId|cs|"
        val cacheKey = prefix + data
        val now = currentEpochMillis()
        loadResultCacheMutex.withLock {
            val entry = loadResultCache[cacheKey]
            if (entry != null && entry.expiresAtEpochMs > now) {
                // Refresh recency: linkedMapOf is insertion-ordered, so a
                // cache hit must move the entry to the end to keep LRU order.
                loadResultCache.remove(cacheKey)
                loadResultCache[cacheKey] = entry
                entry.item
            } else {
                null
            }
        }?.let { cached ->
            if (revisionKey != registryKey()) return unavailable(providerId, "registry-changed")
            RuntimeDiagnostics.recordLog("cs-load-cache-hit id=$providerId dataLength=${data.length}")
            return Result.success(cached)
        }

        val normalizedData = data.trimStart()
        val dataKind = when {
            normalizedData.startsWith("http://", ignoreCase = true) ||
                normalizedData.startsWith("https://", ignoreCase = true) -> "url"
            normalizedData.startsWith("[") -> "json-array"
            normalizedData.startsWith("{") -> "json-object"
            normalizedData.isBlank() -> "blank"
            else -> "other"
        }
        RuntimeDiagnostics.recordLog("cs-load-start id=$providerId dataKind=$dataKind dataLength=${data.length}")
        return detailFlights.get(cacheKey) { providerResult(providerId, data) { load(data) } }
            .let { result ->
                if (revisionKey != registryKey()) unavailable<CloudStreamLoadItem>(providerId, "registry-changed") else result
            }
            .onSuccess { item ->
                if (profile != currentProfileId || generation != installGeneration.value ||
                    revision != _uiState.value.registryRevision
                ) return@onSuccess
                // Retain the original catalogue URL, never the extracted playback payload.
                CloudStreamSearchRouteIndex.remember(state.canonicalProviderId(providerId), item.name, listOf(
                    CloudStreamSearchItem(state.canonicalProviderId(providerId), data, item.name, item.type, year = item.year)
                ))
                loadResultCacheMutex.withLock {
                    val entry = CachedCloudStreamLoadItem(
                        item = item,
                        expiresAtEpochMs = currentEpochMillis() + LOAD_RESULT_CACHE_TTL_MS,
                    )
                    loadResultCache[cacheKey] = entry
                    loadResultCache[prefix + item.data] = entry
                    while (loadResultCache.size > LOAD_RESULT_CACHE_MAX_ENTRIES) {
                        loadResultCache.remove(loadResultCache.entries.first().key)
                    }
                }
                RuntimeDiagnostics.recordLog("cs-load-success id=$providerId episodes=${item.episodes.size}")
            }
            .onFailure { error ->
                RuntimeDiagnostics.recordLog("cs-load-failure id=$providerId dataKind=$dataKind error=${error.message?.take(160)}")
            }
    }

    actual suspend fun loadByExternalId(
        providerId: String,
        externalId: String,
    ): Result<CloudStreamLoadItem?> = providerResult(providerId) {
        loadByExternalId(externalId)
    }

    actual suspend fun loadLinks(providerId: String, data: String): Result<List<CloudStreamPlaybackSource>> {
        initialize()
        val profile = currentProfileId
        val generation = installGeneration.value
        val revision = _uiState.value.registryRevision
        val state = _uiState.value
        state.providerRejection(providerId)?.let { return unavailable(providerId, it) }
        val revisionKey = registryKey(state)
        val requestKey = "$revisionKey|$providerId|cs|$data"
        val bypassCache = CloudStreamLiveLinkHub.consumeForceRefresh(providerId, data)
        if (bypassCache) {
            loadLinksCacheMutex.withLock { loadLinksCache.remove(requestKey) }
            linkFlights.invalidate(requestKey)
        }
        val now = currentEpochMillis()
        loadLinksCacheMutex.withLock {
            val entry = loadLinksCache[requestKey]
            if (entry != null && entry.expiresAtEpochMs > now) {
                // Refresh recency for LRU order (see load() cache read).
                loadLinksCache.remove(requestKey)
                loadLinksCache[requestKey] = entry
                entry.sources
            } else {
                null
            }
        }?.let { cached ->
            if (revisionKey != registryKey()) return unavailable(providerId, "registry-changed")
            CloudStreamLiveLinkHub.publish(
                providerId = providerId,
                routeData = data,
                sources = cached,
                isComplete = true,
            )
            RuntimeDiagnostics.recordLog("cs-load-links-cache-hit provider=$providerId links=${cached.size}")
            return Result.success(cached)
        }

        return linkFlights.get(requestKey) {
            providerResult(providerId, data) { loadLinks(data) }
        }.let { result ->
            if (revisionKey != registryKey()) unavailable<List<CloudStreamPlaybackSource>>(providerId, "registry-changed") else result
        }.onSuccess { sources ->
            Observability.event("cloudstream", "source-extraction-complete", metrics = mapOf("links" to sources.size.toLong()))
            if (generation != installGeneration.value || profile != currentProfileId ||
                revision != _uiState.value.registryRevision || sources.isEmpty()
            ) return@onSuccess
            CloudStreamLiveLinkHub.publish(providerId, data, sources, isComplete = true)
            loadLinksCacheMutex.withLock {
                loadLinksCache[requestKey] = CachedCloudStreamLinks(
                    sources = sources,
                    expiresAtEpochMs = currentEpochMillis() + LOAD_LINKS_CACHE_TTL_MS,
                )
                // Size as well as entry count; purge expired entries before admission.
                val current = currentEpochMillis()
                loadLinksCache.entries.removeAll { it.value.expiresAtEpochMs <= current }
                while (loadLinksCache.size > LOAD_LINKS_CACHE_MAX_ENTRIES ||
                    loadLinksCache.values.sumOf { it.sources.size } > 1024
                ) {
                    loadLinksCache.remove(loadLinksCache.entries.first().key)
                }
            }
        }
    }

    private data class CachedCloudStreamLinks(
        val sources: List<CloudStreamPlaybackSource>,
        val expiresAtEpochMs: Long,
    )

    private data class CachedCloudStreamLoadItem(
        val item: CloudStreamLoadItem,
        val expiresAtEpochMs: Long,
    )

    private fun cancelInFlightLoadLinksRequests() {
        linkFlights.clear()
        searchFlights.clear()
        detailFlights.clear()
    }

    private suspend fun installOrUpdate(pluginId: String): CloudStreamInstallResult {
        initialize()
        val key = InstallKey(currentProfileId, installGeneration.value, pluginId)
        if (!activeInstall(key)) throw CancellationException("Profile changed")
        // The caller only awaits the repository-owned operation. Removing a LazyColumn
        // row, changing an extension filter or closing a modal cannot cancel its download.
        return installTasks.await(key, canStart = { activeInstall(key) }) { performInstall(key) }
    }

    private suspend fun performInstall(key: InstallKey): CloudStreamInstallResult {
        val pluginId = key.plugin
        if (!activeInstall(key)) throw CancellationException("Profile changed")
        if (!_uiState.value.securityWarningAccepted) {
            return CloudStreamInstallResult.Error("Accept the third-party plugin security warning before installation")
        }
        var item = _uiState.value.plugins.firstOrNull { it.metadata.id.value == pluginId }
            ?: return CloudStreamInstallResult.Error("CloudStream plugin was not found")
        if (!item.metadata.status.canInstall) {
            return CloudStreamInstallResult.Error("This CloudStream plugin is marked as down")
        }
        markInstalling(pluginId, true, null)
        return runCatching {
            suspend fun downloadPackage(metadata: CloudStreamPluginMetadata): ByteArray = httpGetBytesWithHeaders(
                metadata.packageUrl,
                headers = mapOf("Accept" to "application/zip, application/octet-stream", "Cache-Control" to "no-cache", "Pragma" to "no-cache"),
            ).also { require(it.isNotEmpty()) { "Downloaded .cs3 package is empty" } }
            var bytes = downloadPackage(item.metadata)
            val originalHash = item.metadata.fileHash
            if (originalHash != null && !originalHash.matches(bytes)) {
                // Repository lists and release assets can be updated at different times.
                // Refresh both once, but NEVER accept a hash disappearing on retry.
                val (_, refreshedPlugins) = fetchRepository(item.metadata.repositoryManifestUrl, fresh = true)
                val refreshed = refreshedPlugins.firstOrNull { it.id.value == pluginId }
                    ?: error("Extension was removed from its repository; package was not installed")
                require(refreshed.status.canInstall) { "This extension is marked as down" }
                val refreshedHash = requireNotNull(refreshed.fileHash) { "Repository removed its checksum; package was not installed" }
                bytes = downloadPackage(refreshed)
                require(refreshedHash.matches(bytes)) {
                    ".cs3 SHA-256 hash mismatch after refreshing metadata and package. The repository publisher must fix the checksum; existing installation was kept."
                }
                item = item.copy(metadata = refreshed, compatibility = resolveCompatibility(refreshed))
            }
            CloudStreamPackageInspector.inspect(bytes)
            val verified = item.metadata.fileHash?.matches(bytes) ?: true
            require(verified) { ".cs3 SHA-256 hash mismatch; package was not installed" }
            currentCoroutineContext().ensureActive()
            if (!activeInstall(key) || _uiState.value.plugins.none { it.metadata.id.value == pluginId }) {
                throw CancellationException("Extension or profile changed")
            }
            // Capture the installation's owner; never use whichever profile happens
            // to be selected when the network request finishes.
            val owner = if (com.nuvio.app.isIos) key.profile else
                com.nuvio.app.features.library.spaceOwner(key.profile, "CloudStream")?.profileIndex ?: key.profile
            CloudStreamPlatformRuntime.unload(pluginId)
            CloudStreamPlatformStorage.savePackageAtomically(item.metadata.id.storageKey, bytes, owner)
            currentCoroutineContext().ensureActive()
            if (!activeInstall(key)) throw CancellationException("Profile changed")
            val installed = item.copy(
                installedVersion = item.metadata.version,
                installedFileHash = CloudStreamFileHash("sha256", sha256Hex(bytes)),
                installedAtEpochMs = currentEpochMillis(),
                enabled = item.enabled && verified && item.compatibility.isRunnable,
                verified = verified,
                isInstalling = false,
                errorMessage = null,
            )
            _uiState.update { current ->
                current.copy(
                    plugins = current.plugins.map { if (it.metadata.id.value == pluginId) installed else it },
                    registryRevision = current.registryRevision + 1,
                )
            }
            persist()
            installed
        }.fold(
            onSuccess = { CloudStreamInstallResult.Success(it) },
            onFailure = { error ->
                if (error is CancellationException) {
                    // Expected lifecycle/profile/removal cancellation is not a download error.
                    if (activeInstall(key) && installTasks.isCurrent(key, currentCoroutineContext()[Job])) {
                        markInstalling(pluginId, false, null)
                    }
                    throw error
                }
                log.w(error) { "CloudStream plugin installation failed id=$pluginId" }
                if (!activeInstall(key)) throw CancellationException("Profile changed")
                markInstalling(pluginId, false, error.message ?: "Plugin installation failed")
                CloudStreamInstallResult.Error(error.message ?: "Plugin installation failed")
            },
        )
    }

    private suspend fun fetchRepository(
        manifestUrl: String,
        fresh: Boolean = false,
    ): Pair<CloudStreamRepositoryManifest, List<CloudStreamPluginMetadata>> {
        suspend fun fetchText(url: String): String = if (fresh) {
            com.nuvio.app.features.addons.httpGetTextWithHeaders(url, mapOf("Cache-Control" to "no-cache", "Pragma" to "no-cache"))
        } else httpGetText(url)
        var lastManifestError: Throwable? = null
        val manifest = cloudStreamManifestCandidates(manifestUrl).firstNotNullOfOrNull { candidate ->
            runCatching {
                CloudStreamRepositoryParser.parseRepository(candidate, fetchText(candidate))
            }.onFailure { error ->
                lastManifestError = error
                log.w(error) { "CloudStream repository manifest failed url=$candidate" }
            }.getOrNull()
        } ?: throw lastManifestError ?: IllegalStateException("CloudStream repository manifest could not be loaded")
        var loadedListCount = 0
        val lists = manifest.pluginListUrls.mapNotNull { pluginListUrl ->
            runCatching {
                val listPayload = fetchText(pluginListUrl)
                CloudStreamRepositoryParser.parsePluginList(manifest.sourceUrl, pluginListUrl, listPayload)
            }.onSuccess {
                loadedListCount += 1
            }.onFailure { error ->
                log.w(error) { "CloudStream plugin list failed url=$pluginListUrl" }
            }.getOrNull()
        }
        require(loadedListCount > 0) { "CloudStream repository plugin lists could not be loaded" }
        return manifest to CloudStreamRepositoryParser.mergePluginLists(lists)
    }

    private fun cloudStreamManifestCandidates(manifestUrl: String): List<String> {
        val normalized = normalizeCloudStreamRepositoryUrl(manifestUrl)
        val alternate = when {
            "/master/repo.json" in normalized -> normalized.replace("/master/repo.json", "/main/repo.json")
            "/main/repo.json" in normalized -> normalized.replace("/main/repo.json", "/master/repo.json")
            else -> null
        }
        return listOfNotNull(normalized, alternate).distinct()
    }

    private fun applyRepositoryRefresh(
        repository: CloudStreamRepositoryManifest,
        plugins: List<CloudStreamPluginMetadata>,
    ) {
        _uiState.update { current ->
            val previousById = current.plugins.associateBy { it.metadata.id.value }
            val refreshed = plugins.map { metadata ->
                previousById[metadata.id.value]?.copy(
                    metadata = metadata,
                    installedFileHash = previousById[metadata.id.value]?.let { old ->
                        old.installedFileHash ?: old.metadata.fileHash.takeIf { old.installedVersion == old.metadata.version }
                    },
                    compatibility = resolveCompatibility(metadata),
                    enabled = previousById[metadata.id.value]?.enabled == true && metadata.status.canInstall,
                    errorMessage = null,
                ) ?: newPluginItem(metadata)
            }
            current.copy(
                repositories = current.repositories.map { item ->
                    if (item.manifest.sourceUrl == repository.sourceUrl) {
                        CloudStreamRepositoryItem(repository, enabled = item.enabled)
                    } else item
                },
                plugins = (current.plugins.filterNot { it.metadata.repositoryManifestUrl == repository.sourceUrl } + refreshed)
                    .sortedBy { it.metadata.name.lowercase() },
                registryRevision = current.registryRevision + 1,
            )
        }
    }

    private fun newPluginItem(metadata: CloudStreamPluginMetadata): CloudStreamPluginItem =
        CloudStreamPluginItem(
            metadata = metadata,
            compatibility = resolveCompatibility(metadata),
        )

    private fun markInstalling(pluginId: String, installing: Boolean, error: String?) {
        _uiState.update { current ->
            current.copy(
                plugins = current.plugins.map { item ->
                    if (item.metadata.id.value == pluginId) {
                        item.copy(isInstalling = installing, errorMessage = error)
                    } else item
                },
            )
        }
    }

    private fun restoreState(profileId: Int): CloudStreamUiState {
        val payload = CloudStreamPlatformStorage.loadState(profileId) ?: return CloudStreamUiState()
        val stored = runCatching { json.decodeFromString<StoredCloudStreamState>(payload) }
            .onFailure { log.w(it) { "Could not restore CloudStream state" } }
            .getOrNull() ?: return CloudStreamUiState()
        val repositories = stored.repositories.map { repository ->
            val manifestUrl = runCatching { normalizeCloudStreamRepositoryUrl(repository.manifestUrl) }
                .getOrDefault(repository.manifestUrl)
            CloudStreamRepositoryItem(
                manifest = CloudStreamRepositoryManifest(
                    sourceUrl = manifestUrl,
                    name = repository.name,
                    description = repository.description,
                    iconUrl = repository.iconUrl,
                    manifestVersion = repository.manifestVersion,
                    pluginListUrls = repository.pluginListUrls,
                ),
                enabled = repository.enabled,
            )
        }.groupBy { it.manifest.sourceUrl }.values.map { duplicates ->
            duplicates.first().copy(enabled = duplicates.all { it.enabled })
        }
        val disabledRepoUrls = repositories.filterNot { it.enabled }.map { it.manifest.sourceUrl }.toSet()
        val plugins = stored.plugins.map { plugin ->
            val metadata = plugin.toMetadata()
            val legacyStorageKey = CloudStreamPluginId(plugin.repositoryManifestUrl, plugin.internalName).storageKey
            val storageKey = metadata.id.storageKey
            val packageExists = plugin.installedVersion != null && (
                CloudStreamPlatformStorage.packageExists(storageKey) ||
                    (legacyStorageKey != storageKey &&
                        CloudStreamPlatformStorage.migratePackage(legacyStorageKey, storageKey))
                )
            val compatibility = resolveCompatibility(metadata)
            val isRepoEnabled = runCatching { normalizeCloudStreamRepositoryUrl(plugin.repositoryManifestUrl) }
                .getOrDefault(plugin.repositoryManifestUrl) !in disabledRepoUrls
            CloudStreamPluginItem(
                metadata = metadata,
                compatibility = compatibility,
                installedVersion = plugin.installedVersion.takeIf { packageExists },
                installedFileHash = CloudStreamFileHash.parse(plugin.installedFileHash).takeIf { packageExists },
                installedAtEpochMs = plugin.installedAtEpochMs.takeIf { packageExists } ?: 0L,
                enabled = plugin.enabled && isRepoEnabled && packageExists && plugin.verified && compatibility.isRunnable && metadata.status.canInstall,
                verified = plugin.verified && packageExists,
            )
        }
        return CloudStreamUiState(
            repositories = repositories,
            plugins = plugins,
            registryRevision = 1,
            securityWarningAccepted = stored.securityWarningAccepted,
        )
    }

    private fun persist() {
        val current = _uiState.value
        val stored = StoredCloudStreamState(
            repositories = current.repositories.map { item ->
                StoredCloudStreamRepository(
                    manifestUrl = item.manifest.sourceUrl,
                    name = item.manifest.name,
                    description = item.manifest.description,
                    iconUrl = item.manifest.iconUrl,
                    manifestVersion = item.manifest.manifestVersion,
                    pluginListUrls = item.manifest.pluginListUrls,
                    enabled = item.enabled,
                )
            },
            plugins = current.plugins.map { item -> item.toStored() },
            securityWarningAccepted = current.securityWarningAccepted,
        )
        CloudStreamPlatformStorage.saveState(currentProfileId, json.encodeToString(stored))
    }

    private fun CloudStreamPluginItem.toStored(): StoredCloudStreamPlugin = StoredCloudStreamPlugin(
        repositoryManifestUrl = metadata.repositoryManifestUrl,
        packageUrl = metadata.packageUrl,
        status = metadata.status.name,
        availableVersion = metadata.version,
        installedVersion = installedVersion,
        name = metadata.name,
        internalName = metadata.internalName,
        authors = metadata.authors,
        description = metadata.description,
        fileSize = metadata.fileSize,
        projectUrl = metadata.projectUrl,
        language = metadata.language,
        rawTvTypes = metadata.rawTvTypes,
        iconUrl = metadata.iconUrl,
        apiVersion = metadata.apiVersion,
        fileHash = metadata.fileHash?.wireValue,
        installedFileHash = installedFileHash?.wireValue,
        enabled = enabled,
        verified = verified,
        installedAtEpochMs = installedAtEpochMs.takeIf { installedVersion != null } ?: 0L,
    )

    private fun StoredCloudStreamPlugin.toMetadata(): CloudStreamPluginMetadata {
        val normalizedRepositoryUrl = runCatching { normalizeCloudStreamRepositoryUrl(repositoryManifestUrl) }
            .getOrDefault(repositoryManifestUrl)
        return CloudStreamPluginMetadata(
            id = CloudStreamPluginId(normalizedRepositoryUrl, internalName),
            repositoryManifestUrl = normalizedRepositoryUrl,
            packageUrl = packageUrl,
            status = runCatching { CloudStreamPluginStatus.valueOf(status) }
                .getOrDefault(CloudStreamPluginStatus.Unknown),
            version = availableVersion,
            name = name,
            internalName = internalName,
            authors = authors,
            description = description,
            fileSize = fileSize,
            projectUrl = projectUrl,
            language = language,
            tvTypes = rawTvTypes.map(CloudStreamTvType::fromWireValue).distinct(),
            rawTvTypes = rawTvTypes,
            iconUrl = iconUrl,
            apiVersion = apiVersion,
            fileHash = CloudStreamFileHash.parse(fileHash),
        )
    }

    private fun registryKey(state: CloudStreamUiState = _uiState.value): String =
        "$currentProfileId|${installGeneration.value}|${state.registryRevision}"

    private fun <T> unavailable(providerId: String, reason: String): Result<T> {
        Observability.event("cloudstream", "provider-rejected", "WARN",
            mapOf("pluginFingerprint" to providerId.hashCode().toLong()), code = reason)
        return Result.failure(CloudStreamProviderUnavailable(reason))
    }

    private fun resolveCompatibility(metadata: CloudStreamPluginMetadata): CloudStreamCompatibility =
        CloudStreamCompatibilityResolver.resolve(
            metadata = metadata,
            supportsAndroidDex = CloudStreamPlatformRuntime.supportsAndroidDex,
        )

    private suspend fun <T> providerResult(
        providerId: String,
        route: String? = null,
        block: suspend CloudStreamProvider.() -> T,
    ): Result<T> {
        initialize()
        val state = _uiState.value
        val resolvedId = state.canonicalProviderId(providerId)
        if (resolvedId != providerId) Observability.event("cloudstream", "provider-id-canonicalized", "INFO")
        state.providerRejection(resolvedId)?.let { return unavailable(providerId, it) }
        val revisionKey = registryKey(state)
        val started = currentEpochMillis()
        return runCatching {
            val plugin = state.plugins.firstOrNull { it.metadata.id.value == resolvedId }
                ?: error("CloudStream plugin was not found")
            val adapter = CloudStreamProviderRegistry.find(resolvedId)
            // Existing adapter bookmarks still carry plain data. New Android searches
            // and encoded native routes execute the installed extension directly.
            val nativeRoute = route?.startsWith("nuvio-cs-api:") == true ||
                route?.let { decodeLanguageVariants(it) }?.any { (_, data) -> data.startsWith("nuvio-cs-api:") } == true
            val legacy = adapter != null && route != null && !nativeRoute
            val native = if (!legacy) CloudStreamPlatformRuntime.provider(plugin) else null
            val provider = if (legacy) adapter else native ?: adapter.takeUnless { nativeRoute }
            if (provider == null) throw CloudStreamProviderUnavailable(
                if (plugin.compatibility.runtimeKind == CloudStreamRuntimeKind.AndroidDex) "native-no-runnable-mainapi"
                else "provider-adapter-missing")
            if (revisionKey != registryKey()) throw CloudStreamProviderUnavailable("registry-changed")
            provider.block().also {
                if (revisionKey != registryKey()) throw CloudStreamProviderUnavailable("registry-changed")
            }
        }
            .onSuccess { Observability.event("cloudstream", "provider-complete", "DEBUG", mapOf("durationMs" to currentEpochMillis() - started)) }
            .onFailure {
                if (it is Error && (it::class.simpleName == "OutOfMemoryError" || it::class.simpleName == "ThreadDeath")) throw it
                if (it is CancellationException) {
                    currentCoroutineContext().ensureActive()
                }
                Observability.event("cloudstream", "provider-failure", "WARN",
                    mapOf("durationMs" to currentEpochMillis() - started, "pluginFingerprint" to resolvedId.hashCode().toLong()),
                    (it as? CloudStreamProviderUnavailable)?.reason ?: (it.cause ?: it)::class.simpleName)
                log.w(it) { "CloudStream provider request failed id=$providerId" }
            }
    }

    internal suspend fun resolveNativeRepositoryInput(rawUrl: String): String? =
        try {
            resolveCloudStreamRepositoryInput(rawUrl)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    private suspend fun resolveCloudStreamRepositoryInput(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val expanded = when {
            trimmed.startsWith("!", ignoreCase = false) ->
                resolveCloudStreamShortLink("https://py.md/${trimmed.removePrefix("!")}")
            trimmed.matches(Regex("^[a-zA-Z0-9!_-]+$")) ->
                resolveCloudStreamShortLink("https://cutt.ly/$trimmed")
            else -> trimmed
        }
        return normalizeCloudStreamRepositoryUrl(expanded)
    }

    private suspend fun resolveCloudStreamShortLink(url: String): String {
        val response = httpRequestRaw(
            method = "GET",
            url = url,
            headers = emptyMap(),
            body = "",
            followRedirects = false,
        )
        val location = response.headers["location"]?.substringBefore(',')?.trim()
        require(!location.isNullOrBlank()) { "CloudStream short repository link did not redirect" }
        require(!location.startsWith("https://py.md/404") && !location.startsWith("https://cutt.ly/404")) {
            "CloudStream short repository link was not found"
        }
        return location
    }
}
