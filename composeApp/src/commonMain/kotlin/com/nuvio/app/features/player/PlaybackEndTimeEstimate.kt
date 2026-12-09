package com.nuvio.app.features.player

import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToLong
import kotlin.time.Instant

/** Engine media time -> remaining wall-clock time. Unknown/invalid observations are not estimates. */
internal fun remainingPlaybackWallTimeMs(durationMs: Long, positionMs: Long, speed: Float): Long? {
    if (durationMs <= 0L || positionMs < 0L || !speed.isFinite() || speed <= 0f) return null
    val value = (durationMs - positionMs.coerceAtMost(durationMs)).toDouble() / speed.toDouble()
    return value.takeIf { it.isFinite() && it < Long.MAX_VALUE.toDouble() }?.roundToLong()
}

/** Re-read system zone on every tick; an instant difference, not a timezone-offset guess. */
internal fun playbackWallClockSnapshot(
    nowEpochMs: Long,
    remainingMs: Long,
    zone: TimeZone = TimeZone.currentSystemDefault(),
): PlayerWallClockSnapshot {
    val safeRemaining = remainingMs.coerceAtLeast(0L).coerceAtMost(Long.MAX_VALUE - nowEpochMs.coerceAtLeast(0L))
    val now = Instant.fromEpochMilliseconds(nowEpochMs).toLocalDateTime(zone)
    val end = Instant.fromEpochMilliseconds(nowEpochMs + safeRemaining).toLocalDateTime(zone)
    fun time(hour: Int, minute: Int): String =
        "${if (hour % 12 == 0) 12 else hour % 12}:${minute.toString().padStart(2, '0')} ${if (hour < 12) "AM" else "PM"}"
    return PlayerWallClockSnapshot(
        currentTime = time(now.hour, now.minute),
        endTime = time(end.hour, end.minute),
        endDayOffset = now.date.daysUntil(end.date),
        endDate = end.date.toString(),
    )
}
