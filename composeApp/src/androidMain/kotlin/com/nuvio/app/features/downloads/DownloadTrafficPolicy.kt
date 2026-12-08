package com.nuvio.app.features.downloads

import java.util.concurrent.atomic.AtomicLong
import okhttp3.Interceptor
import okhttp3.ResponseBody
import okio.ForwardingSource
import okio.buffer

/** Read-only playback demand hint. Never acquire a playback scheduler/cache lease. */
internal fun downloadPlaybackBusy(): Boolean = com.nuvio.app.core.network.MediaRequestScheduler.hasPlaybackDemand()

private val downloadNextRead = AtomicLong()

/** Aggregate 2 MiB/s ceiling while playback has demand; episode slots still follow the user’s configured limits. */
internal fun downloadTrafficInterceptor() = Interceptor { chain ->
    val response = chain.proceed(chain.request())
    val body = response.body
    if (body == null) response else {
        val source = object : ForwardingSource(body.source()) {
            override fun read(sink: okio.Buffer, byteCount: Long): Long {
                val count = super.read(sink, minOf(byteCount, 64 * 1024L))
                if (count > 0 && downloadPlaybackBusy()) {
                    val now = System.nanoTime()
                    val duration = count * 1_000_000_000L / (2 * 1024 * 1024)
                    val until = downloadNextRead.updateAndGet { previous -> maxOf(now, previous) + duration }
                    val wait = (until - now).coerceIn(0L, 1_000_000_000L)
                    if (wait > 0) try { Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt()) }
                    catch (interrupted: InterruptedException) { Thread.currentThread().interrupt(); throw java.io.InterruptedIOException("Download cancelled") }
                }
                return count
            }
        }.buffer()
        response.newBuilder().body(object : ResponseBody() {
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun source() = source
        }).build()
    }
}
