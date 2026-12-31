package com.nuvio.app.features.downloads

import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Copy once from complete, app-private staging to the user's destination. The durable offset
 * allows finalization to resume without hashing/reading the already saved destination prefix.
 * Older uncheckpointed destinations can be rewritten locally only after staging is complete;
 * this never restarts a network transfer or destroys its complete cached copy.
 */
internal suspend fun copyManagedDownloadOutput(
    execution: DownloadExecution,
    journal: Media3DownloadJournal,
    size: Long,
    identity: String,
    open: (Long) -> InputStream,
) {
    val checkpoint = journal.record
    val retained = execution.sink.length()
    val offset = checkpoint.copiedBytes.takeIf {
        checkpoint.copyIdentity == identity && it in 0..size && retained in it..size
    } ?: 0L
    execution.onHeaders(size, checkpoint.validator)
    if (offset == size) {
        execution.onProgress(size, size)
        return
    }
    execution.onPhase("Saving offline file · ${formatBytes(offset)} / ${formatBytes(size)}")
    // Record the new source before modifying the destination. A crash is recoverable from staging.
    journal.update { it.copy(copyIdentity = identity, copiedBytes = offset) }
    open(offset).use { input ->
        execution.sink.open(append = offset > 0).use { output ->
            if (offset > 0 && retained > offset) {
                // Only the suffix after the last synced offset is uncertain after process death.
                // The complete export is still available locally, so rewrite that suffix only.
                output.channel.truncate(offset)
                output.channel.position(offset)
            }
            val buffer = ByteArray(256 * 1024)
            var copied = offset
            var durable = offset
            while (copied < size) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), size - copied).toInt())
                if (count < 0) throw IOException("Offline staging ended unexpectedly; download retained")
                if (count == 0) continue
                output.write(buffer, 0, count)
                copied += count
                if (copied - durable >= 8L * 1024 * 1024 || copied == size) {
                    output.fd.sync()
                    journal.update { it.copy(copiedBytes = copied) }
                    durable = copied
                    execution.onPhase("Saving offline file · ${formatBytes(copied)} / ${formatBytes(size)}")
                }
            }
        }
    }
    if (execution.sink.length() != size) throw IOException("Offline file length mismatch; staging retained")
    execution.onProgress(size, size)
}
