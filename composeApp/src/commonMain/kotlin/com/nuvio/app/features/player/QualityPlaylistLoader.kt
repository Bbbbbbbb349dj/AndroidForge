package com.nuvio.app.features.player

internal data class QualityPlaylistDocument(val finalUrl: String, val text: String)
internal expect suspend fun loadQualityPlaylist(url: String, headers: Map<String, String>): QualityPlaylistDocument
