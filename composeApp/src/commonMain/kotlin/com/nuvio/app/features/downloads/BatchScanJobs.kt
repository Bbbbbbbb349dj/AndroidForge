package com.nuvio.app.features.downloads

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow

/** Immutable snapshots: provider callbacks run off-main while UI rescans replace ownership. */
internal class BatchScanJobs<K> {
    private val state = MutableStateFlow<Map<K, Job>>(emptyMap())
    val keys: Set<K> get() = state.value.keys
    val values: Collection<Job> get() = state.value.values
    operator fun get(key: K): Job? = state.value[key]
    operator fun set(key: K, job: Job) {
        while (true) {
            val before = state.value
            if (state.compareAndSet(before, before + (key to job))) {
                before[key]?.takeIf { it !== job }?.cancel()
                return
            }
        }
    }
    fun remove(key: K): Job? {
        while (true) {
            val before = state.value
            val previous = before[key] ?: return null
            if (state.compareAndSet(before, before - key)) return previous
        }
    }
    fun clear() { state.value = emptyMap() }
}
