package com.nuvio.app.features.downloads

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Keep retry ownership in the running foreground worker/job. External cancellation still propagates. */
internal suspend fun runDownloadRetryLoop(attempt: suspend (Int) -> Boolean) {
    for (index in 0..4) {
        if (!attempt(index)) return
        check(index < 4) { "Download could not recover after four retries. Partial data was kept; retry or choose another source." }
        delay(2_000L shl index)
    }
}

/** Optional subtitle providers must not hold a complete video and the next queue slot indefinitely. */
internal suspend fun awaitOptionalDownloadWork(timeoutMs: Long = 10_000L, work: suspend () -> Unit): Boolean =
    withTimeoutOrNull(timeoutMs) { work(); true } ?: false
