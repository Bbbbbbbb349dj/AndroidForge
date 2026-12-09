package com.nuvio.app.features.insights

import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import kotlin.math.abs
import kotlin.random.Random
import kotlin.time.TimeSource

/** Owned by a content session, NOT by a renderer or URL. Engine failover cannot duplicate time. */
internal class ViewingRecorder(private val profileId: Int) {
    private val sessionId = Random.nextLong().toString(16) + Random.nextLong().toString(16)
    private val origin = TimeSource.Monotonic.markNow()
    private var previousTick: Long? = null
    private var previous: PlayerPlaybackSnapshot? = null
    private var lastFlush = 0L
    private var dirty = false
    private val buckets = linkedMapOf<Long, ViewingBucket>()

    fun sample(snapshot: PlayerPlaybackSnapshot, title: ViewedTitle, eligible: Boolean, nowEpochMs: Long) {
        val tick = origin.elapsedNow().inWholeMilliseconds
        val oldTick = previousTick
        val old = previous
        val active = eligible && snapshot.isPlaying && !snapshot.isLoading && !snapshot.isOpening &&
            !snapshot.isEnded && !snapshot.discExtraPlaying
        if (oldTick != null && old != null && active && old.isPlaying && !old.isLoading && !old.isOpening && !old.isEnded) {
            val elapsed = tick - oldTick
            val movement = snapshot.positionMs - old.positionMs
            val speed = old.playbackSpeed.takeIf { it.isFinite() && it > 0f } ?: 1f
            // Missing callbacks, stalls and seek discontinuities are not playback. This intentionally
            // undercounts uncertain transition intervals instead of inventing watch time.
            if (elapsed in 1..3000 && movement > 0 && abs(movement - elapsed * speed) <= 750) {
                var remaining = elapsed
                var start = nowEpochMs - elapsed
                while (remaining > 0) {
                    val local = Instant.fromEpochMilliseconds(start).toLocalDateTime(TimeZone.currentSystemDefault())
                    val hour = start - (local.minute * 60L + local.second) * 1000L - local.nanosecond / 1_000_000
                    val portion = minOf(remaining, hour + 3_600_000L - start)
                    val prior = buckets[hour]
                    buckets[hour] = ViewingBucket(sessionId, hour, title,
                        (prior?.activeMs ?: 0L) + portion,
                        (prior?.consumedMs ?: 0L) + (movement.toDouble() * portion / elapsed).toLong(),
                        prior?.firstEpochMs ?: start, start + portion,
                        prior?.completed == true || (snapshot.durationMs > 0 && snapshot.positionMs >= snapshot.durationMs * .9))
                    remaining -= portion
                    start += portion
                }
                dirty = true
            }
        }
        previousTick = if (active) tick else null
        previous = if (active) snapshot else null
        if (!active || tick - lastFlush >= 15_000) flush()
    }
    fun breakInterval() { previousTick = null; previous = null; flush() }
    fun flush() {
        if (dirty) { ViewingRepository.checkpoint(profileId, buckets.values.toList()); dirty = false }
        lastFlush = origin.elapsedNow().inWholeMilliseconds
    }
}
