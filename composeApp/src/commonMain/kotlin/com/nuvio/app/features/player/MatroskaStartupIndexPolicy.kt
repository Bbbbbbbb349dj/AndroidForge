package com.nuvio.app.features.player

/** Pure, non-Compose boundary for the optional resume position. Null means a fresh start. */
internal fun shouldDeferMatroskaStartupIndex(
    liveStream: Boolean,
    localFileSource: Boolean,
    youtubeChunkedPlayback: Boolean,
    initialPositionMs: Long?,
): Boolean {
    if (liveStream || localFileSource || youtubeChunkedPlayback) return false
    if (initialPositionMs == null) return true
    return initialPositionMs <= 0L
}
