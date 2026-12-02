package com.nuvio.app.features.downloads

import java.io.Closeable
import java.io.IOException

/** Replays an HLS prefix after a lost/stale checkpoint without ever truncating saved bytes. */
internal class VerifiedDownloadAppender(private val sink: DownloadSink, verifyPrefix: Boolean) : Closeable {
    val retainedBytes = sink.length()
    private var remaining = if (verifyPrefix) retainedBytes else 0L
    private val existing = if (remaining > 0L) sink.input() else null
    private val output = try { sink.open(append = retainedBytes > 0L) } catch (error: Exception) {
        existing?.close()
        throw error
    }
    private val comparison = ByteArray(64 * 1024)

    fun write(bytes: ByteArray) {
        var offset = 0
        while (remaining > 0L && offset < bytes.size) {
            val count = minOf(remaining, (bytes.size - offset).toLong(), comparison.size.toLong()).toInt()
            var read = 0
            while (read < count) {
                val size = checkNotNull(existing).read(comparison, read, count - read)
                if (size <= 0) throw DownloadResumeException("Saved HLS prefix could not be read. Partial data was kept.")
                read += size
            }
            for (index in 0 until count) {
                if (comparison[index] != bytes[offset + index]) {
                    throw DownloadResumeException("HLS source changed. Partial data was kept; select a fresh source or explicitly restart.")
                }
            }
            remaining -= count
            offset += count
        }
        if (offset < bytes.size) output.write(bytes, offset, bytes.size - offset)
    }

    fun sync() = output.fd.sync()

    fun finish() {
        if (remaining > 0L) throw IOException("HLS source ended before the saved prefix. Partial data was kept.")
        sync()
    }

    override fun close() {
        try { output.close() } finally { existing?.close() }
    }
}
