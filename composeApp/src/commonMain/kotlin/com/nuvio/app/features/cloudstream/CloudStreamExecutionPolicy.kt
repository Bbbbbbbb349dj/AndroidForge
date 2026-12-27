package com.nuvio.app.features.cloudstream

/** CloudStream APIRepository's documented provider timeout contract. */
internal const val CLOUDSTREAM_DEFAULT_STAGE_TIMEOUT_MS = 120_000L
internal const val CLOUDSTREAM_MAX_STAGE_TIMEOUT_MS = 480_000L
// Includes the maximum provider hint plus time to deliver the final callbacks.
internal const val CLOUDSTREAM_ROUTE_TIMEOUT_MS = CLOUDSTREAM_MAX_STAGE_TIMEOUT_MS + 5_000L
internal const val CLOUDSTREAM_LINK_CACHE_TTL_MS = 60_000L

internal fun cloudStreamStageTimeout(hintMs: Long?): Long =
    (hintMs ?: CLOUDSTREAM_DEFAULT_STAGE_TIMEOUT_MS).coerceIn(5_000L, CLOUDSTREAM_MAX_STAGE_TIMEOUT_MS)
