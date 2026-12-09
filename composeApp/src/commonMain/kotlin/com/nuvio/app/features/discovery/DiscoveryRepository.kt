package com.nuvio.app.features.discovery

import com.nuvio.app.features.details.FavoritePeopleRepository
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.home.HomeRepository
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal expect object DiscoveryStorage {
    fun load(profileId: Int): String?
    fun save(profileId: Int, payload: String)
}

internal val DiscoveryJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
internal fun decodeDiscoveryState(payload: String?): DiscoveryStoredState =
    payload?.let { DiscoveryJson.decodeFromString<DiscoveryStoredState>(it) } ?: DiscoveryStoredState()

/** Local, profile-scoped feedback. Does not fetch metadata or modify Library/history/downloads. */
object DiscoveryRepository {
    private val lock = SynchronizedObject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var profile: Int? = null
    private val _stored = MutableStateFlow(DiscoveryStoredState())
    val stored: StateFlow<DiscoveryStoredState> = _stored.asStateFlow()
    private val _ready = MutableStateFlow(false)
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    internal val visibility: StateFlow<DiscoveryVisibility> = combine(_stored, LibraryRepository.membershipItems, _ready) { state, library, ready ->
        buildDiscoveryVisibility(state, library, ready)
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), DiscoveryVisibility())

    internal val visibleHome = combine(HomeRepository.uiState, visibility) { home, visibility -> visibility.filter(home) }
        .flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), com.nuvio.app.features.home.HomeUiState())

    private val inputs = combine(HomeRepository.uiState, LibraryRepository.membershipItems,
        WatchedRepository.uiState, WatchProgressRepository.uiState, FavoritePeopleRepository.uiState) { home, library, watched, progress, people ->
        DiscoveryInputs((home.heroItems + home.sections.flatMap { it.items }).take(10000), library,
            watched.items, progress.entries, people.people.mapTo(mutableSetOf()) { it.name })
    }
    private val recordedInputs = combine(inputs, com.nuvio.app.features.insights.ViewingRepository.buckets,
        com.nuvio.app.features.search.SearchRepository.discoverUiState) { input, buckets, catalogue ->
        input.copy(viewing = buckets, candidates = (input.candidates + catalogue.items).distinctBy { discoveryKey(it.type, it.id) }.take(10000))
    }
    val uiState: StateFlow<DiscoveryUiState> = combine(_stored, recordedInputs, _ready) { stored, inputs, ready ->
        if (ready) buildDiscovery(stored, inputs) else DiscoveryUiState(message = "Discovery is paused until saved preferences and exclusions are loaded.")
    }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), DiscoveryUiState())

    fun ensureLoaded() = synchronized(lock) {
        com.nuvio.app.features.insights.ViewingRepository.loadActiveProfile()
        val current = ProfileRepository.activeProfileId
        if (profile == current) return@synchronized
        _ready.value = false
        _stored.value = DiscoveryStoredState()
        try {
            _stored.value = decodeDiscoveryState(DiscoveryStorage.load(current))
            profile = current
            _lastError.value = null
            _ready.value = true
        } catch (_: Exception) {
            // Fail closed: never erase exclusions or recommend from an unreadable store.
            profile = null
            _lastError.value = "Saved discovery data could not be read. Recommendations are paused to protect your exclusions."
        }
    }
    fun pauseForProfileChange() = synchronized(lock) {
        _ready.value = false
        profile = null
        _stored.value = DiscoveryStoredState()
    }
    fun onProfileChanged() = synchronized(lock) {
        _ready.value = false
        profile = null
        _stored.value = DiscoveryStoredState()
        ensureLoaded()
    }
    fun clearLocalState() = synchronized(lock) { _ready.value = false; profile = null; _stored.value = DiscoveryStoredState(); _lastError.value = null }

    private inline fun mutate(transform: (DiscoveryStoredState) -> DiscoveryStoredState) = synchronized(lock) {
        ensureLoaded()
        if (!_ready.value) return@synchronized
        val next = transform(_stored.value)
        if (next != _stored.value) {
            // Persist exclusions before publishing, so a process death cannot resurrect them.
            try {
                DiscoveryStorage.save(requireNotNull(profile), DiscoveryJson.encodeToString(next))
                _stored.value = next
                _lastError.value = null
            } catch (_: Exception) {
                _lastError.value = "Discovery changes could not be saved. Please retry."
            }
        }
    }

    /** Commands run off the UI thread; a queued command cannot mutate a different profile. */
    fun dispatch(action: () -> Unit) {
        val captured = ProfileRepository.activeProfileId
        scope.launch {
            synchronized(lock) { if (captured == ProfileRepository.activeProfileId) action() }
        }
    }
    fun retryLoad() = synchronized(lock) { profile = null; ensureLoaded() }

    fun enqueue(entry: com.nuvio.app.features.queue.WatchNextEntry, playNext: Boolean = false) = mutate { state ->
        val others = state.watchNext.filterNot { it.key == entry.key }
        state.copy(watchNext = if (playNext) listOf(entry) + others else others + entry)
    }
    fun removeWatchNext(key: String) = mutate { it.copy(watchNext = it.watchNext.filterNot { entry -> entry.key == key }) }
    fun clearWatchNext() = mutate { it.copy(watchNext = emptyList()) }
    fun setQueueAutoAdvance(enabled: Boolean) = mutate { it.copy(queueAutoAdvance = enabled) }
    fun moveWatchNext(key: String, offset: Int) = mutate { state ->
        val index = state.watchNext.indexOfFirst { it.key == key }
        val target = index + offset
        if (index < 0 || target !in state.watchNext.indices) state else {
            val entries = state.watchNext.toMutableList()
            entries.add(target, entries.removeAt(index))
            state.copy(watchNext = entries)
        }
    }
    fun savePersonalReview(title: DiscoveryTitle, rating: Int, review: String) = mutate { state ->
        require(rating in 1..10 && review.length <= 10000)
        state.copy(personalReviews = state.personalReviews.filterNot { discoveryKey(it.title.type, it.title.id) == discoveryKey(title.type, title.id) } +
            PersonalReview(title, rating, review.trim(), kotlin.time.Clock.System.now().toEpochMilliseconds()))
    }
    fun deletePersonalReview(title: DiscoveryTitle) = mutate { state ->
        state.copy(personalReviews = state.personalReviews.filterNot { discoveryKey(it.title.type, it.title.id) == discoveryKey(title.type, title.id) })
    }

    fun setPreferences(preferences: DiscoveryPreferences) = mutate {
        it.copy(preferences = preferences.copy(availableMinutes = preferences.availableMinutes?.takeIf { n -> n in 1..10080 }))
    }

    fun giveFeedback(item: MetaPreview, feedback: RecommendationFeedback) = mutate { state ->
        val observed = item.discoveryFacts()
        val index = DiscoveryIdentityIndex(state.facts.map { it.title } + listOf(observed.title))
        val known = state.facts.firstOrNull { index.key(it.title) == index.key(observed.title) }
        val facts = mergeDiscoveryFacts(known, observed)
        val title = facts.title
        val keys = index.keys(title)
        val existing = state.permanentExclusions.filter { it.identityKeys.any(keys::contains) }
        val exclusions = if (feedback == RecommendationFeedback.NEVER_RECOMMEND) {
            state.permanentExclusions.filterNot { it in existing } + DiscoveryExclusion(title,
                keys + existing.flatMap { it.identityKeys })
        } else state.permanentExclusions
        state.copy(
            feedback = state.feedback.filterNot { index.keys(it.title).any(keys::contains) } + DiscoveryFeedbackEntry(title, feedback),
            permanentExclusions = exclusions,
            facts = (state.facts.filterNot { index.key(it.title) == index.key(title) } + facts).takeLast(2000),
        )
    }

    /** Only this explicit user action removes permanent exclusions. Preference/reset/feedback changes do not. */
    fun restoreExcluded(title: DiscoveryTitle) = mutate { state ->
        val index = DiscoveryIdentityIndex(state.facts.map { it.title } + state.permanentExclusions.map { it.title } + title)
        val keys = index.keys(title)
        state.copy(permanentExclusions = state.permanentExclusions.filterNot { ex ->
            (ex.identityKeys + index.keys(ex.title)).any(keys::contains)
        }, feedback = state.feedback.filterNot { it.feedback == RecommendationFeedback.NEVER_RECOMMEND && index.keys(it.title).any(keys::contains) })
    }
    fun isExcluded(item: MetaPreview): Boolean {
        val state = _stored.value
        val title = DiscoveryTitle(item.id, item.type, item.name)
        val index = DiscoveryIdentityIndex(state.facts.map { it.title } + state.permanentExclusions.map { it.title } + title)
        val keys = index.keys(title)
        return state.permanentExclusions.any { (it.identityKeys + index.keys(it.title)).any(keys::contains) } ||
            state.feedback.any { it.feedback in setOf(RecommendationFeedback.NOT_INTERESTED, RecommendationFeedback.NEVER_RECOMMEND) && index.keys(it.title).any(keys::contains) }
    }

    fun clearFeedback(title: DiscoveryTitle) = mutate { state ->
        val index = DiscoveryIdentityIndex(state.facts.map { it.title } + title)
        state.copy(feedback = state.feedback.filterNot { index.key(it.title) == index.key(title) })
    }

    /** Cache only metadata already fetched by existing UI; never a per-poster network query. */
    fun recordMetadata(meta: MetaDetails, capturedProfileId: Int = ProfileRepository.activeProfileId) {
        if (capturedProfileId != ProfileRepository.activeProfileId) return
        mutate { state ->
            if (capturedProfileId != profile) return@mutate state
            val fresh = DiscoveryFacts(
                DiscoveryTitle(meta.id, meta.type, meta.name, meta.imdbId,
                    meta.id.takeIf { it.startsWith("tmdb:") }?.substringAfter(':')?.toIntOrNull()),
                genres = meta.genres, language = meta.language, runtimeMinutes = discoveryRuntimeMinutes(meta.runtime),
                actors = meta.cast.map { it.name }, directors = meta.director, country = meta.country,
                platforms = meta.networks.map { it.name },
                rating = meta.imdbRating?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it in 0.0..10.0 },
                year = meta.releaseInfo?.let { Regex("\\b(19|20)\\d{2}\\b").find(it)?.value?.toIntOrNull() },
            )
            val index = DiscoveryIdentityIndex(state.facts.map { it.title } + fresh.title)
            val key = index.key(fresh.title)
            val old = state.facts.firstOrNull { index.key(it.title) == key }
            val facts = mergeDiscoveryFacts(old, fresh)
            state.copy(facts = (state.facts.filterNot { index.key(it.title) == key } + facts).takeLast(2000),
                permanentExclusions = state.permanentExclusions.map { ex ->
                    val expanded = ex.identityKeys + index.keys(ex.title)
                    ex.copy(identityKeys = expanded)
                })
        }
    }
}
