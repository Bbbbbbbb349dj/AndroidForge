@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.player

import androidx.media3.common.C
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.nuvio.app.core.auth.findCause
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.random.Random

/** Bounded loader retries; source refresh/engine recovery remains owned by the runtime controller. */
internal class PlaybackLoadErrorPolicy(
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val jitterMillis: () -> Long = { Random.nextLong(0L, 251L) },
) : DefaultLoadErrorHandlingPolicy(2) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        if (loadErrorInfo.errorCount > MAX_RETRIES) return C.TIME_UNSET
        val error = loadErrorInfo.exception
        error.findCause<com.nuvio.app.core.network.MediaServerEmbargo>()?.let { return C.TIME_UNSET }
        error.findCause<MediaResponseException>()?.let {
            // Retrying HTML/invalid ranges with another decoder/request cannot make them valid.
            if (it.failure != MediaResponseFailure.TRUNCATED_BODY) return C.TIME_UNSET
        }
        val http = error.findCause<HttpDataSource.InvalidResponseCodeException>()
        if (http != null) {
            if (http.responseCode in setOf(401, 403, 404, 410, 416) ||
                (http.responseCode in 400..499 && http.responseCode !in setOf(408, 429))) return C.TIME_UNSET
            val retryAfter = http.headerFields.entries.firstOrNull { it.key.equals("Retry-After", true) }?.value?.firstOrNull()
            if (retryAfter != null) {
                val delay = retryAfterMillis(retryAfter, nowMillis())
                // Respect a long server embargo by ending this load; never clamp it to an early retry.
                if (delay == null || delay > MAX_RETRY_DELAY_MS) return C.TIME_UNSET
                return maxOf(delay, exponentialDelay(loadErrorInfo.errorCount))
            }
        }
        if (super.getRetryDelayMsFor(loadErrorInfo) == C.TIME_UNSET) return C.TIME_UNSET
        return exponentialDelay(loadErrorInfo.errorCount)
    }

    private fun exponentialDelay(errorCount: Int): Long {
        PlaybackTransferStats.retries.incrementAndGet()
        return (1_000L * (1L shl (errorCount - 1).coerceIn(0, 4)) + jitterMillis().coerceIn(0L, 250L))
            .coerceAtMost(MAX_RETRY_DELAY_MS)
    }

    companion object {
        const val MAX_RETRIES = 2
        const val MAX_RETRY_DELAY_MS = 30_000L

        fun retryAfterMillis(value: String, nowMillis: Long): Long? {
            val trimmed = value.trim()
            trimmed.toLongOrNull()?.let { seconds ->
                if (seconds < 0L) return null
                return if (seconds > Long.MAX_VALUE / 1000L) Long.MAX_VALUE else seconds * 1000L
            }
            // IMF-fixdate; parsing is per call (SimpleDateFormat is not thread-safe).
            val parser = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                isLenient = false
                timeZone = TimeZone.getTimeZone("GMT")
            }
            val position = java.text.ParsePosition(0)
            val date = parser.parse(trimmed, position) ?: return null
            if (position.index != trimmed.length) return null
            return (date.time - nowMillis).coerceAtLeast(0L)
        }
    }
}
