package com.nuvio.app.features.library

import co.touchlab.kermit.Logger
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.tracking.ensureTrackingProvidersRegistered
import com.nuvio.app.features.addons.ADDON_LIBRARY_RESOURCE
import com.nuvio.app.features.addons.AddonEventDispatcher
import com.nuvio.app.features.addons.AddonLibraryAction
import com.nuvio.app.features.library.sync.LibrarySyncAdapter
import com.nuvio.app.features.library.sync.SupabaseLibrarySyncAdapter
import com.nuvio.app.features.library.sync.consumeCursorPages
import com.nuvio.app.features.library.sync.libraryDeltaPageSize
import com.nuvio.app.features.library.sync.librarySnapshotPageSize
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.core.poster.CustomPosterUrlRepository
import com.nuvio.app.features.servers.ServerItemRef
import com.nuvio.app.features.tracking.TrackingLibraryProvider
import com.nuvio.app.features.tracking.TrackingLibraryTab
import com.nuvio.app.features.tracking.TrackingLibraryTabKind
import com.nuvio.app.features.tracking.TrackingMembershipApplyResult
import com.nuvio.app.features.tracking.TrackingMembershipResolution
import com.nuvio.app.features.tracking.TrackingProviderId
import com.nuvio.app.features.tracking.TrackingProviderRegistry
import com.nuvio.app.features.tracking.TrackingRefreshIntent
import com.nuvio.app.features.tracking.TrackingSettingsRepository
import com.nuvio.app.features.tracking.supportsContentType
import com.nuvio.app.features.tracking.effectiveLibrarySourceMode as resolveEffectiveLibrarySourceMode
import com.nuvio.app.features.tracking.providerId
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.library_local_tab_title
import nuvio.composeapp.generated.resources.library_server_title_unsupported
import nuvio.composeapp.generated.resources.library_other
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

object LibraryRepository {
    private const val pushDebounceMs = 500L

    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val log = Logger.withTag("LibraryRepository")

    private val _uiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    private val _membershipItems = MutableStateFlow<List<LibraryItem>>(emptyList())
    val membershipItems: StateFlow<List<LibraryItem>> = _membershipItems.asStateFlow()
    private val _posterMemberships = MutableStateFlow(LibraryMembershipIndex())
    val posterMemberships: StateFlow<LibraryMembershipIndex> = _posterMemberships.asStateFlow()

    private var derivedFolderProfile: Int = -1
    private var derivedFolderSections: List<LibrarySection> = emptyList()
    internal fun setDerivedFolderSections(profileId: Int, sections: List<LibrarySection>) {
        synchronized(membershipPublishLock) {
            if (profileId != ProfileRepository.activeProfileId) return
            derivedFolderProfile = profileId
            derivedFolderSections = sections
        }
        publish()
    }
    private val membershipPublishLock = SynchronizedObject()
    private val folderMembershipLock = SynchronizedObject()
    private val folderMembershipCache = LibraryFolderMembershipCache()
    private var folderMembershipProfile: Int? = null

    private val localState = LibraryLocalState()
    private val loadLock = SynchronizedObject()
    private val nuvioSyncMutex = Mutex()
    private val persistenceLock = SynchronizedObject()
    private val lastPersistedRevisionByProfile = mutableMapOf<Int, Long>()
    internal var syncAdapter: LibrarySyncAdapter = SupabaseLibrarySyncAdapter

    init {
        syncScope.launch {
            com.nuvio.app.features.collection.CollectionRepository.collections.collectLatest { publish() }
        }
        ensureTrackingProvidersRegistered()
        syncScope.launch {
            TrackingProviderRegistry.connectedProviderIds.collectLatest {
                TrackingProviderRegistry.connectedLibraryProviders().forEach(TrackingLibraryProvider::prepare)
                activeLibraryProvider()?.let { provider ->
                    refreshLibraryProvider(
                        provider = provider,
                        reason = "connection state change",
                        intent = provider.connectionRefreshIntent,
                    )
                }
                publish()
            }
        }
        syncScope.launch {
            TrackingSettingsRepository.uiState
                .map { it.librarySourceMode }
                .distinctUntilChanged()
                .collectLatest {
                    publish()
                    activeLibraryProvider()?.let { provider ->
                        provider.prepare()
                        refreshLibraryProviderAsync(provider)
                    }
                }
        }
        TrackingProviderRegistry.libraryProviders().forEach { provider ->
            syncScope.launch {
                provider.changes.collectLatest {
                    if (TrackingProviderRegistry.isAuthenticated(provider.providerId)) {
                        publish()
                    }
                }
            }
        }
        syncScope.launch {
            kotlinx.coroutines.flow.combine(
                CustomPosterUrlRepository.pattern,
                CustomPosterUrlRepository.enabledScreens
            ) { _, _ -> Unit }
                .distinctUntilChanged()
                .drop(1)
                .collectLatest { publish() }
        }
    }

