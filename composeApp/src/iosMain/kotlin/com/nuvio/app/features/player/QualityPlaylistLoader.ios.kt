package com.nuvio.app.features.player

internal actual suspend fun loadQualityPlaylist(url: String, headers: Map<String, String>): QualityPlaylistDocument {
    val text = com.nuvio.app.features.addons.httpGetTextWithHeaders(url, headers)
    require(text.length <= 1024 * 1024) { "HLS playlist exceeds inspection limit" }
    return QualityPlaylistDocument(url, text)
}
