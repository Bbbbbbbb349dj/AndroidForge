/*
 * CloudStream downloader core, derived from recloudstream/cloudstream
 * app/src/main/java/com/lagradost/cloudstream3/utils/downloader/DownloadManager.kt
 * upstream 90b6d99b5361e56d15506e5fb94200c850a6cf49, GPL-3.0.
 * See third_party/cloudstream-downloader/README.md for provenance and modifications.
 *
 * This is the streamLazy / LazyStreamDownloadData / downloadThing worker and ordered
 * writer algorithm. Application notifications, SafeFile and HTTP are supplied by adapters.
 */
package com.nuvio.app.thirdparty.cloudstream

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object CloudStreamTransfer {
    const val CHUNK_SIZE = 10L * 1024 * 1024
    private const val BUFFER_SIZE = 64 * 1024
    internal const val MAX_PENDING_BYTES = 2L * 1024 * 1024

    internal data class LazyStreamDownloadResponse(val bytes: ByteArray, val startByte: Long, val endByte: Long) {
        val size: Int get() = (endByte - startByte).toInt()
    }

    internal class LazyStreamDownloadData(
        private val chuckStartByte: LongArray,
        val totalLength: Long?,
        private val open: (Long, Long?) -> InputStream,
    ) {
        val size get() = chuckStartByte.size

        private suspend fun resolve(startByte: Long, endByte: Long?, buffer: ByteArray,
            callback: suspend (LazyStreamDownloadResponse) -> Unit): Long = withContext(Dispatchers.IO) {
            var currentByte = startByte
            val stopAt = endByte ?: Long.MAX_VALUE
            if (currentByte >= stopAt) return@withContext currentByte
            open(startByte, endByte).use { requestStream ->
                while (currentByte < stopAt) {
                    ensureActive()
                    val read = requestStream.read(buffer, 0, minOf(buffer.size.toLong(), stopAt - currentByte).toInt())
                    if (read < 0) break
                    if (read == 0) continue
                    val start = currentByte
                    currentByte += read
                    callback(LazyStreamDownloadResponse(buffer, start, currentByte))
                }
            }
            // Unlike upstream, a truncated final chunk is not reported as a successful download.
            if (endByte != null && currentByte != endByte) throw IOException("CloudStream chunk ended before its expected length")
            currentByte
        }

        suspend fun resolveSafe(index: Int, retries: Int = 1, buffer: ByteArray,
            callback: suspend (LazyStreamDownloadResponse) -> Unit) {
            val start = chuckStartByte.getOrNull(index) ?: throw IOException("Invalid CloudStream chunk index")
            val end = chuckStartByte.getOrNull(index + 1) ?: totalLength
            // The durable outer queue owns bounded visible retries. Do not multiply hidden retries.
            var failure: IOException? = null
            repeat(retries) {
                try { resolve(start, end, buffer, callback); return }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (error: IOException) { failure = error }
            }
            throw failure ?: IOException("CloudStream chunk failed")
        }
    }

    /** CloudStream's 10 MiB lazy ranges; files below 20 MiB use one connection. */
    internal fun streamLazy(startByte: Long, contentLength: Long?, hasRangeSupport: Boolean,
        open: (Long, Long?) -> InputStream): LazyStreamDownloadData {
        require(startByte >= 0 && (contentLength == null || startByte <= contentLength))
        val downloadLength = contentLength?.minus(startByte)
        val ranges = if (!hasRangeSupport || contentLength == null || contentLength < CHUNK_SIZE * 2) {
            longArrayOf(startByte)
        } else {
            val count = ((requireNotNull(downloadLength) + CHUNK_SIZE - 1) / CHUNK_SIZE)
            require(count <= 100_000) { "Too many download chunks" }
            LongArray(count.toInt()) { index -> startByte + index * CHUNK_SIZE }
        }
        return LazyStreamDownloadData(ranges, contentLength, open)
    }

    /**
     * CloudStream's parallel workers and ordered writer. Out-of-order bytes wait until the
     * preceding chunk has been written; only the contiguous prefix is exposed in the file.
     */
    suspend fun downloadThing(items: LazyStreamDownloadData, output: OutputStream, startByte: Long,
        parallelConnections: Int = 3, onPendingPeak: (Long) -> Unit = {}, onBytes: (Long) -> Unit = {}): Long = coroutineScope {
        require(parallelConnections in 1..16)
        val currentMutex = Mutex()
        val current = (0 until items.size).iterator()
        val fileMutex = Mutex()
        val pendingData = HashMap<Long, LazyStreamDownloadResponse>()
        var bytesWritten = startByte
        var pendingBytes = 0L
        var peakPendingBytes = 0L
        val jobs = (0 until minOf(parallelConnections, items.size)).map {
            launch(Dispatchers.IO) {
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    ensureActive()
                    val index = currentMutex.withLock { if (!current.hasNext()) return@launch else current.nextInt() }
                    items.resolveSafe(index, buffer = buffer) { response ->
                        // Upstream's progressive queue was unbounded. Keep its ordered algorithm,
                        // but backpressure ahead-of-head workers outside the writer mutex.
                        while (true) {
                            val accepted = fileMutex.withLock {
                                ensureActive()
                                // Check and reserve under the same lock; a blocked head chunk may
                                // always write directly and drain pending data without allocating.
                                if (response.startByte != bytesWritten && pendingBytes + response.size > MAX_PENDING_BYTES) {
                                    return@withLock false
                                }
                                if (response.startByte == bytesWritten) {
                                    output.write(response.bytes, 0, response.size)
                                    bytesWritten += response.size
                                } else {
                                    check(response.startByte > bytesWritten) { "Overlapping CloudStream chunk" }
                                    pendingData[response.startByte] = response.copy(bytes = response.bytes.copyOf(response.size))
                                    pendingBytes += response.size
                                    peakPendingBytes = maxOf(peakPendingBytes, pendingBytes)
                                }
                                while (true) {
                                    val pending = pendingData.remove(bytesWritten) ?: break
                                    output.write(pending.bytes, 0, pending.size)
                                    bytesWritten += pending.size
                                    pendingBytes -= pending.size
                                }
                                onBytes(bytesWritten)
                                true
                            }
                            if (accepted) break
                            delay(25)
                        }
                    }
                }
            }
        }
        try { jobs.joinAll() } finally { onPendingPeak(peakPendingBytes) }
        if (pendingData.isNotEmpty() || items.totalLength?.let { bytesWritten != it } == true) {
            throw IOException("CloudStream download has missing bytes; partial data retained")
        }
        bytesWritten
    }

    /** Same CloudStream pull-next-index worker scheduling for independent cached adaptive resources. */
    suspend fun downloadSegments(count: Int, parallelConnections: Int = 3, resolve: suspend (Int) -> Unit) = coroutineScope {
        require(parallelConnections in 1..16)
        val currentMutex = Mutex()
        val current = (0 until count).iterator()
        (0 until minOf(parallelConnections, count)).map {
            launch(Dispatchers.IO) {
                while (true) {
                    ensureActive()
                    val index = currentMutex.withLock { if (!current.hasNext()) return@launch else current.nextInt() }
                    resolve(index)
                }
            }
        }.joinAll()
    }
}
