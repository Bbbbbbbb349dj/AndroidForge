package com.nuvio.app.features.downloads

import android.os.SystemClock
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import okhttp3.Interceptor
import okhttp3.ResponseBody
import okio.ForwardingSource
import okio.buffer

internal class DownloadIdleException : IOException("Source stopped responding. Retrying without discarding the saved partial file.")

private val downloadIdleTimer = Executors.newSingleThreadScheduledExecutor { task ->
    Thread(task, "download-idle-guard").apply { isDaemon = true }
}

/** Covers pre-header waits as well as body inactivity, without limiting the duration of healthy files. */
internal fun downloadIdleInterceptor(
    idleMs: Long = 90_000L,
    pollMs: Long = 1_000L,
    nowMs: () -> Long = { SystemClock.elapsedRealtime() },
): Interceptor = Interceptor { chain ->
    val lastActivity = AtomicLong(nowMs())
    val closed = AtomicBoolean()
    val expired = AtomicBoolean()
    val guard = downloadIdleTimer.scheduleAtFixedRate({
        if (!closed.get() && nowMs() - lastActivity.get() >= idleMs) {
            expired.set(true)
            // Cancellation interrupts DNS/connect/network work where supported, and body reads.
            chain.call().cancel()
        }
    }, pollMs, pollMs, TimeUnit.MILLISECONDS)
    fun closeGuard() {
        closed.set(true)
        guard.cancel(false)
    }
    try {
        val response = chain.proceed(chain.request())
        lastActivity.set(nowMs())
        val body = response.body
        if (body == null) {
            closeGuard()
            response
        } else {
            val source = object : ForwardingSource(body.source()) {
                override fun read(sink: okio.Buffer, byteCount: Long): Long {
                    try {
                        if (expired.get()) throw DownloadIdleException()
                        val count = super.read(sink, byteCount)
                        if (count > 0L) lastActivity.set(nowMs())
                        if (count < 0L) closeGuard()
                        return count
                    } catch (error: IOException) {
                        closeGuard()
                        if (expired.get()) throw DownloadIdleException()
                        throw error
                    }
                }
                override fun close() {
                    closeGuard()
                    super.close()
                }
            }.buffer()
            response.newBuilder().body(object : ResponseBody() {
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun source() = source
            }).build()
        }
    } catch (error: Exception) {
        closeGuard()
        if (expired.get()) throw DownloadIdleException()
        throw error
    }
}
