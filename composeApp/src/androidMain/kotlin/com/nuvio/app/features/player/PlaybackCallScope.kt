package com.nuvio.app.features.player

import okhttp3.Call

/** Cancels only this playback session; shared HTTP pools and unrelated playback stay alive. */
internal class PlaybackCallScope {
    private val calls = mutableSetOf<Call>()
    private var closed = false

    fun register(call: Call) = synchronized(this) {
        if (closed) call.cancel() else calls.add(call)
        Unit
    }

    fun finished(call: Call) = synchronized(this) { calls.remove(call); Unit }

    fun cancelActive() {
        val active = synchronized(this) { calls.toList().also { calls.clear() } }
        active.forEach(Call::cancel)
    }

    fun close() {
        val active = synchronized(this) {
            closed = true
            calls.toList().also { calls.clear() }
        }
        active.forEach(Call::cancel)
    }

    fun factory(upstream: Call.Factory): Call.Factory = Call.Factory { request ->
        upstream.newCall(request).also(::register)
    }
}
