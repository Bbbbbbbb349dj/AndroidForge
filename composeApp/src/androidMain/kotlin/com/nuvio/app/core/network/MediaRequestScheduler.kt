package com.nuvio.app.core.network

import android.os.SystemClock
import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody
import okio.ForwardingSource
import okio.buffer
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal enum class MediaPriority { MEDIA, INITIALIZATION, INTERACTIVE, PREFETCH, SELECTED_SUBTITLE, PREVIEW, QUALITY, BACKGROUND }
internal data class MediaRequestContext(val owner: Long, val priority: MediaPriority, val transientOwner: Boolean = false)

/** Even non-player callers need an owner so shared in-flight work can be demand-promoted. */
internal class MediaRequestContextInterceptor : Interceptor {
    private val ids = AtomicLong()
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.tag(MediaRequestContext::class.java) != null) return chain.proceed(request)
        val context = MediaRequestContext(-ids.incrementAndGet(), MediaRequestScheduler.classify(request.url.encodedPath), transientOwner = true)
        return chain.proceed(request.newBuilder().tag(MediaRequestContext::class.java, context).build())
    }
}

/** Admission covers the entire streaming body, not merely receipt of response headers. */
internal object MediaRequestScheduler {
    private data class Ticket(val id: Long, val priority: MediaPriority, val queuedAt: Long, val owner: Long?)
    private val monitor = Object()
    private val serial = AtomicLong()
    private val pending = mutableListOf<Ticket>()
    private val active = mutableMapOf<Long, MediaPriority>()
    private val trackedCalls = mutableMapOf<Long, Call>()
    private val starting = mutableSetOf<Long>()
    private val demanded = mutableSetOf<Long>()
    fun demand(owner: Long) = synchronized(monitor) { demanded.add(owner); monitor.notifyAll() }
    private fun priority(ticket: Ticket) = if (ticket.owner in demanded) MediaPriority.MEDIA else ticket.priority
    private val buffers = mutableMapOf<Long, Long>()
    @Volatile var networkGeneration = 0L; private set

    fun starting(owner: Long) = synchronized(monitor) { starting.add(owner); monitor.notifyAll() }
    fun playing(owner: Long) = synchronized(monitor) { starting.remove(owner); monitor.notifyAll() }
    fun buffer(owner: Long, millis: Long) = synchronized(monitor) { buffers[owner] = millis; monitor.notifyAll() }
    fun finished(owner: Long) = synchronized(monitor) { starting.remove(owner); demanded.remove(owner); buffers.remove(owner); monitor.notifyAll() }
    fun networkChanged() {
        val obsolete = synchronized(monitor) { networkGeneration++; monitor.notifyAll(); trackedCalls.values.toList() }
        // Interrupt old-network DNS/connect/body work. Owners remain usable for bounded retries.
        obsolete.forEach(Call::cancel)
    }
    fun hasPlaybackDemand(): Boolean = synchronized(monitor) { starting.isNotEmpty() || buffers.isNotEmpty() }
    fun canPrefetch(owner: Long): Boolean = synchronized(monitor) {
        starting.isEmpty() && (buffers[owner] ?: 0L) >= 5_000L && active.size < 4
    }
    fun snapshot(): String = synchronized(monitor) {
        "active=${active.size} queued=${pending.size} background=${active.values.count { it.ordinal >= 2 }} starting=${starting.size} networkGeneration=$networkGeneration"
    }
    fun acquire(call: Call, request: okhttp3.Request = call.request()): AutoCloseable {
        val context = request.tag(MediaRequestContext::class.java)
        val priority = context?.priority ?: classify(request.url.encodedPath)
        val ticket = Ticket(serial.incrementAndGet(), priority, SystemClock.elapsedRealtime(), context?.owner)
        synchronized(monitor) {
            if (pending.size >= 1024 || (pending.size >= 512 && priority.ordinal >= 3)) throw java.io.IOException("Media request queue capacity exceeded")
            pending.add(ticket)
            trackedCalls[ticket.id] = call
            try {
                while (true) {
                    if (call.isCanceled() || Thread.currentThread().isInterrupted) throw InterruptedIOException("Network request cancelled while queued")
                    val eligible = pending.filter { allowed(priority(it)) }
                    val next = eligible.minWithOrNull(compareBy<Ticket> {
                        // Age only admitted background classes; startup gating always wins.
                        priority(it).ordinal - ((SystemClock.elapsedRealtime() - it.queuedAt) / 15_000L).coerceAtMost(3L).toInt()
                    }.thenBy { it.id })
                    if (next == ticket) {
                        pending.remove(ticket)
                        active[ticket.id] = priority(ticket)
                        break
                    }
                    monitor.wait(100L)
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                pending.remove(ticket); trackedCalls.remove(ticket.id)
                if (context?.transientOwner == true) demanded.remove(context.owner)
                throw InterruptedIOException("Network scheduling interrupted").apply { initCause(e) }
            } catch (e: Exception) {
                pending.remove(ticket); trackedCalls.remove(ticket.id)
                if (context?.transientOwner == true) demanded.remove(context.owner)
                throw e
            }
        }
        val released = AtomicBoolean()
        return AutoCloseable {
            if (released.compareAndSet(false, true)) synchronized(monitor) {
                active.remove(ticket.id); trackedCalls.remove(ticket.id)
                if (context?.transientOwner == true) demanded.remove(context.owner)
                monitor.notifyAll()
            }
        }
    }
    private fun allowed(priority: MediaPriority): Boolean {
        if (active.size >= 8) return false
        if (priority == MediaPriority.MEDIA) return true
        if (priority == MediaPriority.INTERACTIVE) return active.size < 6 && active.values.count { it == MediaPriority.INTERACTIVE } < 4
        if (active.size >= 6) return false // Two slots are always reserved for immediate media.
        if (priority == MediaPriority.INITIALIZATION) return active.values.count { it == priority } < 2
        if (priority == MediaPriority.SELECTED_SUBTITLE) return active.values.count { it == priority } < 1
        if (starting.isNotEmpty()) return false
        return active.values.count { it !in setOf(MediaPriority.MEDIA, MediaPriority.INITIALIZATION, MediaPriority.INTERACTIVE, MediaPriority.SELECTED_SUBTITLE) } < 2
    }
    internal fun classify(path: String): MediaPriority = when {
        path.contains("/stream/", true) -> MediaPriority.INITIALIZATION
        path.contains("/catalog/", true) || path.contains("/meta/", true) || path.endsWith("manifest.json", true) -> MediaPriority.INTERACTIVE
        path.endsWith(".m3u8", true) || path.endsWith(".mpd", true) -> MediaPriority.QUALITY
        path.endsWith(".srt", true) || path.endsWith(".vtt", true) || path.endsWith(".ass", true) -> MediaPriority.SELECTED_SUBTITLE
        else -> MediaPriority.BACKGROUND
    }
}

internal class MediaSchedulingInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val lease = MediaRequestScheduler.acquire(chain.call(), chain.request())
        try {
            val response = chain.proceed(chain.request())
            val body = response.body
            if (body == null) { lease.close(); return response }
            val source = object : ForwardingSource(body.source()) {
                override fun read(sink: okio.Buffer, byteCount: Long): Long = try {
                    super.read(sink, byteCount).also { if (it < 0) lease.close() }
                } catch (e: Exception) { lease.close(); throw e }
                override fun close() { try { super.close() } finally { lease.close() } }
            }.buffer()
            return response.newBuilder().body(object : ResponseBody() {
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun source() = source
            }).build()
        } catch (e: Exception) { lease.close(); throw e }
    }
}
