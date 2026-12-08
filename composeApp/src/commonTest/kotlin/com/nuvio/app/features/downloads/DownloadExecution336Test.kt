package com.nuvio.app.features.downloads

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadExecution336Test {
    @Test fun interruptedTransferRetriesWithinItsOwnerThenSettles() = runTest {
        val attempts = mutableListOf<Int>()
        runDownloadRetryLoop { index -> attempts += index; index < 2 }
        assertEquals(listOf(0, 1, 2), attempts)
        assertEquals(6_000L, currentTime)
    }

    @Test fun unrecoverableTransferCannotRemainInAnInfiniteRetryLoop() = runTest {
        var calls = 0
        assertFailsWith<IllegalStateException> { runDownloadRetryLoop { calls++; true } }
        assertEquals(5, calls)
        assertEquals(30_000L, currentTime)
    }

    @Test fun pauseCancelsBackoffWithoutStartingAnotherTransfer() = runTest {
        var calls = 0
        val runner = launch { runDownloadRetryLoop { calls++; true } }
        runCurrent()
        runner.cancelAndJoin()
        advanceUntilIdle()
        assertEquals(1, calls)
    }

    @Test fun stuckOptionalSubtitlesReleaseCompletionAndNextSlotWithinBudget() = runTest {
        assertFalse(awaitOptionalDownloadWork { awaitCancellation() })
        assertEquals(10_000L, currentTime)
        assertTrue(awaitOptionalDownloadWork { })
    }
}
