package com.nuvio.app.features.downloads

import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/** Bound the entire lookup, including provider setup, and release the slot after usable results.
 * A slow unrelated extractor must not keep later episodes waiting for the full provider budget.
 */
internal suspend fun scanBatchEpisodeSources(
    timeoutMs: Long,
    resultGraceMs: Long = 12_000L,
    isUsable: (List<StreamItem>) -> Boolean,
    onProgress: (List<StreamItem>) -> Unit,
    load: suspend ((List<StreamItem>) -> Unit) -> List<StreamItem>,
): List<StreamItem> = coroutineScope {
    var latest = emptyList<StreamItem>()
    val usable = CompletableDeferred<Unit>()
    withTimeoutOrNull(timeoutMs) {
        coroutineScope {
            val request = async {
                load { streams ->
                    if (streams.isNotEmpty()) latest = streams
                    onProgress(streams)
                    if (isUsable(streams)) usable.complete(Unit)
                }
            }
            try {
                select {
                    request.onAwait { it.ifEmpty { latest } }
                    usable.onAwait {
                        withTimeoutOrNull(resultGraceMs) { request.await() }?.ifEmpty { latest } ?: latest
                    }
                }
            } finally {
                request.cancel()
            }
        }
    } ?: latest
}
