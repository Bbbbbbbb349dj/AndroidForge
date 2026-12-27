package com.nuvio.app.features.downloads

/** Excludes mutable transfer state; progress updates must not rematch titles or episodes. */
internal data class DownloadArtworkKey(
    val parentMetaId: String,
    val parentMetaType: String,
    val videoId: String,
    val title: String,
    val poster: String?,
    val background: String?,
    val season: Int?,
    val episode: Int?,
    val episodeTitle: String?,
    val episodeThumbnail: String?,
    val correctionKey: String,
) {
    fun resolve(meta: StoredOfflineMeta?, correction: MediaCorrection?): DownloadArtworkProjection {
        val result = when {
            meta == null -> DownloadArtworkProjection(title, poster, background, episodeTitle, episodeThumbnail)
            meta.showId != parentMetaId || !meta.type.equals(parentMetaType, true) ||
                normalizedLocalTitle(meta.title) != normalizedLocalTitle(title) ->
                DownloadArtworkProjection(title, null, null, episodeTitle, null)
            else -> {
                val video = if (season == null || episode == null) null else {
                    meta.videos.firstOrNull { it.id == videoId && it.season == season && it.episode == episode }
                        ?: meta.videos.singleOrNull { it.season == season && it.episode == episode }
                }
                DownloadArtworkProjection(title, meta.poster ?: poster, meta.background ?: background,
                    video?.title ?: episodeTitle,
                    video?.thumbnail ?: meta.seasonPosters[season ?: -1] ?: meta.background ?: meta.poster)
            }
        }
        return if (correction == null) result else result.copy(
            title = correction.title, poster = correction.poster.ifBlank { null },
            background = null, episodeThumbnail = null,
        )
    }
}

internal data class DownloadArtworkProjection(
    val title: String,
    val poster: String?,
    val background: String?,
    val episodeTitle: String?,
    val episodeThumbnail: String?,
) {
    fun applyTo(item: DownloadItem): DownloadItem =
        if (title == item.title && poster == item.poster && background == item.background &&
            episodeTitle == item.episodeTitle && episodeThumbnail == item.episodeThumbnail) item
        else item.copy(title = title, poster = poster, background = background,
            episodeTitle = episodeTitle, episodeThumbnail = episodeThumbnail)
}

internal fun DownloadItem.artworkKey() = DownloadArtworkKey(
    parentMetaId, parentMetaType, videoId, title, poster, background,
    seasonNumber, episodeNumber, episodeTitle, episodeThumbnail, correctionKey(),
)