    fun ensureLoaded() {
        com.nuvio.app.features.collection.CollectionRepository.initialize()
        ensureFolderMembershipsLoaded()
        ensureTrackingProvidersRegistered()
        TrackingProviderRegistry.ensureLoaded()
        TrackingSettingsRepository.ensureLoaded()
        TrackingProviderRegistry.libraryProviders().forEach(TrackingLibraryProvider::ensureLoaded)
        while (true) {
            val activeProfileId = ProfileRepository.activeProfileId
            val snapshot = localState.snapshot()
            if (snapshot.hasLoaded && snapshot.token.profileId == activeProfileId) break
            loadFromDisk(activeProfileId)
        }
        TrackingProviderRegistry.connectedLibraryProviders().forEach(TrackingLibraryProvider::prepare)
        activeLibraryProvider()?.let(::refreshLibraryProviderAsync)
    }

    fun onProfileChanged(profileId: Int) {
        _posterMemberships.value = LibraryMembershipIndex()
        _membershipItems.value = emptyList()
        ensureFolderMembershipsLoaded()
        val current = localState.snapshot()
        if (profileId == current.token.profileId && current.hasLoaded) return

        if (!loadFromDisk(profileId)) return
        TrackingProviderRegistry.libraryProviders().forEach(TrackingLibraryProvider::onProfileChanged)
        TrackingProviderRegistry.connectedLibraryProviders().forEach(TrackingLibraryProvider::prepare)
        activeLibraryProvider()?.let(::refreshLibraryProviderAsync)
    }

    fun clearLocalState() {
        synchronized(folderMembershipLock) {
            folderMembershipCache.clear()
            folderMembershipProfile = null
        }
        val transition = synchronized(loadLock) { localState.reset() }
        transition.detachedPushJob?.cancel()
        TrackingProviderRegistry.libraryProviders().forEach(TrackingLibraryProvider::clearLocalState)
        _uiState.value = LibraryUiState()
        _posterMemberships.value = LibraryMembershipIndex()
        _membershipItems.value = emptyList()
    }

    internal fun runAccountStorageWipe(wipeStorage: () -> Unit) {
        synchronized(loadLock) {
            val transition = localState.reset()
            transition.detachedPushJob?.cancel()
            synchronized(persistenceLock) {
                try {
                    wipeStorage()
                } finally {
                    lastPersistedRevisionByProfile.clear()
                }
            }
        }
    }

    private fun loadFromDisk(profileId: Int): Boolean {
        var shouldPublish = false
        val loaded = synchronized(loadLock) {
            if (ProfileRepository.activeProfileId != profileId) return@synchronized false
            val current = localState.snapshot()
            if (current.hasLoaded && current.token.profileId == profileId) {
                return@synchronized true
            }

            val transition = localState.beginProfileLoad(profileId)
            transition.detachedPushJob?.cancel()
            shouldPublish = completeLoadFromDisk(transition.snapshot.token)
            shouldPublish
        }
        if (shouldPublish) publish()
        return loaded
    }

    private fun completeLoadFromDisk(token: LibraryProfileToken): Boolean {
        val payload = LibraryStorage.loadPayload(token.profileId).orEmpty().trim()
        val storedPayload = if (payload.isNotEmpty()) {
            LibraryStoragePayloadCodec.decode(payload)
        } else {
            StoredLibraryPayload()
        }

        return localState.completeProfileLoad(
            token = token,
            activeProfileId = ProfileRepository.activeProfileId,
            items = storedPayload.items,
            deltaCursorEventId = storedPayload.deltaCursorEventId,
            deltaInitialized = storedPayload.deltaInitialized,
            pendingUpsertKeys = storedPayload.pendingUpsertKeys,
            pendingDeleteKeys = storedPayload.pendingDeleteKeys,
            categoryOverridesByKey = storedPayload.localCategoryOverridesByKey,
        ) != null
    }

