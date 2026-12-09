package com.nuvio.app.features.insights

import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** One writer owns disk and state. Profile IDs are captured by recorders, never inferred at flush. */
object ViewingRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private data class Command(val profileId: Int, val buckets: List<ViewingBucket> = emptyList())
    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val _buckets = MutableStateFlow<List<ViewingBucket>>(emptyList())
    val buckets: StateFlow<List<ViewingBucket>> = _buckets.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    // Cache pending data on write failure; the next checkpoint retries rather than discarding it.
    private val unsaved = mutableSetOf<Int>()
    private val ledgers = linkedMapOf<Int, ViewingLedger>()
    init {
        scope.launch {
            for (command in commands) {
                try {
                    val ledger = ledgers[command.profileId] ?: withContext(Dispatchers.IO) {
                        ViewingStorage.load(command.profileId)?.let { json.decodeFromString<ViewingLedger>(it) } ?: ViewingLedger()
                    }.also { check(it.version == 1) { "Unsupported viewing ledger" } }
                    val merged = ledger.buckets.associateBy { it.sessionId to it.hourEpochMs }.toMutableMap()
                    command.buckets.forEach { next ->
                        val key = next.sessionId to next.hourEpochMs
                        val previous = merged[key]
                        if (previous == null || next.activeMs >= previous.activeMs) merged[key] = next.copy(
                            completed = next.completed || previous?.completed == true,
                        )
                    }
                    val next = ledger.copy(buckets = merged.values.sortedBy { it.firstEpochMs })
                    ledgers[command.profileId] = next
                    if (command.buckets.isNotEmpty()) unsaved += command.profileId
                    if (command.profileId in unsaved) {
                        withContext(Dispatchers.IO) { ViewingStorage.save(command.profileId, json.encodeToString(next)) }
                        unsaved -= command.profileId
                    }
                    if (command.profileId == ProfileRepository.activeProfileId) {
                        _buckets.value = next.buckets
                        _error.value = null
                    }
                    // Keep only this profile's pending ledger; other successful profiles reload on demand.
                    ledgers.keys.filter { it != command.profileId && it !in unsaved }.forEach { ledgers.remove(it) }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (command.profileId == ProfileRepository.activeProfileId) _error.value =
                        "Recorded viewing could not be loaded or saved. Existing records have not been replaced. Retry after checking storage."
                }
            }
        }
    }
    fun loadActiveProfile() { commands.trySend(Command(ProfileRepository.activeProfileId)) }
    fun onProfileChanged() { _buckets.value = emptyList(); _error.value = null; loadActiveProfile() }
    internal fun checkpoint(profileId: Int, buckets: List<ViewingBucket>) {
        if (buckets.isNotEmpty()) commands.trySend(Command(profileId, buckets))
    }
}
