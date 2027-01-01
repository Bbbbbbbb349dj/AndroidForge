package com.nuvio.app.features.downloads

import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.takeWhile
import java.io.File
import java.net.URI

internal actual object DownloadsPlatformDownloader {
    // Transfers stream into a .part file and resume with a Range request.
    actual val restartKeepsProgress: Boolean = true
    actual val ownsQueue: Boolean = true
    actual fun mergeQueue(items: List<DownloadItem>): List<DownloadItem> {
        val records = managedTransfers().filter { it.ownerProfileId == com.nuvio.app.features.profiles.ProfileRepository.activeProfileId }.map { it.item }
        return (items.associateBy { it.id } + records.associateBy { it.id }).values.toList()
    }
    actual fun synchronizeQueue(items: List<DownloadItem>, previous: List<DownloadItem>) {
        val scheduler = downloadScheduler ?: return
        scheduler.store.importQueue(items, com.nuvio.app.features.profiles.ProfileRepository.activeProfileId,
            DownloadsSettingsRepository.downloadLocationUri.value)
        val old = previous.associateBy { it.id }
        val commands = items.filter { item ->
            val before = old[item.id]
            before != null && before.status != item.status &&
                (item.status == DownloadStatus.Paused || item.status == DownloadStatus.Queued)
        }
        if (commands.isNotEmpty()) scheduler.applyCommands(commands)
        DownloadQueueCoordinator.kick()
    }

    private var appContext: Context? = null
    private var downloadScheduler: AndroidDownloadScheduler? = null
    private val observerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun initialize(context: Context) {
        val scheduler = scheduler(context)
        DownloadQueueCoordinator.initialize(context, scheduler)
        PortableProgress.observe(context.applicationContext,scheduler)
    }

    @Synchronized
    internal fun scheduler(context: Context): AndroidDownloadScheduler {
        appContext = context.applicationContext
        return downloadScheduler ?: AndroidDownloadScheduler(context.applicationContext).also { downloadScheduler = it }
    }

    internal fun activeWorkerCount(): Int = downloadScheduler?.activeWorkerCount() ?: 0

    internal fun managedTransfers(): List<AndroidDownloadTransfer> =
        downloadScheduler?.store?.transfers?.value?.values?.toList().orEmpty()

    /** Build from persisted rows, even if the enqueue event has aged out of the log. */
    internal fun diagnosticBatchSnapshot(): Map<String, kotlinx.serialization.json.JsonObject> =
        managedTransfers().asSequence().filter { it.item.downloadBatchId != null }
            .take(4096).groupBy { requireNotNull(it.item.downloadBatchId) }.entries.take(256).associate { (id, rows) ->
                id to kotlinx.serialization.json.buildJsonObject {
                    put("persisted", rows.size)
                    DownloadStatus.entries.forEach { status -> put(status.name, rows.count { it.item.status == status }) }
                    put("recoveryClaims", rows.count { it.item.recoveryAttempted })
                    putJsonArray("episodes") {
                        rows.take(512).forEach { row ->
                            add(kotlinx.serialization.json.buildJsonObject {
                                put("taskId", com.nuvio.app.core.diagnostics.DownloadEvidence.task(row.item.id))
                                put("season", row.item.seasonNumber ?: -1)
                                put("episode", row.item.episodeNumber ?: -1)
                                put("status", row.item.status.name)
                            })
                        }
                    }
                }
            }

    /** Read-only bounded projection of persistent queue; no raw user data leaves the store. */
    internal fun diagnosticQueueSnapshot(): kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.buildJsonObject {
        val records = downloadScheduler?.store?.transfers?.value
        put("available", records != null)
        put("totalCount", records?.size ?: 0)
        put("truncated", (records?.size ?: 0) > 512)
        putJsonArray("tasks") {
            records?.values?.asSequence()?.take(512)?.forEach { transfer ->
                val item = transfer.item
                add(kotlinx.serialization.json.buildJsonObject {
                    put("taskId", com.nuvio.app.core.diagnostics.DownloadEvidence.task(item.id))
                    item.downloadBatchId?.let { put("batchId", it) }
                    put("workerActive", downloadScheduler?.ownsGeneration(transfer.generation) == true)
                    put("subtitlesPending", transfer.subtitlesPending)
                    put("markersPending", transfer.markersPending)
                    put("workerStarts", transfer.workerStarts)
                    put("transferAttempts", transfer.transferAttempts)
                    put("sourceSearchClaimed", item.recoveryAttempted)
                    put("sourceSearchRunning", item.recoverySearchInProgress)
                    put("replacementSelected", item.replacementSelected)
                    put("isolatedReplacement", transfer.isolatedReplacement)
                    put("previousDocumentRetained", transfer.originalPartialDocumentUri != null)
                    put("qualityFilter", item.recoveryFilters.quality != null)
                    put("languageFilter", item.recoveryFilters.languageCode != null)
                    put("saveSubtitles", item.recoveryFilters.saveSubtitles)
                    put("saveSkipMarkers", item.recoveryFilters.saveSkipMarkers)
                    put("status", item.status.name); put("downloadedBytes", item.downloadedBytes)
                    put("expectedBytes", item.totalBytes ?: -1L); put("retryCount", transfer.retryCount)
                    put("season", item.seasonNumber ?: -1); put("episode", item.episodeNumber ?: -1)
                    put("localFileRecorded", item.localFileUri != null)
                    put("partialDocumentRecorded", transfer.partialDocumentUri != null)
                    downloadScheduler?.directory?.let { dir ->
                        val name = item.fileName + ".part"
                        val original = File(dir, name)
                        val active = if (transfer.isolatedReplacement) File(File(dir, "replacements"), name) else original
                        put("localPartialBytes", if (active.isFile) active.length() else 0L)
                        if (transfer.isolatedReplacement) put("originalPartialBytes", if (original.isFile) original.length() else 0L)
                    }
                    put("skipMarkersRecorded", item.offlineSkip?.segments?.size ?: 0)
                    put("updatedAgeMs", (System.currentTimeMillis() - item.updatedAtEpochMs).coerceAtLeast(0L))
                })
            }
        }
    }

    actual fun restoreItem(item: DownloadItem): DownloadItem = downloadScheduler?.restore(item)
        ?: if (item.status == DownloadStatus.Downloading) item.copy(status = DownloadStatus.Paused) else item

    actual fun pauseRestoredItem(item: DownloadItem) { downloadScheduler?.pause(item.fileName) }

    actual fun clearUnfinishedTransfers() { downloadScheduler?.clearUnfinishedTransfers() }

    actual fun start(
        request: DownloadPlatformRequest,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
        onSuccess: (localFileUri: String, totalBytes: Long?) -> Unit,
        onFailure: (message: String) -> Unit,
        onPaused: () -> Unit,
        onQueued: () -> Unit,
        onActivity: (String?) -> Unit,
    ): DownloadsTaskHandle {
        val scheduler = checkNotNull(downloadScheduler) { "Downloads are not initialized" }
        val transfer = scheduler.enqueue(request.item)
        val observer = observerScope.launch {
            scheduler.store.transfers.map { it[request.destinationFileName] }
                .distinctUntilChanged()
                .takeWhile { current ->
                    if (current == null || current.generation != transfer.generation) return@takeWhile false
                    val item = current.item
                    onActivity(item.transferMessage)
                    when (item.status) {
                        DownloadStatus.Downloading -> onProgress(item.downloadedBytes, item.totalBytes)
                        DownloadStatus.Completed -> onSuccess(checkNotNull(item.localFileUri), item.totalBytes)
                        DownloadStatus.Failed -> onFailure(item.errorMessage ?: "Download failed")
                        DownloadStatus.Paused -> onPaused()
                        DownloadStatus.Queued -> onQueued()
                    }
                    item.status == DownloadStatus.Downloading
                }.collect()
        }
        return object : DownloadsTaskHandle {
            override fun cancel() {
                observer.cancel()
                if (scheduler.store.get(request.destinationFileName)?.generation == transfer.generation) {
                    scheduler.pause(request.destinationFileName)
                }
            }
        }
    }

    actual fun removeFile(localFileUri: String?): Boolean {
        if (localFileUri.isNullOrBlank()) return false
        if (AndroidDownloadExport.isContentUri(localFileUri)) {
            DownloadSubtitleStorage(localFileUri).remove()
            return AndroidDownloadExport.delete(localFileUri)
        }
        val file = localFileUri.toLocalFileOrNull() ?: return false
        return runCatching { file.delete() }.getOrDefault(false)
    }

    actual fun removePartialFile(destinationFileName: String): Boolean {
        val scheduler = downloadScheduler ?: return false
        scheduler.remove(destinationFileName)
        return true
    }

    actual fun resolveLocalFileUri(localFileUri: String?, destinationFileName: String): String? {
        if (localFileUri != null && AndroidDownloadExport.isContentUri(localFileUri)) {
            if (appContext != null && AndroidDownloadExport.exists(localFileUri)) return localFileUri
        }
        localFileUri
            ?.toLocalFileOrNull()
            ?.takeIf { it.exists() }
            ?.let { return it.toURI().toString() }

        val context = appContext ?: return null
        val fileName = destinationFileName.trim().takeIf { it.isNotBlank() }
            ?: localFileUri
                ?.toLocalFileOrNull()
                ?.name
                ?.takeIf { it.isNotBlank() }
            ?: return null
        val downloadsDir = File(context.filesDir, "downloads")
        val localFile = File(downloadsDir, fileName)
        return localFile.takeIf { it.exists() }?.toURI()?.toString()
    }

    actual fun openDownloadsDirectory(): Boolean {
        val context = appContext ?: return false
        val treeUri = DownloadsSettingsRepository.run {
            ensureLoaded()
            downloadLocationUri.value
        }
        val customUri = treeUri
            ?.takeIf { AndroidDownloadExport.writableFolder(it) != null }
            ?.let(AndroidDownloadExport::treeDocumentUri)
        val downloadsDir = File(context.filesDir, "downloads").apply { mkdirs() }
        val uri = customUri ?: runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                downloadsDir,
            )
        }.getOrNull() ?: return false

        val intents = listOf(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "resource/folder")
            },
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "vnd.android.document/directory")
            },
            Intent(Intent.ACTION_VIEW).apply {
                data = uri
            },
        )

        return intents.any { intent ->
            intent.addCategory(Intent.CATEGORY_DEFAULT)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.addFlags(Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)

            runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }
    }
}

private fun String.toLocalFileOrNull(): File? {
    return runCatching {
        if (startsWith("file:")) {
            File(URI(this))
        } else {
            File(this)
        }
    }.getOrNull()
}