    suspend fun pullFromServer(
        profileId: Int,
        refreshIntent: TrackingRefreshIntent = TrackingRefreshIntent.AUTOMATIC,
    ) {
        val operationToken = activeOperationToken(profileId) ?: run {
            log.d { "Skipping library pull for inactive profile $profileId" }
            return
        }

        activeLibraryProvider()?.let { provider ->
            refreshLibraryProvider(
                provider = provider,
                reason = "explicit pull",
                intent = refreshIntent,
            )
            if (!isActiveOperation(operationToken)) return
            publish()
            return
        }

        nuvioSyncMutex.withLock {
            val serializedToken = activeOperationToken(profileId) ?: return@withLock
            val pullSnapshot = localState.markPullStarted(serializedToken) ?: return@withLock

            try {
                if (!pullSnapshot.deltaInitialized) {
                    val cursorBeforeSnapshot = syncAdapter.getDeltaCursor(profileId)
                    val serverItems = syncAdapter.pullSnapshot(
                        profileId = profileId,
                        pageSize = librarySnapshotPageSize,
                    )
                    val applyResult = localState.applyServerItems(
                        pullSnapshot = pullSnapshot,
                        serverItems = serverItems,
                        cursorEventId = cursorBeforeSnapshot,
                    ) ?: return@withLock
                    persist(applyResult.snapshot)
                    publish()
                    if (applyResult.preservedLocalItems) {
                        log.i {
                            "Merged pending local library changes during snapshot bootstrap " +
                                "profile=$profileId items=${applyResult.snapshot.items.size}"
                        }
                    }
                }
                pullLibraryDelta(serializedToken, profileId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                log.e(error) { "Failed to pull library from server" }
            }
        }
    }

    private suspend fun pullLibraryDelta(
        token: LibraryProfileToken,
        profileId: Int,
    ) {
        val initialSnapshot = localState.snapshot()
        if (initialSnapshot.token != token) return
        consumeCursorPages(
            initialCursor = initialSnapshot.deltaCursorEventId,
            pageSize = libraryDeltaPageSize,
            fetchPage = { cursor, limit ->
                if (isActiveOperation(token)) {
                    syncAdapter.pullDelta(
                        profileId = profileId,
                        sinceEventId = cursor,
                        limit = limit,
                    )
                } else {
                    emptyList()
                }
            },
            applyPage = { events, _ ->
                if (!isActiveOperation(token)) {
                    null
                } else {
                    localState.applyDeltaEvents(token, events)?.also { snapshot ->
                        persist(snapshot)
                        publish()
                    }?.deltaCursorEventId
                }
            },
        )
    }

    private fun activeOperationToken(profileId: Int): LibraryProfileToken? {
        if (ProfileRepository.activeProfileId != profileId) return null
        if (!loadFromDisk(profileId)) return null
        return localState.currentTokenIfLoaded(profileId)
            ?.takeIf { ProfileRepository.activeProfileId == profileId }
    }

    private fun isActiveOperation(token: LibraryProfileToken): Boolean =
        localState.isCurrent(token) && ProfileRepository.activeProfileId == token.profileId

    suspend fun toggleSaved(
        item: LibraryItem,
        confirmedRemovalProviders: Set<TrackingProviderId> = emptySet(),
    ): TrackingMembershipApplyResult = withAddonLibraryEvent(item.id, item.type) {
        toggleSavedInternal(item, confirmedRemovalProviders)
    }

    private suspend fun toggleSavedInternal(
        item: LibraryItem,
        confirmedRemovalProviders: Set<TrackingProviderId>,
    ): TrackingMembershipApplyResult {
        ensureLoaded()

        activeLibraryProvider()?.let { provider ->
            if (item.isServerItem) throw IllegalStateException(getString(Res.string.library_server_title_unsupported))
            val providerMembership = provider.membership(item)
            val desiredMembership = provider.toggledDefaultMembership(providerMembership)
            log.i {
                "toggleSaved routed to ${provider.providerId.storageId} library source " +
                    "item=${item.id} type=${item.type} profile=${localState.snapshot().token.profileId}"
            }
            return applyMembershipChanges(
                item = item,
                desiredMembership = desiredMembership,
                confirmedRemovalProviders = confirmedRemovalProviders,
                targetProviderIds = setOf(provider.providerId),
                updateLocal = false,
            )
        }

        return toggleLocalSavedInternal(item)
    }

    fun toggleLocalSaved(item: LibraryItem) {
        ensureLoaded()
        withAddonLibraryEvent(item.id, item.type) {
            toggleLocalSavedInternal(item)
        }
    }

    private fun toggleLocalSavedInternal(item: LibraryItem): TrackingMembershipApplyResult {
        val defaultKeys = item.listKeys.takeIf { it.any(LocalLibraryCategory.allKeys::contains) }
            ?: setOf(LocalLibraryCategory.PLAN_TO_WATCH.key)
        val result = localState.toggle(
            item.copy(
                listKeys = defaultKeys,
                savedAtEpochMs = LibraryClock.nowEpochMs(),
            ),
        )
        if (result.isSaved) {
            log.i {
                "Saving local library item item=${item.id} type=${item.type} " +
                    "profile=${result.snapshot.token.profileId}"
            }
        } else {
            log.i {
                "Removing local library item id=${item.id} type=${item.type} " +
                    "profile=${result.snapshot.token.profileId}"
            }
        }
        persist(result.snapshot)
        publish()
        pushToServer(result.snapshot)
        return TrackingMembershipApplyResult()
    }

    fun save(item: LibraryItem) {
        ensureLoaded()
        val snapshot = localState.upsert(item.copy(savedAtEpochMs = LibraryClock.nowEpochMs()))
        log.i {
            "Saving local library item item=${item.id} type=${item.type} profile=${snapshot.token.profileId}"
        }
        persist(snapshot)
        publish()
        pushToServer(snapshot)
    }

    fun remove(id: String) {
        ensureLoaded()
        val removedType = if (AddonEventDispatcher.hasEnabledAddonFor(ADDON_LIBRARY_RESOURCE)) savedItem(id)?.type else null
        val result = localState.removeById(id)
        if (result.affectedCount > 0) {
            removedType?.let { type ->
                AddonEventDispatcher.library(type = type, id = id, action = AddonLibraryAction.LIBRARY_REMOVE)
            }
            log.i {
                "Removing local library item id=$id profile=${result.snapshot.token.profileId} " +
                    "removed=${result.affectedCount}"
            }
            persist(result.snapshot)
            publish()
            pushToServer(result.snapshot)
        }
    }

    /** Typed removal for shared poster actions: IDs alone may collide across media types. */
    fun removeLocal(item: LibraryItem) = withAddonLibraryEvent(item.id, item.type) { remove(item.id, item.type) }

    private fun remove(id: String, type: String) {
        ensureLoaded()
        val result = localState.remove(id, type)
        if (result.affectedCount > 0) {
            log.i {
                "Removing local library item id=$id type=$type profile=${result.snapshot.token.profileId}"
            }
            persist(result.snapshot)
            publish()
            pushToServer(result.snapshot)
        }
    }

    fun isSaved(id: String, type: String? = null): Boolean {
        ensureLoaded()

        activeLibraryProvider()?.let { provider -> return provider.contains(id, type) }

        return if (type != null) {
            localState.contains(id, type)
        } else {
            localState.containsId(id)
        }
    }

    fun savedItem(id: String, type: String? = null): LibraryItem? {
        ensureLoaded()

        activeLibraryProvider()?.let { provider -> return provider.find(id) }

        return if (type != null) {
            localState.find(id, type) ?: localState.findById(id)
        } else {
            localState.findById(id)
        }
    }

    fun findSavedItem(id: String, type: String): LibraryItem? {
        ensureLoaded()
        return localState.find(id, type)
    }

    fun findOtherDuplicateCandidates(candidate: LibraryItem): List<LibraryItem> =
        findDuplicateCandidates(candidate).filterNot { existing ->
            existing.id.trim() == candidate.id.trim() &&
                existing.type.trim().equals(candidate.type.trim(), ignoreCase = true)
        }

    fun findDuplicateCandidates(candidate: LibraryItem): List<LibraryItem> {
        ensureLoaded()
        return localState.snapshot().items.filter { existing ->
            isPotentialDuplicateLibraryTitle(existing, candidate)
        }
    }

    fun libraryListTabs(item: LibraryItem? = null): List<TrackingLibraryTab> =
        (localLibraryCategoryTabs() +
            TrackingProviderRegistry.connectedLibraryProviders()
                .flatMap { provider -> provider.snapshot().tabs }
            ).filter { tab ->
            item == null || (
                tab.supportsContentType(item.type) &&
                    (!item.isServerItem || tab.providerId == null)
                )
        }

    internal fun listManagementContext(): LibraryManagementContext? {
        val source = effectiveLibrarySourceMode()
        val provider = activeLibraryProvider(source) ?: return null
        if (provider.listManager == null) return null
        val account = TrackingProviderRegistry.authProvider(provider.providerId) ?: return null
        return LibraryManagementContext(ProfileRepository.activeProfileId, source, account.accountGeneration)
    }

    internal fun listManager(context: LibraryManagementContext): com.nuvio.app.features.tracking.TrackingListManager {
        check(context == listManagementContext()) { "Library account changed" }
        return requireNotNull(activeLibraryProvider(context.source)?.listManager)
    }

    suspend fun getMembershipSnapshot(item: LibraryItem): Map<String, Boolean> {
        ensureLoaded()
        val existingLocal = localState.find(item.id, item.type)
        val activeLocalKeys = existingLocal?.effectiveLocalCategoryKeys().orEmpty()
        val memberships = linkedMapOf<String, Boolean>()
        LocalLibraryCategory.entries.forEach { category ->
            memberships[category.key] = category.key in activeLocalKeys
        }
        memberships[LOCAL_LIBRARY_LIST_KEY] = existingLocal != null
        if (!item.isServerItem) {
            TrackingProviderRegistry.connectedLibraryProviders().forEach { provider ->
                memberships += provider.membership(item)
            }
        }
        return memberships
    }

    suspend fun applyMembershipChanges(
        item: LibraryItem,
        desiredMembership: Map<String, Boolean>,
        confirmedRemovalProviders: Set<TrackingProviderId> = emptySet(),
        duplicateResolution: DuplicateLibraryResolution? = null,
    ): TrackingMembershipApplyResult = withAddonLibraryEvent(item.id, item.type) {
        applyMembershipChanges(
            item = item,
            desiredMembership = desiredMembership,
            confirmedRemovalProviders = confirmedRemovalProviders,
            targetProviderIds = null,
            updateLocal = true,
            duplicateResolution = duplicateResolution,
        )
    }

    private inline fun <T> withAddonLibraryEvent(id: String, type: String, mutation: () -> T): T {
        if (!AddonEventDispatcher.hasEnabledAddonFor(ADDON_LIBRARY_RESOURCE)) return mutation()
        val wasSaved = isSaved(id, type)
        val result = mutation()
        val isSavedNow = isSaved(id, type)
        if (wasSaved != isSavedNow) {
            AddonEventDispatcher.library(
                type = type,
                id = id,
                action = if (isSavedNow) AddonLibraryAction.LIBRARY_ADD else AddonLibraryAction.LIBRARY_REMOVE,
            )
        }
        return result
    }

    private suspend fun applyMembershipChanges(
        item: LibraryItem,
        desiredMembership: Map<String, Boolean>,
        confirmedRemovalProviders: Set<TrackingProviderId>,
        targetProviderIds: Set<TrackingProviderId>?,
        updateLocal: Boolean,
        duplicateResolution: DuplicateLibraryResolution? = null,
    ): TrackingMembershipApplyResult {
        ensureLoaded()
        val requestedCategoryKeys = LocalLibraryCategory.entries
            .filter { desiredMembership[it.key] == true }
            .mapTo(linkedSetOf()) { it.key }
        val legacyLocalDesired = desiredMembership[LOCAL_LIBRARY_LIST_KEY] == true &&
            desiredMembership.keys.none(LocalLibraryCategory.allKeys::contains)
        val effectiveLocalKeys = when {
            requestedCategoryKeys.isNotEmpty() -> requestedCategoryKeys
            legacyLocalDesired -> localState.find(item.id, item.type)?.effectiveLocalCategoryKeys()
                ?: setOf(LocalLibraryCategory.PLAN_TO_WATCH.key)
            else -> emptySet()
        }
        val localDesired = effectiveLocalKeys.isNotEmpty()
        val currentlyInLocal = localState.contains(item.id, item.type)
        val profileId = localState.snapshot().token.profileId
        val requestedChanges = TrackingProviderRegistry.connectedLibraryProviders()
            .filter { provider -> targetProviderIds == null || provider.providerId in targetProviderIds }
            .mapNotNull { provider ->
                val providerListKeys = provider.snapshot().tabs.mapTo(mutableSetOf(), TrackingLibraryTab::key)
                val providerMembership = desiredMembership.filterKeys(providerListKeys::contains)
                providerMembership.takeIf { membership -> membership.isNotEmpty() }?.let { membership ->
                    provider to membership
                }
            }
        if (item.isServerItem && requestedChanges.any { (_, membership) -> membership.values.any { it } }) {
            throw IllegalStateException(getString(Res.string.library_server_title_unsupported))
        }
        val providerChanges = if (item.isServerItem) emptyList() else requestedChanges
        val requiredConfirmations = providerChanges.mapNotNull { (provider, providerMembership) ->
            provider.membershipRemovalConfirmation(item, providerMembership)
                ?.takeUnless { confirmation -> confirmation.providerId in confirmedRemovalProviders }
        }
        log.i {
            "Applying library membership item=${item.id} type=${item.type} profile=$profileId " +
                "localDesired=$localDesired currentlyInLocal=$currentlyInLocal " +
                "connectedProviders=${TrackingProviderRegistry.connectedProviderIdsSnapshot()}"
        }
        if (requiredConfirmations.isNotEmpty()) {
            return TrackingMembershipApplyResult(
                requiredRemovalConfirmations = requiredConfirmations,
            )
        }
        if (updateLocal) {
            if (localDesired) {
                val existingSameItem = localState.find(item.id, item.type)
                val otherDuplicates = findOtherDuplicateCandidates(item)
                val normalizedRequestedKeys = normalizeLocalCategoryKeys(effectiveLocalKeys)
                when (duplicateResolution) {
                    DuplicateLibraryResolution.REPLACE -> {
                        otherDuplicates.forEach { dup -> remove(dup.id, dup.type) }
                        save(
                            mergeLibraryItemPreservingLocalMetadata(
                                existing = existingSameItem,
                                incoming = item,
                                explicitListKeys = normalizedRequestedKeys,
                            ),
                        )
                    }
                    DuplicateLibraryResolution.ADD -> {
                        if (existingSameItem != null) {
                            // Updating an existing item's category replaces its watch status cleanly
                            // rather than unioning stale `local:plan_to_watch` back in.
                            save(
                                mergeLibraryItemPreservingLocalMetadata(
                                    existing = existingSameItem,
                                    incoming = item,
                                    explicitListKeys = normalizedRequestedKeys,
                                ),
                            )
                        } else {
                            val allowDupFlag = if (otherDuplicates.isNotEmpty()) {
                                setOf(LOCAL_ALLOW_DUPLICATE_MARKER)
                            } else {
                                emptySet()
                            }
                            save(
                                mergeLibraryItemPreservingLocalMetadata(
                                    existing = null,
                                    incoming = item,
                                    explicitListKeys = normalizedRequestedKeys + allowDupFlag,
                                ),
                            )
                        }
                    }
                    null -> {
                        if (existingSameItem == null) {
                            otherDuplicates
                                .filterNot { LOCAL_ALLOW_DUPLICATE_MARKER in it.listKeys }
                                .forEach { dup -> remove(dup.id, dup.type) }
                        }
                        save(
                            mergeLibraryItemPreservingLocalMetadata(
                                existing = existingSameItem,
                                incoming = item,
                                explicitListKeys = normalizedRequestedKeys,
                            ),
                        )
                    }
                }
            } else if (currentlyInLocal) {
                remove(item.id, item.type)
            }
        }

        var firstFailure: Throwable? = null
        val resolutions = mutableListOf<TrackingMembershipResolution>()
        providerChanges.forEach { (provider, providerMembership) ->
            try {
                provider.applyMembership(
                    profileId = profileId,
                    item = item,
                    desiredMembership = providerMembership,
                    destructiveRemovalConfirmed = provider.providerId in confirmedRemovalProviders,
                )?.let(resolutions::add)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (firstFailure == null) firstFailure = error
                log.e(error) { "Failed to update ${provider.providerId.storageId} library membership" }
            }
        }
        publish()
        firstFailure?.let { throw it }
        return TrackingMembershipApplyResult(resolutions = resolutions)
    }

    suspend fun removeFromList(
        item: LibraryItem,
        listKey: String,
        confirmedRemovalProviders: Set<TrackingProviderId> = emptySet(),
    ): TrackingMembershipApplyResult = withAddonLibraryEvent(item.id, item.type) {
        removeFromListInternal(item, listKey, confirmedRemovalProviders)
    }

    private suspend fun removeFromListInternal(
        item: LibraryItem,
        listKey: String,
        confirmedRemovalProviders: Set<TrackingProviderId>,
    ): TrackingMembershipApplyResult {
        ensureLoaded()
        val isLocalKey = listKey == LOCAL_LIBRARY_LIST_KEY || listKey in LocalLibraryCategory.allKeys
        val targetProvider = TrackingProviderRegistry.connectedLibraryProviders()
            .firstOrNull { provider -> provider.snapshot().tabs.any { tab -> tab.key == listKey } }
        val currentMembership = if (isLocalKey) {
            if (listKey == LOCAL_LIBRARY_LIST_KEY) {
                LocalLibraryCategory.allKeys.associateWith { false }
            } else {
                val activeKeys = localState.find(item.id, item.type)?.effectiveLocalCategoryKeys().orEmpty()
                LocalLibraryCategory.allKeys.associateWith { it in activeKeys }
            }
        } else {
            targetProvider?.membership(item).orEmpty()
        }
        val desiredMembership = libraryMembershipWithRemovedList(
            currentMembership = currentMembership,
            listKey = listKey,
        )
        return applyMembershipChanges(
            item = item,
            desiredMembership = desiredMembership,
            confirmedRemovalProviders = confirmedRemovalProviders,
            targetProviderIds = targetProvider?.let { provider -> setOf(provider.providerId) }.orEmpty(),
            updateLocal = isLocalKey,
        )
    }

    private fun pushToServer(
        snapshot: LibraryLocalSnapshot,
        delayMs: Long = pushDebounceMs,
    ) {
        if (!snapshot.hasPendingPush) return
        val authState = AuthRepository.state.value
        val profileId = snapshot.token.profileId
        if (authState !is AuthState.Authenticated) {
            log.w { "Skipping library push: auth state is ${authState::class.simpleName} profile=$profileId" }
            return
        }
        if (authState.isAnonymous) {
            log.w { "Skipping library push: anonymous auth user=${authState.userId} profile=$profileId" }
            return
        }
        val pushJob = syncScope.launch(start = CoroutineStart.LAZY) {
            delay(delayMs)
            nuvioSyncMutex.withLock {
                if (!localState.isCurrent(snapshot)) {
                    val current = localState.snapshot()
                    log.d {
                        "Skipping stale debounced library push scheduled=${snapshot.token} " +
                            "current=${current.token} scheduledRevision=${snapshot.revision} " +
                            "currentRevision=${current.revision}"
                    }
                    return@withLock
                }
                val currentAuthState = AuthRepository.state.value
                if (currentAuthState !is AuthState.Authenticated || currentAuthState.isAnonymous) {
                    return@withLock
                }
                runCatching {
                    val itemsByKey = snapshot.items.associateBy { item ->
                        libraryItemKey(item.id, item.type)
                    }
                    val upsertItems = snapshot.pendingUpsertKeys.mapNotNull { key ->
                        itemsByKey[libraryItemKey(key.contentId, key.contentType)]
                    }.filterNot { ServerItemRef.isServerId(it.id) }
                    syncAdapter.pushItems(profileId, upsertItems)
                    syncAdapter.deleteItems(profileId, snapshot.pendingDeleteKeys.filterNot { ServerItemRef.isServerId(it.contentId) })
                    localState.markPushCompleted(snapshot)?.let(::persist)
                    log.i {
                        "Library delta push completed profile=$profileId " +
                            "upserts=${upsertItems.size} deletes=${snapshot.pendingDeleteKeys.size}"
                    }
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    log.e(error) {
                        "Failed to push library delta profile=$profileId " +
                            "upserts=${snapshot.pendingUpsertKeys.size} deletes=${snapshot.pendingDeleteKeys.size}"
                    }
                }
            }
        }
        pushJob.invokeOnCompletion { localState.clearPushJob(pushJob) }

        val installResult = localState.installPushJob(snapshot, pushJob)
        if (!installResult.installed) {
            pushJob.cancel()
            return
        }
        installResult.detachedPushJob?.cancel()
        pushJob.start()
    }

    private fun ensureFolderMembershipsLoaded() {
        synchronized(folderMembershipLock) {
            val profileId = ProfileRepository.activeProfileId
            if (folderMembershipProfile == profileId) return
            folderMembershipCache.decode(com.nuvio.app.features.collection.CollectionStorage.loadMembershipPayload(profileId))
            folderMembershipProfile = profileId
        }
    }

    /** Called by existing catalogue fetchers after a successful response, never from a poster. */
    internal fun recordFolderMemberships(
        profileId: Int,
        collectionId: String,
        folderId: String,
        source: com.nuvio.app.features.collection.CollectionSource,
        items: List<com.nuvio.app.features.home.MetaPreview>,
        reset: Boolean,
    ) {
        if (profileId != ProfileRepository.activeProfileId) return
        ensureFolderMembershipsLoaded()
        synchronized(folderMembershipLock) {
            if (profileId != ProfileRepository.activeProfileId || folderMembershipProfile != profileId) return
            val collections = com.nuvio.app.features.collection.CollectionRepository.collections.value
            val folder = collections.firstOrNull { it.id == collectionId }?.folders?.firstOrNull { it.id == folderId }
            if (source !in folder?.resolvedSources.orEmpty()) return
            folderMembershipCache.retainValid(collections)
            folderMembershipCache.record(collectionId, folderId, source, items, reset)
            com.nuvio.app.features.collection.CollectionStorage.saveMembershipPayload(profileId, folderMembershipCache.encode())
        }
        publish()
    }

    private fun publish() {
        val localSnapshot = localState.snapshot()
        synchronized(membershipPublishLock) {
            val allProviderSnapshots = TrackingProviderRegistry.connectedLibraryProviders().map { it.snapshot() }
            val membershipIndex = LibraryMembershipIndex.build(
                localItems = localSnapshot.items,
                localTabs = localLibraryCategoryTabs(),
                providers = allProviderSnapshots,
                extraSections = synchronized(folderMembershipLock) {
                    if (folderMembershipProfile == localSnapshot.token.profileId &&
                        folderMembershipProfile == ProfileRepository.activeProfileId) {
                        folderMembershipCache.sections(com.nuvio.app.features.collection.CollectionRepository.collections.value)
                    } else emptyList()
                } + if (derivedFolderProfile == localSnapshot.token.profileId) derivedFolderSections else emptyList(),
            )
            localState.runIfCurrent(localSnapshot) {
                if (localSnapshot.token.profileId == ProfileRepository.activeProfileId) {
                    _posterMemberships.value = membershipIndex
                    _membershipItems.value = localSnapshot.items + allProviderSnapshots.flatMap { it.items }
                }
            }
        }
        val sourceMode = effectiveLibrarySourceMode()
        activeLibraryProvider(sourceMode)?.let { provider ->
            val providerSnapshot = provider.snapshot()
            val newUiState = LibraryUiState(
                sourceMode = sourceMode,
                items = providerSnapshot.items,
                sections = providerSnapshot.sections,
                isLoaded = providerSnapshot.hasLoaded,
                isLoading = providerSnapshot.isLoading,
                errorMessage = providerSnapshot.errorMessage,
            )
            localState.runIfTokenCurrent(localSnapshot.token) {
                _uiState.value = newUiState
            }
            return
        }

        val sortedRawItems = localSnapshot.items
            .sortedByDescending { it.savedAtEpochMs }
        val seenTitleBuckets = HashSet<String>()
        val items = buildList {
            for (entry in sortedRawItems) {
                if (LOCAL_ALLOW_DUPLICATE_MARKER in entry.listKeys) {
                    add(entry)
                    continue
                }
                val normTitle = normalizeLibraryTitleForDedup(entry.name)
                val dedupBucket = if (normTitle.isNotBlank()) {
                    "${entry.type.trim().lowercase().let { if (it == "movie" || it == "film") "movie" else "ep" }}::$normTitle"
                } else {
                    "id::${entry.type.lowercase()}::${entry.id}"
                }
                if (seenTitleBuckets.add(dedupBucket)) {
                    add(entry)
                }
            }
        }
        val sections = LocalLibraryCategory.entries.mapNotNull { category ->
            val categoryItems = items.filter { category.key in it.effectiveLocalCategoryKeys() }
            if (categoryItems.isEmpty()) {
                null
            } else {
                LibrarySection(
                    type = category.key,
                    displayTitle = category.label,
                    items = categoryItems,
                )
            }
        }

        val newUiState = LibraryUiState(
            sourceMode = LibrarySourceMode.LOCAL,
            items = items,
            sections = sections,
            isLoaded = localSnapshot.hasLoaded,
            isLoading = localSnapshot.isLoading,
            errorMessage = null,
        )
        localState.runIfCurrent(localSnapshot) {
            _uiState.value = newUiState
        }
    }

    private fun persist(snapshot: LibraryLocalSnapshot) {
        val payload = LibraryStoragePayloadCodec.encode(snapshot)
        synchronized(persistenceLock) {
            val profileId = snapshot.token.profileId
            val lastPersistedRevision = lastPersistedRevisionByProfile[profileId] ?: Long.MIN_VALUE
            if (snapshot.revision <= lastPersistedRevision) return@synchronized
            localState.runIfCurrent(snapshot) {
                LibraryStorage.savePayload(profileId, payload)
                lastPersistedRevisionByProfile[profileId] = snapshot.revision
            }
        }
    }

    private fun refreshLibraryProviderAsync(provider: TrackingLibraryProvider) {
        syncScope.launch {
            refreshLibraryProvider(
                provider = provider,
                reason = "background refresh",
                intent = TrackingRefreshIntent.AUTOMATIC,
            )
            publish()
        }
    }

    private suspend fun refreshLibraryProvider(
        provider: TrackingLibraryProvider,
        reason: String,
        intent: TrackingRefreshIntent,
    ) {
        log.i {
            "Tracking library refresh request provider=${provider.providerId.storageId} " +
                "reason=$reason intent=$intent"
        }
        try {
            provider.refresh(intent)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log.e(error) {
                "Failed to refresh ${provider.providerId.storageId} library during $reason"
            }
        }
    }

    private fun selectedLibrarySourceMode(): LibrarySourceMode {
        TrackingSettingsRepository.ensureLoaded()
        return TrackingSettingsRepository.uiState.value.librarySourceMode
    }

    private fun effectiveLibrarySourceMode(): LibrarySourceMode =
        resolveEffectiveLibrarySourceMode(
            requestedSource = selectedLibrarySourceMode(),
            isProviderAuthenticated = { providerId ->
                TrackingProviderRegistry.libraryProvider(providerId) != null &&
                    TrackingProviderRegistry.isAuthenticated(providerId)
            },
        )

    private fun activeLibraryProvider(
        sourceMode: LibrarySourceMode = effectiveLibrarySourceMode(),
    ): TrackingLibraryProvider? =
        sourceMode.providerId?.let(TrackingProviderRegistry::libraryProvider)
}

internal const val LOCAL_LIBRARY_LIST_KEY = "local"

private val LibraryItem.isServerItem: Boolean
    get() = ServerItemRef.isServerId(id)
private const val DEFAULT_LOCAL_LIBRARY_TAB_TITLE = "Nuvio Library"
private const val DEFAULT_LIBRARY_OTHER_TITLE = "Other"

internal fun localLibraryListTab(): TrackingLibraryTab =
    TrackingLibraryTab(
        key = LOCAL_LIBRARY_LIST_KEY,
        title = localizedStringOrDefault(
            resource = Res.string.library_local_tab_title,
            fallback = DEFAULT_LOCAL_LIBRARY_TAB_TITLE,
        ),
        providerId = null,
        kind = TrackingLibraryTabKind.WATCHLIST,
    )

internal fun libraryTabsWithLocal(providerTabs: List<TrackingLibraryTab>): List<TrackingLibraryTab> =
    listOf(localLibraryListTab()) + providerTabs

internal fun libraryMembershipWithLocal(
    inLocal: Boolean,
    providerMembership: Map<String, Boolean> = emptyMap(),
): Map<String, Boolean> =
    linkedMapOf<String, Boolean>(LOCAL_LIBRARY_LIST_KEY to inLocal).apply {
        putAll(providerMembership)
    }

internal fun libraryMembershipWithRemovedList(
    currentMembership: Map<String, Boolean>,
    listKey: String,
): Map<String, Boolean> =
    currentMembership.toMutableMap().apply {
        this[listKey] = false
    }

internal fun String.toLibraryDisplayTitle(): String {
    val normalized = trim()
    if (normalized.isBlank()) return localizedLibraryOtherTitle()

    return normalized
        .split('-', '_', ' ')
        .filter { it.isNotBlank() }
        .joinToString(" ") { token ->
            token.lowercase().replaceFirstChar { char -> char.uppercase() }
        }
        .ifBlank { localizedLibraryOtherTitle() }
}

private fun localizedLibraryOtherTitle(): String =
    localizedStringOrDefault(
        resource = Res.string.library_other,
        fallback = DEFAULT_LIBRARY_OTHER_TITLE,
    )

private fun localizedStringOrDefault(resource: StringResource, fallback: String): String =
    runCatching { runBlocking { getString(resource) } }
        .getOrDefault(fallback)
