package com.nuvio.app.features.downloads

import java.io.InterruptedIOException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.ResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer

/**
 * OkHttp dispatcher limits do not cover synchronous execute() calls. Share permits
 * across all episodes, including redirected exchanges, until each stream is closed.
 * Never apply a signed URL's 401/403/404 to other files on the same host.
 */
internal class DownloadOriginBudget(
    private val maxStreams: Int = 4,
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) : Interceptor {
    private class Origin(count: Int) {
        val permits = Semaphore(count, true)
        var users = 0
        var retryAt = 0L
        var code = 429
        var failures = 0
    }

    private val origins = linkedMapOf<String, Origin>()

    private fun key(url: HttpUrl) = "${url.scheme}://${url.host}:${url.port}"

    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val request = chain.request()
        val key = key(request.url)
        val origin = synchronized(origins) {
            if (origins.size >= 128) {
                val retired = origins.entries.firstOrNull { it.value.users == 0 }?.key
                if (retired != null) origins.remove(retired)
            }
            origins.getOrPut(key) { Origin(maxStreams) }.also { it.users++ }
        }
        val closed = AtomicBoolean()
        var acquired = false
        fun release() {
            if (!closed.compareAndSet(false, true)) return
            if (acquired) origin.permits.release()
            synchronized(origins) {
                origin.users--
                if (origin.users == 0 && origin.retryAt <= now() && origin.failures == 0) origins.remove(key)
            }
        }
        try {
            while (!acquired) {
                if (chain.call().isCanceled()) throw InterruptedIOException("Download cancelled")
                acquired = try { origin.permits.tryAcquire(200, TimeUnit.MILLISECONDS) }
                catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException("Interrupted waiting for download host")
                }
            }
            synchronized(origins) {
                val wait = origin.retryAt - now()
                if (wait > 0) throw DownloadHttpException(origin.code, wait)
            }
            val response = try { chain.proceed(request) }
            catch (failure: DownloadHttpException) {
                synchronized(origins) {
                    val code = failure.statusCode
                    if (code in 500..599) origin.failures++
                    if (code == 429 || code == 503 && failure.retryAfterMs != null || origin.failures >= 3) {
                        val delay = failure.retryAfterMs ?: 2_000L
                        origin.retryAt = maxOf(origin.retryAt, now() + delay)
                        origin.code = if (code == 429) 429 else 503
                        origin.failures = 0
                    }
                }
                throw failure
            }
            synchronized(origins) { origin.failures = 0 }
            val body = response.body
            if (body == null || body.contentLength() == 0L) {
                release()
                return response
            }
            val stream = object : ForwardingSource(body.source()) {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    return try { super.read(sink, byteCount).also { if (it < 0L) release() } }
                    catch (error: Throwable) { release(); throw error }
                }
                override fun close() { try { super.close() } finally { release() } }
            }.buffer()
            return response.newBuilder().body(object : ResponseBody() {
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun source() = stream
            }).build()
        } catch (error: Throwable) {
            release()
            throw error
        }
    }
}

internal val downloadOrigins = DownloadOriginBudget()
