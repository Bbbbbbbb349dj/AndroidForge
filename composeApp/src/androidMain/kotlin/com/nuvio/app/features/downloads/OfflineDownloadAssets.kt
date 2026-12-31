package com.nuvio.app.features.downloads

import com.nuvio.app.core.diagnostics.DownloadEvidence
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns companion files independently of video jobs. A pending flag is committed in the
 * same SQLite row as the final URI. Clearing one flag never acknowledges its sibling.
 */
internal class OfflineDownloadAssets(
    private val store: AndroidDownloadStore,
    private val readSubtitles: suspend (DownloadItem, String) -> Unit,
    private val readMarkers: suspend (DownloadItem) -> OfflineSkipMetadata,
    private val subtitleTimeoutMs: Long,
) {
    private val owners = ConcurrentHashMap<String, Job>()
    private val subtitleSlot = Semaphore(1)
    private val markerSlot = Semaphore(1)

    fun cancel(generation: String): Job? = owners[generation]?.also { it.cancel() }

    suspend fun process(fileName: String, generation: String) = withContext(Dispatchers.IO) {
        val owner = requireNotNull(currentCoroutineContext()[Job])
        while (true) {
            val existing = owners.putIfAbsent(generation, owner) ?: break
            if (existing === owner) return@withContext
            existing.join()
            currentCoroutineContext().ensureActive()
        }
        try {
            val row = store.get(fileName)?.takeIf { it.generation == generation && it.hasPendingAssets }
                ?: return@withContext
            val uri = row.item.localFileUri ?: return@withContext
            fun current() = store.get(fileName)?.takeIf {
                it.generation == generation && it.item.status == DownloadStatus.Completed && it.item.localFileUri == uri
            }
            suspend fun processOne(subtitles: Boolean) {
                val slot = if (subtitles) subtitleSlot else markerSlot
                slot.withPermit {
                    val latest = current() ?: return@withPermit
                    if (!(if (subtitles) latest.subtitlesPending else latest.markersPending)) return@withPermit
                    val item = latest.item
                    val kind = if (subtitles) "subtitles" else "markers"
                    var metadata: OfflineSkipMetadata? = null
                    DownloadEvidence.event(item, "offline-$kind-start", subsystem = "media-assets")
                    val result = try {
                        val finished = withTimeoutOrNull(if (subtitles) subtitleTimeoutMs else 25_000L) {
                            if (subtitles) {
                                readSubtitles(item, uri)
                            } else {
                                val saved = item.offlineSkip
                                val found = if (saved != null && (saved.segments.isNotEmpty() ||
                                    System.currentTimeMillis() - saved.checkedAtMs in 0..60_000L)) saved
                                    else readMarkers(item)
                                val duration = item.verifiedMedia?.durationMs?.takeIf { it > 0 } ?: offlineVideoDuration(uri)
                                currentCoroutineContext().ensureActive()
                                if (current() != null) {
                                    metadata = if (duration > 0) found.copy(durationMs = duration,
                                        segments = found.segments.validOfflineSegments(duration)) else found
                                    item.copy(offlineSkip = metadata).saveOfflineSkipCompanion()
                                }
                            }
                            true
                        }
                        if (finished == true) "finished" else "timeout"
                    } catch (cancelled: CancellationException) {
                        // WorkManager will reschedule the unfinished branch after a stop.
                        throw cancelled
                    } catch (error: Exception) { error.javaClass.simpleName }
                    currentCoroutineContext().ensureActive()
                    store.update(fileName, generation) { live ->
                        if (live.item.localFileUri != uri || live.item.status != DownloadStatus.Completed) live
                        else if (subtitles) live.copy(subtitlesPending = false)
                        else live.copy(markersPending = false, item = live.item.copy(offlineSkip = metadata ?: live.item.offlineSkip))
                    }
                    DownloadEvidence.event(item, "offline-$kind-end", code = result,
                        severity = if (result == "finished") "INFO" else "WARN", subsystem = "media-assets")
                }
            }
            supervisorScope {
                val tracks = async { if (row.subtitlesPending) processOne(true) }
                val markers = async { if (row.markersPending) processOne(false) }
                tracks.await()
                markers.await()
            }
        } finally {
            owners.remove(generation, owner)
        }
    }
}

internal val AndroidDownloadTransfer.hasPendingAssets: Boolean
    get() = item.status == DownloadStatus.Completed && item.localFileUri != null && (subtitlesPending || markersPending)
