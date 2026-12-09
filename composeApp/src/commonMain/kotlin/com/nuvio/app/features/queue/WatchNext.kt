package com.nuvio.app.features.queue

import com.nuvio.app.core.ui.PosterPlaybackTarget
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable

/** Stable movie/episode identity only; stream URLs and credentials are resolved at playback time. */
@Serializable
data class WatchNextEntry(
    val id: String, val type: String, val name: String, val videoId: String,
    val poster: String? = null, val logo: String? = null, val background: String? = null,
    val season: Int? = null, val episode: Int? = null, val episodeTitle: String? = null,
    val thumbnail: String? = null,
) {
    val key: String get() = "${type.lowercase()}\u0000$id\u0000$videoId\u0000$season\u0000$episode"
    fun matches(type: String, id: String, videoId: String?): Boolean =
        this.type.equals(type, true) && this.id == id && this.videoId == videoId
}

internal fun watchNextEntry(item: MetaPreview, target: PosterPlaybackTarget) = WatchNextEntry(
    item.id, item.type, item.name, target.videoId, item.poster, item.logo, item.banner,
    target.season, target.episode, target.episodeTitle, target.thumbnail,
)

internal object WatchNextController {
    data class PlayRequest(val profileId: Int, val entry: WatchNextEntry)
    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()
    private val requests = Channel<PlayRequest>(Channel.BUFFERED)
    val playbackRequests = requests.receiveAsFlow()
    fun open() { _visible.value = true }
    fun close() { _visible.value = false }
    fun play(entry: WatchNextEntry, profileId: Int = ProfileRepository.activeProfileId) {
        if (profileId != ProfileRepository.activeProfileId) return
        close()
        requests.trySend(PlayRequest(profileId, entry))
    }
}
