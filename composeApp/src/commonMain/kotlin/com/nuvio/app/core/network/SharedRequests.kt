package com.nuvio.app.core.network

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.time.TimeSource

/** One producer per identity. Cancellation detaches one caller, or stops the last producer. */
internal class SharedRequests<T>(
    parallelism: Int,
    private val capacity: Int = 0,
    private val ttlMs: Long = 0,
    private val failureMs: Long = 0,
    private val cacheable: (T) -> Boolean = { true },
) {
    private class Flight<T>(val work: Deferred<T>) { var callers = 0 }
    private class Entry<T>(val value: T, val lifetime: Long) {
        val created = TimeSource.Monotonic.markNow()
    }
    private val lock = SynchronizedObject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val permits = Semaphore(parallelism)
    private val pending = mutableMapOf<String, Flight<T>>()
    private val recent = linkedMapOf<String, Entry<T>>()

    fun invalidate(key: String) {
        val previous = synchronized(lock) {
            recent.remove(key)
            pending.remove(key)
        }
        previous?.work?.cancel()
    }

    fun clear() {
        val old = synchronized(lock) {
            recent.clear()
            pending.values.toList().also { pending.clear() }
        }
        old.forEach { it.work.cancel() }
    }

    suspend fun get(key: String, fetch: suspend () -> T): T {
        currentCoroutineContext().ensureActive()
        val flight = synchronized(lock) {
            val hit = recent.remove(key)
            if (hit != null && hit.created.elapsedNow().inWholeMilliseconds < hit.lifetime) {
                recent[key] = hit
                com.nuvio.app.core.diagnostics.Observability.event("cache", "shared-request-hit", "DEBUG", mapOf("entries" to recent.size.toLong()))
                return hit.value
            }
            if (key in pending) com.nuvio.app.core.diagnostics.Observability.event("cache", "shared-request-coalesced", "DEBUG", mapOf("pending" to pending.size.toLong()))
            pending.getOrPut(key) {
                com.nuvio.app.core.diagnostics.Observability.event("cache", "shared-request-miss", "DEBUG")
                Flight(scope.async(start = CoroutineStart.LAZY) { permits.withPermit { fetch() } })
            }.also { it.callers++ }
        }
        try {
            val value = flight.work.await()
            val lifetime = if (value == null) failureMs else if (cacheable(value)) ttlMs else 0L
            synchronized(lock) {
                if (capacity > 0 && lifetime > 0 && pending[key] === flight) {
                    recent[key] = Entry(value, lifetime)
                    if (recent.size > capacity) recent.remove(recent.keys.first())
                }
            }
            return value
        } finally {
            val last = synchronized(lock) {
                flight.callers--
                if (flight.callers == 0 && pending[key] === flight) pending.remove(key)
                flight.callers == 0
            }
            if (last) flight.work.cancel()
        }
    }
}
