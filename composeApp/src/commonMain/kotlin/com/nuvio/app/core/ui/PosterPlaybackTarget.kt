package com.nuvio.app.core.ui

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.seriesPrimaryAction
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry

internal data class PosterPlaybackTarget(
    val videoId: String,
    val label: String,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    val thumbnail: String? = null,
    val resumePositionMs: Long? = null,
)

/** Reuse the same released-episode/watched/progress policy as Details, not guessed episode IDs. */
internal fun posterPlaybackTarget(item: MetaPreview, meta: MetaDetails?, progress: List<WatchProgressEntry>,
    watched: List<WatchedItem>, watchedKeys: Set<String>, today: String, preferFurthest: Boolean = true): PosterPlaybackTarget? {
    val entries = progress.filter { it.parentMetaId == item.id && it.parentMetaType.equals(item.type, true) }
    if (item.type.lowercase() in setOf("series", "tv", "show", "anime")) {
        val action = meta?.seriesPrimaryAction(entries = entries, watchedItems = watched, todayIsoDate = today,
            preferFurthestEpisode = preferFurthest, watchedKeys = watchedKeys, showUnairedNextUp = false) ?: return null
        return PosterPlaybackTarget(action.videoId, action.label, action.seasonNumber, action.episodeNumber,
            action.episodeTitle, action.episodeThumbnail, action.resumePositionMs)
    }
    val resume = entries.filter { it.isResumable && !it.isEpisode }.maxByOrNull { it.lastUpdatedEpochMs }
    return PosterPlaybackTarget(meta?.defaultVideoId?.takeIf(String::isNotBlank) ?: item.id,
        if (resume != null && resume.lastPositionMs > 0L) "Resume" else "Play", resumePositionMs = resume?.lastPositionMs)
}
