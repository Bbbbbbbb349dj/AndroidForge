package com.nuvio.app.features.collection

import com.nuvio.app.features.catalog.CatalogTarget
import com.nuvio.app.features.discovery.*
import com.nuvio.app.features.home.HomeRepository
import com.nuvio.app.features.home.HomeUiState
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.*
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watched.WatchedUiState
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.WatchProgressUiState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class LocalFolderKey(val collectionId: String, val folderId: String)
internal data class LocalFolderSnapshot(val items: Map<LocalFolderKey, List<LibraryItem>> = emptyMap(),
    val candidates: List<SmartFolderCandidate> = emptyList(), val profileId: Int = -1) {
    fun sections(collections: List<Collection>): List<LibrarySection> = buildList {
        collections.forEach { collection ->
            val all = mutableListOf<LibraryItem>()
            collection.folders.forEach { folder ->
                val titles = items[LocalFolderKey(collection.id, folder.id)].orEmpty()
                if (titles.isNotEmpty()) { add(LibrarySection("folder:${collection.id}:${folder.id}", folder.title, titles)); all += titles }
            }
            if (all.isNotEmpty()) add(LibrarySection("collection:${collection.id}", collection.title, all.distinctBy { discoveryKey(it.type, it.id) }))
        }
    }
}

private data class LocalFolderInputs(val home: HomeUiState, val library: List<LibraryItem>, val discovery: DiscoveryStoredState,
    val watched: WatchedUiState, val progress: WatchProgressUiState)

