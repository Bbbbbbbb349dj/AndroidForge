package com.nuvio.app.features.downloads
import com.nuvio.app.features.streams.*
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import kotlinx.serialization.Serializable

@Serializable
internal data class FusionBatchIntent(
    val parentId: String, val parentType: String, val title: String,
    val logo: String?, val poster: String?, val background: String?,
    val season: Int?, val episode: Int?, val videoId: String, val episodeTitle: String,
    val thumbnail: String?, val overview: String?,
    val name: String?, val streamTitle: String?, val description: String?,
    val url: String?, val hash: String?, val fileIdx: Int?, val sources: List<String>,
    val addonName: String, val addonId: String, val hints: StreamBehaviorHints,
    val resolver: StreamClientResolve?, val subtitles: List<StreamSubtitle>,
    val debridResolved: Boolean, val error: String? = null,
) {
    val key: String get() = listOf(parentId, season, episode, videoId, addonId, url, hash, fileIdx, resolver?.service, resolver?.filename).joinToString("|")
    fun stream() = StreamItem(name = name, title = streamTitle, description = description, url = url,
        infoHash = hash, fileIdx = fileIdx, sources = sources, addonName = addonName, addonId = addonId,
        behaviorHints = hints, clientResolve = resolver, externalSubtitles = subtitles, debridResolved = debridResolved)
    fun meta() = MetaDetails(id = parentId, type = parentType, name = title, logo = logo, poster = poster,
        background = background, videos = listOf(video()))
    fun video() = MetaVideo(id = videoId, title = episodeTitle, thumbnail = thumbnail, season = season, episode = episode, overview = overview)
    fun target() = BatchEpisodeTarget(season, episode, videoId)
    companion object {
        fun create(meta: MetaDetails, item: BatchQueueItem): FusionBatchIntent {
            val t = meta.batchTargetFor(item.episode, item.season)
            val s = item.stream
            return FusionBatchIntent(meta.id, meta.type, meta.name, meta.logo, meta.poster, meta.background,
                t.season, t.episode, t.streamVideoId, item.episode.title, item.episode.thumbnail, item.episode.overview,
                s.name, s.title, s.description, s.url, s.infoHash, s.fileIdx, s.sources, s.addonName, s.addonId,
                s.behaviorHints, s.clientResolve, s.externalSubtitles, s.debridResolved)
        }
    }
}
