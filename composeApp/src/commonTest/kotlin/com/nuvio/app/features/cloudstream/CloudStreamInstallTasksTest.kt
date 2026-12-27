package com.nuvio.app.features.cloudstream

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class CloudStreamInstallTasksTest {
    @Test fun leavingCompositionDoesNotCancelRepositoryInstallAndRetryJoinsIt() = runTest {
        val tasks = CloudStreamInstallTasks<String, String>(backgroundScope)
        val download = CompletableDeferred<Unit>()
        var starts = 0
        val first = async {
            tasks.await("profile1/plugin", { true }) {
                starts++
                download.await()
                "installed"
            }
        }
        runCurrent()
        assertEquals(1, starts)
        first.cancelAndJoin()
        val second = async {
            tasks.await("profile1/plugin", { true }) {
                starts++
                "duplicate"
            }
        }
        runCurrent()
        assertEquals(1, starts)
        download.complete(Unit)
        runCurrent()
        assertEquals("installed", second.await())
    }

    @Test fun explicitProfileCancellationStopsOldOperationAndAllowsFreshRequest() = runTest {
        val tasks = CloudStreamInstallTasks<String, String>(backgroundScope)
        val never = CompletableDeferred<Unit>()
        val first = async { runCatching { tasks.await("old", { true }) { never.await(); "old" } } }
        runCurrent()
        tasks.cancelWhere { it == "old" }
        runCurrent()
        assertTrue(first.await().isFailure)
        val next = async { tasks.await("new", { true }) { "new" } }
        runCurrent()
        assertEquals("new", next.await())
    }
}
