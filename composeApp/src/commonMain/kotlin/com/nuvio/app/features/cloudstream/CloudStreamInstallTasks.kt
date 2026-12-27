package com.nuvio.app.features.cloudstream

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Application-owned, deduplicated operations. Cancelling an awaiting UI job does not cancel the operation. */
internal class CloudStreamInstallTasks<K, V>(private val scope: CoroutineScope) {
    private val requests = MutableStateFlow<Map<K, Deferred<V>>>(emptyMap())

    suspend fun await(key: K, canStart: () -> Boolean, work: suspend () -> V): V {
        while (true) {
            val before = requests.value
            before[key]?.takeIf { !it.isCompleted && !it.isCancelled }?.let { return it.await() }
            val request = scope.async(start = CoroutineStart.LAZY) { work() }
            if (!requests.compareAndSet(before, before + (key to request))) {
                request.cancel()
                continue
            }
            request.invokeOnCompletion {
                requests.update { map -> if (map[key] === request) map - key else map }
            }
            if (!canStart()) request.cancel()
            else request.start()
            return request.await()
        }
    }

    fun isCurrent(key: K, job: Job?): Boolean = requests.value[key] === job && job != null

    fun cancelWhere(predicate: (K) -> Boolean = { true }) {
        while (true) {
            val before = requests.value
            val removed = before.filterKeys(predicate)
            if (requests.compareAndSet(before, before - removed.keys)) {
                removed.values.forEach { it.cancel() }
                return
            }
        }
    }
}