/** One reactive calculation over already-loaded metadata. No catalogue crawl, per-poster DB or title matching. */
internal object LocalFolderRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val source = combine(HomeRepository.uiState, LibraryRepository.membershipItems, DiscoveryRepository.stored,
        WatchedRepository.uiState, WatchProgressRepository.uiState) { home, library, discovery, watched, progress ->
        LocalFolderInputs(home, library, discovery, watched, progress)
    }
    private val _snapshot = MutableStateFlow(LocalFolderSnapshot())
    val snapshot: StateFlow<LocalFolderSnapshot> = _snapshot.asStateFlow()
    private var job: Job? = null
    private var generation = 0L

    fun pause() {
        generation++
        job?.cancel()
        job = null
        _snapshot.value = LocalFolderSnapshot()
    }

    fun start() {
        if (job?.isActive == true) return
        CollectionRepository.initialize()
        val epoch = generation
        val profile = ProfileRepository.activeProfileId
        job = scope.launch {
            computed.collect { value ->
                ensureActive()
                if (epoch == generation && profile == ProfileRepository.activeProfileId) {
                    _snapshot.value = value
                    LibraryRepository.setDerivedFolderSections(profile, value.sections(CollectionRepository.collections.value))
                }
            }
        }
    }

    private val computed = combine(source, CollectionRepository.collections, DiscoveryRepository.visibility) { input, collections, visibility ->
        val profileId = ProfileRepository.activeProfileId
        val library = input.library
        val manual = collections.flatMap { it.folders }.flatMap { it.manualItems }
        val previews = (input.home.heroItems + input.home.sections.flatMap { it.items } + (library + manual).map { it.toMetaPreview() })
            .filter { it.id.isNotBlank() && it.type.isNotBlank() }
        val index = DiscoveryIdentityIndex(input.discovery.facts.map { it.title } + (library + manual).map { DiscoveryTitle(it.id, it.type, it.name, it.imdbId, it.tmdbId) })
        fun title(item: MetaPreview) = DiscoveryTitle(item.id, item.type, item.name)
        val cached = input.discovery.facts.groupBy { index.key(it.title) }
        val saved = (library + manual).groupBy { index.key(DiscoveryTitle(it.id, it.type, it.name)) }
        val completed = input.watched.items.filter { it.season == null && it.episode == null }.mapTo(mutableSetOf()) { index.key(DiscoveryTitle(it.id, it.type, it.name)) }
        library.filter { LocalLibraryCategory.COMPLETED.key in it.listKeys }.forEach { completed += index.key(DiscoveryTitle(it.id, it.type, it.name)) }
        input.progress.entries.filter { it.isEffectivelyCompleted && !it.isEpisode }.forEach { completed += index.key(DiscoveryTitle(it.parentMetaId, it.parentMetaType, it.title)) }
        val catalogues = mutableMapOf<String, MutableSet<String>>()
        input.home.sections.forEach { section ->
            val label = when (val target = section.target) {
                is CatalogTarget.Addon -> target.catalogId
                is CatalogTarget.CloudStream -> target.categoryName
                else -> null
            }
            label?.let { known -> section.items.forEach { catalogues.getOrPut(index.key(title(it))) { mutableSetOf() } += known } }
        }
        val manualMembership = mutableMapOf<String, MutableSet<String>>()
        collections.forEach { collection -> collection.folders.forEach { folder -> folder.manualItems.forEach { item ->
            manualMembership.getOrPut(index.key(DiscoveryTitle(item.id, item.type, item.name))) { mutableSetOf() }
                .addAll(setOf("folder:${collection.id}:${folder.id}", "collection:${collection.id}"))
        } } }
        val candidates = previews.distinctBy { index.key(title(it)) }.map { item ->
            val key = index.key(title(item))
            val facts = cached[key].orEmpty().fold(item.discoveryFacts()) { old, fresh -> mergeDiscoveryFacts(old, fresh) }
            SmartFolderCandidate(item, facts, if (key in completed) true else if (input.watched.isLoaded) false else null,
                saved[key].orEmpty().flatMapTo(mutableSetOf()) { it.listKeys } + manualMembership[key].orEmpty(),
                catalogues[key].orEmpty(), saved[key].orEmpty().maxOfOrNull { it.savedAtEpochMs } ?: 0L)
        }
        val eligible = candidates.filter { visibility.allows(it.item) }
        val result = buildMap {
            collections.forEach { collection -> collection.folders.forEach { folder ->
                val excluded = folder.excludedTitles.flatMapTo(mutableSetOf()) { index.keys(DiscoveryTitle(it.id, it.type, "")) }
                val automatic = folder.smartRules?.select(eligible.filterNot { index.keys(it.facts.title).any(excluded::contains) }).orEmpty()
                    .map { it.item.toLibraryItem(it.savedAt).copy(imdbId = it.facts.title.imdbId, tmdbId = it.facts.title.tmdbId) }
                val items = (folder.manualItems + automatic).filterNot { index.keys(DiscoveryTitle(it.id, it.type, it.name)).any(excluded::contains) }
                    .distinctBy { index.key(DiscoveryTitle(it.id, it.type, it.name)) }
                if (folder.manualItems.isNotEmpty() || folder.smartRules != null) put(LocalFolderKey(collection.id, folder.id), items)
            } }
        }
        if (profileId == ProfileRepository.activeProfileId) LocalFolderSnapshot(result, candidates, profileId) else LocalFolderSnapshot()
    }.flowOn(Dispatchers.Default)

    fun setMembership(collectionId: String, folderId: String, item: MetaPreview, included: Boolean, expectedProfile: Int) {
        CollectionRepository.editCollectionLocally(collectionId, expectedProfile) { collection ->
            check(collection.folders.any { it.id == folderId }) { "Folder no longer exists" }
            val key = discoveryKey(item.type, item.id)
            collection.copy(folders = collection.folders.map { folder ->
                if (folder.id != folderId) folder else folder.copy(
                    manualItems = folder.manualItems.filterNot { discoveryKey(it.type, it.id) == key } +
                        if (included) listOf(item.toLibraryItem(kotlin.time.Clock.System.now().toEpochMilliseconds())) else emptyList(),
                    excludedTitles = folder.excludedTitles.filterNot { it.key == key } +
                        if (included) emptyList() else listOf(FolderTitleRef(item.id, item.type)),
                )
            })
        }.getOrThrow()
    }
}
