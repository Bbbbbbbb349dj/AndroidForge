package com.nuvio.app.core.network

import android.os.SystemClock
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

internal class MediaServerEmbargo(val status: Int, val remainingMs: Long) : IOException(
    "Media source HTTP $status; server retry embargo remains ${remainingMs / 1000 + if (remainingMs % 1000 > 0) 1 else 0} seconds")

/** Shared per-origin circuit breaker. Never sleeps while holding a streaming admission slot. */
internal class MediaServerBackoffInterceptor : Interceptor {
    private data class State(var failures: Int = 0, var firstFailure: Long = 0, var until: Long = 0, var status: Int = 503)
    private val origins = LinkedHashMap<String, State>(16, .75f, true)
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url
        val origin = "${url.scheme}://${url.host}:${url.port}"
        val now = SystemClock.elapsedRealtime()
        synchronized(origins) {
            origins[origin]?.takeIf { it.until > now }?.let { throw MediaServerEmbargo(it.status, it.until - now) }
        }
        val response = chain.proceed(chain.request())
        val receivedAt = SystemClock.elapsedRealtime()
        synchronized(origins) {
            if (response.code == 429 || response.code in 500..599) {
                val state = origins.getOrPut(origin) { State() }
                if (state.failures == 0 || receivedAt - state.firstFailure > 30_000) { state.failures = 0; state.firstFailure = receivedAt }
                state.failures++
                state.status = response.code
                val retry = response.header("Retry-After")?.let(::retryDelay)
                val delay = retry ?: if (response.code == 429) 5_000L else if (state.failures >= 3) 10_000L else 0L
                state.until = maxOf(state.until, if (delay > Long.MAX_VALUE - receivedAt) Long.MAX_VALUE else receivedAt + delay)
            } else if (response.isSuccessful && (origins[origin]?.until ?: 0L) <= receivedAt) {
                // A concurrent successful response must not clear a still-active Retry-After.
                origins.remove(origin)
            }
            while (origins.size > 128) origins.remove(origins.keys.first())
        }
        return response
    }
    private fun retryDelay(value: String): Long? {
        val text = value.trim()
        text.toLongOrNull()?.let { seconds ->
            if (seconds < 0) return null
            return if (seconds > Long.MAX_VALUE / 1000) Long.MAX_VALUE else seconds * 1000
        }
        val parser = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
            isLenient = false; timeZone = TimeZone.getTimeZone("GMT")
        }
        val position = ParsePosition(0)
        val date = parser.parse(text, position) ?: return null
        if (position.index != text.length) return null
        return (date.time - System.currentTimeMillis()).coerceAtLeast(0)
    }
}
