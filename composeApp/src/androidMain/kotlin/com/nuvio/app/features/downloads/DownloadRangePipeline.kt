package com.nuvio.app.features.downloads

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * One ordered writer, including for non-seekable destinations. Later ranges fill disjoint
 * spans in the existing disk cache. A slow first range can hold at most lanes - 1 future
 * ranges, with one fixed read buffer per active call and no heap queue or polling.
 */
internal suspend fun transferRangeWindow(
    start: Long,
    total: Long,
    chunkSize: Long,
    lanes: Int,
    load: suspend (offset: Long, length: Long) -> Unit,
    drain: suspend (offset: Long, length: Long, localOnly: Boolean) -> Unit,
) = coroutineScope {
    require(start in 0..total && chunkSize > 0 && lanes in 1..3)
    val pending = ArrayDeque<Deferred<Unit>>()
    var head = start
    var next = start + minOf(chunkSize, total - start)
    while (head < total) {
        ensureActive()
        val length = minOf(chunkSize, total - head)
        val prefetched = head != start && lanes > 1
        if (prefetched) pending.removeFirst().await()
        while (pending.size < lanes - 1 && next < total) {
            val offset = next
            val count = minOf(chunkSize, total - offset)
            pending.addLast(async(Dispatchers.IO) { load(offset, count) })
            next += count
        }
        drain(head, length, prefetched)
        head += length
    }
}

/** A read ending early is a failed range even when a server closes its socket cleanly. */
internal suspend fun copyDownloadStream(
    input: InputStream,
    output: OutputStream?,
    offset: Long,
    length: Long?,
    buffer: ByteArray = ByteArray(128 * 1024),
    onBytes: (Long) -> Unit = {},
): Long {
    val context = currentCoroutineContext()
    var count = 0L
    while (length == null || count < length) {
        context.ensureActive()
        val limit = if (length == null) buffer.size else minOf(buffer.size.toLong(), length - count).toInt()
        val read = input.read(buffer, 0, limit)
        if (read == -1) {
            if (length != null) throw EOFException("Download ended before the requested range was complete")
            break
        }
        if (read <= 0) throw IOException("Download returned an empty read")
        output?.write(buffer, 0, read)
        count += read
        onBytes(offset + count)
    }
    return offset + count
}
