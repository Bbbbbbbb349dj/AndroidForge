package com.nuvio.app.features.player

import com.nuvio.app.core.network.MediaPriority
import com.nuvio.app.core.network.MediaRequestContext
import com.nuvio.app.core.network.MediaRequestScheduler
import okhttp3.Call
import java.util.concurrent.atomic.AtomicLong

/** One owner for calls, prefetch workers, native bridges and other session-owned work. */
internal class PlaybackCallScope(val priority: MediaPriority = MediaPriority.MEDIA, startup: Boolean = false) {
    val owner = ids.incrementAndGet()
    private val calls = mutableSetOf<Call>()
    private val cancellations = mutableSetOf<() -> Unit>()
    private var closed = false
    private var accepting = true
    init { if (startup) MediaRequestScheduler.starting(owner) }
    fun playing() = MediaRequestScheduler.playing(owner)
    fun buffer(millis: Long) = MediaRequestScheduler.buffer(owner, millis)
    fun register(call: Call) = synchronized(this) {
        if (closed || !accepting) call.cancel() else calls.add(call)
        Unit
    }
    fun finished(call: Call) = synchronized(this) { calls.remove(call); Unit }
    fun onCancel(action: () -> Unit): AutoCloseable {
        synchronized(this) {
            if (closed || !accepting) action() else cancellations.add(action)
        }
        return AutoCloseable { synchronized(this) { cancellations.remove(action) } }
    }
    fun cancelActive() = cancel(permanent = false)
    fun close() = cancel(permanent = true)
    private fun cancel(permanent: Boolean) {
        val work = synchronized(this) {
            if (permanent) closed = true
            accepting = false
            val work = calls.toList() to cancellations.toList()
            calls.clear()
            cancellations.clear()
            work
        }
        MediaRequestScheduler.finished(owner)
        work.first.forEach(Call::cancel)
        work.second.forEach { it() }
    }
    fun resume(startup: Boolean = false) = synchronized(this) {
        if (!closed) { accepting = true; if (startup) MediaRequestScheduler.starting(owner) }
    }
    fun factory(upstream: Call.Factory, priority: MediaPriority = this.priority): Call.Factory = Call.Factory { request ->
        upstream.newCall(request.newBuilder().tag(MediaRequestContext::class.java, MediaRequestContext(owner, priority)).build()).also(::register)
    }
    private companion object { val ids = AtomicLong() }
}
