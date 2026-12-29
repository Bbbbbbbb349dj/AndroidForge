package com.nuvio.app.core.network

import kotlinx.coroutines.*
import kotlin.test.*

class Runtime372Test {
    @Test fun sharedCallerCancellation() = runBlocking {
        val shared = SharedRequests<String>(1)
        val gate = CompletableDeferred<String>()
        val first = async(start = CoroutineStart.UNDISPATCHED) { shared.get("x") { gate.await() } }
        val second = async(start = CoroutineStart.UNDISPATCHED) { shared.get("x") { error("duplicate") } }
        first.cancelAndJoin()
        gate.complete("done")
        assertEquals("done", second.await())
    }

    @Test fun lastCallerStopsWorker() = runBlocking {
        val shared = SharedRequests<String>(1)
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val caller = launch {
            shared.get("x") {
                started.complete(Unit)
                try { awaitCancellation() } finally { stopped.complete(Unit) }
            }
        }
        withTimeout(5000) {
            started.await()
            caller.cancelAndJoin()
            stopped.await()
        }
        assertEquals("ok", shared.get("x") { "ok" })
    }

    @Test fun boundedAndNegativeResults() = runBlocking {
        val shared = SharedRequests<String?>(1, 1, 60000, 10000)
        assertNull(shared.get("a") { null })
        assertNull(shared.get("a") { error("repeated failure") })
        assertEquals("b", shared.get("b") { "b" })
        assertEquals("a", shared.get("a") { "a" })
        shared.clear()
        assertEquals("fresh", shared.get("a") { "fresh" })
    }
}
