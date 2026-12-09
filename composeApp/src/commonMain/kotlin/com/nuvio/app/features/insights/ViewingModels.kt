package com.nuvio.app.features.insights

import kotlinx.serialization.Serializable

/** No URLs, headers, account identifiers or estimated historic time are stored here. */
@Serializable
data class ViewedTitle(
    val id: String, val type: String, val name: String, val videoId: String,
    val season: Int? = null, val episode: Int? = null,
    val genres: List<String> = emptyList(), val language: String? = null,
    val country: String? = null, val year: Int? = null,
    val actors: List<String> = emptyList(), val directors: List<String> = emptyList(),
)

/** One session/hour bucket. Checkpoints replace cumulative values, never add the same delta twice. */
@Serializable
data class ViewingBucket(
    val sessionId: String, val hourEpochMs: Long, val title: ViewedTitle,
    val activeMs: Long, val consumedMs: Long, val firstEpochMs: Long, val lastEpochMs: Long,
    val completed: Boolean = false,
)

@Serializable
internal data class ViewingLedger(val version: Int = 1, val buckets: List<ViewingBucket> = emptyList())

internal expect object ViewingStorage {
    fun load(profileId: Int): String?
    fun save(profileId: Int, payload: String)
}
