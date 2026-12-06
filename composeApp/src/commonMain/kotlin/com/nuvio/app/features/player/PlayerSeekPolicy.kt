package com.nuvio.app.features.player

import kotlin.math.abs

internal fun clampPlayerSeek(positionMs: Long, durationMs: Long): Long =
    positionMs.coerceAtLeast(0L).let { if (durationMs > 0L) it.coerceAtMost(durationMs) else it }

/** Don't let a pre-seek poll snap the timeline back; don't mask a rejected seek forever. */
internal fun playerSeekAcknowledged(targetMs: Long, reportedMs: Long, ended: Boolean, elapsedMs: Long): Boolean =
    ended || elapsedMs >= 5_000L || abs(reportedMs.coerceAtLeast(0L) - targetMs.coerceAtLeast(0L)) <= 1_000L
