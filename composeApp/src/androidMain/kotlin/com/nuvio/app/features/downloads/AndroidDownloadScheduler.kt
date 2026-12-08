package com.nuvio.app.features.downloads

import android.app.job.JobInfo
import android.app.job.JobScheduler
import kotlinx.coroutines.Job
import android.content.ComponentName
import android.content.Context
import android.net.Network
import android.os.Build
import android.os.PersistableBundle
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool

internal class AndroidDownloadScheduler(val context: Context) {
    val store = AndroidDownloadStore(File(context.filesDir, "download-transfers"))
    val directory = File(context.filesDir, "downloads")
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Nuvio Enhanced: in-process foreground pool used when JobScheduler's user-initiated
    // quota (about 5 jobs on many devices) refuses to schedule another transfer, so total
    // download concurrency follows the user-selected policy, including Unlimited.
    private val foregroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val foregroundRuns = ConcurrentHashMap<String, Job>()

    init {
        AndroidDownloadExport.initialize(context)
    }

    fun enqueue(item: DownloadItem): AndroidDownloadTransfer {
        val previous = store.get(item.fileName)
        val exportTreeUri = DownloadsSettingsRepository.run {
            ensureLoaded()
            downloadLocationUri.value
        }?.takeIf { it.isNotBlank() }
        val transfer = store.begin(item, exportTreeUri)
        previous?.takeIf { it.item.id == item.id }?.partialDocumentUri
            ?.takeIf { it != transfer.partialDocumentUri }
            ?.let { stale -> cleanupScope.launch { AndroidDownloadExport.delete(stale) } }
        val existing = previous?.generation == transfer.generation
        if (existing && Build.VERSION.SDK_INT >= 34 &&
            (jobScheduler().getPendingJob(transfer.jobId) != null || foregroundRuns[item.fileName]?.isActive == true)
        ) return transfer
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                check(jobScheduler().schedule(buildJob(transfer)) == JobScheduler.RESULT_SUCCESS) {
                    "Android could not start the download. Open the app and try again."
                }
            } else {
                val work = OneTimeWorkRequestBuilder<DownloadsTransferWorker>()
                    .setInputData(workDataOf(FILE_NAME to item.fileName, GENERATION to transfer.generation))
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(if (mobileDataAllowed()) NetworkType.CONNECTED else NetworkType.UNMETERED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build()
                val operation = WorkManager.getInstance(context).enqueueUniqueWork(
                    workName(transfer), if (existing) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE, work,
                )
                operation.result.addListener({
                    try {
                        operation.result.get()
                    } catch (error: Exception) {
                        fail(transfer, error)
                        notifyCurrent(item.fileName)
                    }
                }, ContextCompat.getMainExecutor(context))
            }
        } catch (error: Exception) {
            if (Build.VERSION.SDK_INT >= 34) {
                // Nuvio Enhanced: bypass the user-initiated job quota with the foreground pool.
                Log.w(TAG, "JobScheduler refused the download job; running in the foreground pool", error)
                launchInForegroundPool(transfer)
            } else {
                fail(transfer, error)
            }
        }
        return store.get(item.fileName) ?: transfer
    }

    private fun launchInForegroundPool(transfer: AndroidDownloadTransfer) {
        val fileName = transfer.item.fileName
        foregroundRuns[fileName]?.takeIf { it.isActive }?.let { return }
        val run = foregroundScope.launch {
            var current = transfer
            while (isActive(current)) {
                DownloadsLiveStatusPlatform.initialize(context)
                val retry = execute(current, onProgress = { updated ->
                    DownloadsLiveStatusPlatform.notifyTransfer(updated.item)
                })
                notifyCurrent(fileName)
                if (!retry) break
                // Retry this owner only after execute closed its sink. Rescheduling here
                // used to find this same active run and silently drop the retry.
                kotlinx.coroutines.delay(2_000L * (current.retryCount + 1))
                current = store.get(fileName)?.takeIf { it.generation == transfer.generation } ?: break
            }
        }
        foregroundRuns[fileName] = run
        run.invokeOnCompletion { foregroundRuns.remove(fileName, run) }
    }

    @RequiresApi(34)
    internal fun buildJob(transfer: AndroidDownloadTransfer): JobInfo =
        JobInfo.Builder(transfer.jobId, ComponentName(context, DownloadsTransferJobService::class.java))
            .setUserInitiated(true)
            // Matches DownloadNetworkGuard's unmetered rule, so the queue and the OS agree.
            .setRequiredNetworkType(if (mobileDataAllowed()) JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_UNMETERED)
            .setPersisted(true)
            .setEstimatedNetworkBytes(transfer.item.totalBytes ?: JobInfo.NETWORK_BYTES_UNKNOWN.toLong(), 0L)
            .setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .setExtras(PersistableBundle().apply {
                putString(FILE_NAME, transfer.item.fileName)
                putString(GENERATION, transfer.generation)
            })
            .build()

    private fun mobileDataAllowed(): Boolean {
        DownloadsSettingsRepository.ensureLoaded()
        return DownloadsSettingsRepository.allowMobileDataDownloads.value
    }

    @RequiresApi(34)
    private fun jobScheduler(): JobScheduler =
        context.getSystemService(JobScheduler::class.java).forNamespace(JOB_NAMESPACE)

    fun restore(item: DownloadItem): DownloadItem {
        var transfer = store.get(item.fileName)?.takeIf { it.item.id == item.id }
            ?: return if (item.status == DownloadStatus.Downloading) {
                item.copy(status = DownloadStatus.Paused, errorMessage = null)
            } else item
        if (transfer.item.status == DownloadStatus.Downloading && Build.VERSION.SDK_INT >= 34 &&
            jobScheduler().getPendingJob(transfer.jobId) == null && foregroundRuns[item.fileName]?.isActive != true) {
            reschedule(item.fileName)
            transfer = store.get(item.fileName) ?: transfer
        }
        return (if (item.status == DownloadStatus.Queued) item else transfer.item.copy(
            offlineSkip = listOfNotNull(item.offlineSkip, transfer.item.offlineSkip).maxByOrNull { it.checkedAtMs }
        )).restoreOfflineSkipCompanion()
    }

    fun reschedule(fileName: String) {
        val transfer = store.get(fileName) ?: return
        if (transfer.item.status != DownloadStatus.Downloading) return
        val scheduled = if (Build.VERSION.SDK_INT >= 34) {
            try {
                jobScheduler().schedule(buildJob(transfer)) == JobScheduler.RESULT_SUCCESS
            } catch (error: Exception) {
                Log.w(TAG, "Could not reschedule download $fileName", error)
                false
            }
        } else false
        if (!scheduled) pause(fileName)
    }

    fun pause(fileName: String) {
        val transfer = store.get(fileName) ?: return
        if (transfer.item.status != DownloadStatus.Downloading) return
        val paused = store.update(fileName, transfer.generation) {
            it.copy(item = it.item.copy(status = DownloadStatus.Paused, errorMessage = null))
        }
        cancelScheduled(transfer)
        paused?.let { DownloadsLiveStatusPlatform.notifyTransfer(it.item) }
    }

    fun remove(fileName: String) {
        val transfer = store.get(fileName)
        store.remove(fileName)
        transfer?.let(::cancelScheduled)
        transfer?.let { DownloadsLiveStatusPlatform.removeNotification(it.item.id) }
        cleanupScope.launch {
            lock(fileName).withLock {
                if (store.get(fileName) == null) {
                    File(directory, "$fileName.part").delete()
                    transfer?.partialDocumentUri?.let(AndroidDownloadExport::delete)
                    DownloadSubtitleStorage(File(directory, fileName).toURI().toString()).remove()
                }
            }
        }
    }

    fun clearUnfinishedTransfers() {
        store.transfers.value.values
            .filter { it.item.status != DownloadStatus.Completed }
            .map { it.item.fileName }
            .forEach(::remove)
    }

    private fun cancelScheduled(transfer: AndroidDownloadTransfer) {
        if (Build.VERSION.SDK_INT >= 34) jobScheduler().cancel(transfer.jobId)
        else WorkManager.getInstance(context).cancelUniqueWork(workName(transfer))
    }

    suspend fun execute(
        initialTransfer: AndroidDownloadTransfer,
        network: Network? = null,
        onProgress: (AndroidDownloadTransfer) -> Unit,
    ): Boolean = lock(initialTransfer.item.fileName).withLock {
        val fileName = initialTransfer.item.fileName
        var transfer = store.get(fileName)?.takeIf { it.generation == initialTransfer.generation } ?: return@withLock false
        if (!isActive(transfer)) return@withLock false
        if (transfer.item.needsQueuedSourceRefresh(System.currentTimeMillis())) {
            DownloadSourceRefresh.resolve(transfer.item)?.let { refreshed ->
                // Do not trust validators across renewed URLs: replay/compare an existing direct prefix.
                val updated = updateActive(transfer) { it.copy(item = refreshed, validator = null) }
                if (updated != null) transfer = updated
            }
            if (!isActive(transfer)) return@withLock false
        }
        val destination = File(directory, fileName)
        val client = if (network != null) {
            downloadHttpClient.newBuilder()
                .socketFactory(network.socketFactory)
                .dns { network.getAllByName(it).toList() }
                .connectionPool(ConnectionPool())
                .build()
        } else downloadHttpClient
        val skipMetadata = CoroutineScope(currentCoroutineContext()).async {
            try { fetchOfflineSkipMetadata(transfer.item) }
            catch (e: CancellationException) { throw e } catch (_: Exception) { transfer.item.offlineSkip }
        }
        suspend fun completedSkip(mediaUri: String): OfflineSkipMetadata? = try {
            val duration = offlineVideoDuration(mediaUri)
            (skipMetadata.await() ?: transfer.item.offlineSkip)?.let { metadata ->
                metadata.copy(durationMs = duration, segments = metadata.segments.validOfflineSegments(duration))
            }?.also { metadata ->
                transfer.item.copy(localFileUri = destination.toURI().toString(), offlineSkip = metadata).saveOfflineSkipCompanion()
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { transfer.item.offlineSkip }
        val subtitles = CoroutineScope(currentCoroutineContext()).launch {
            try {
                DownloadSubtitles.prepare(transfer.item, destination.toURI().toString())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Subtitle preparation failed for $fileName", error)
            }
        }
        try {
            var lastProgressAt = 0L
            val onHeaders: (Long?, String?) -> Unit = { total, validator ->
                updateActive(transfer) { it.copy(validator = validator, item = it.item.copy(totalBytes = total ?: it.item.totalBytes)) }
            }
            val reportProgress: (Long, Long?) -> Unit = { bytes, total ->
                val now = SystemClock.elapsedRealtime()
                if (now - lastProgressAt >= 1_000L || bytes == total) {
                    lastProgressAt = now
                    updateActive(transfer) {
                        it.copy(
                            item = it.item.copy(downloadedBytes = bytes, totalBytes = total ?: it.item.totalBytes),
                        )
                    }?.let(onProgress)
                }
            }

            val exportFolder = transfer.exportTreeUri?.let { treeUri ->
                AndroidDownloadExport.writableFolder(treeUri).also {
                    if (it == null) Log.w(TAG, "Download location unavailable, keeping $fileName in app storage")
                }
            }
            val partialDocument = if (exportFolder != null && !destination.isFile) {
                directPartial(transfer, exportFolder)
            } else null
            if (!isActive(transfer)) return@withLock false

            if (partialDocument != null) {
                transferAndroidDownload(
                    item = transfer.item,
                    sink = AndroidDownloadExport.sink(partialDocument),
                    validator = transfer.validator,
                    client = client,
                    onHeaders = onHeaders,
                    onProgress = reportProgress,
                )
                currentCoroutineContext().ensureActive()
                subtitles.join()
                val metadata = completedSkip(partialDocument.toString())
                updateActive(transfer) { current ->
                    val finalUri = AndroidDownloadExport.finalizePartial(partialDocument, fileName).toString()
                    runCatching { AndroidDownloadExport.moveSubtitles(destination, finalUri) }
                    val bytes = AndroidDownloadExport.sink(finalUri).length()
                    if (bytes <= 0L || (current.item.totalBytes != null && bytes != current.item.totalBytes)) {
                        throw IOException("Final document size does not match the complete transfer")
                    }
                    current.copy(
                        partialDocumentUri = null,
                        item = current.item.copy(
                            status = DownloadStatus.Completed,
                            localFileUri = finalUri,
                            offlineSkip = metadata,
                            downloadedBytes = bytes,
                            totalBytes = bytes,
                            errorMessage = null,
                        ),
                    )
                }
                return@withLock false
            }

            val partialFile = File(directory, "$fileName.part")
            if (!destination.isFile) {
                transferAndroidDownload(
                    item = transfer.item,
                    sink = FileDownloadSink(partialFile),
                    validator = transfer.validator,
                    client = client,
                    onHeaders = onHeaders,
                    onProgress = reportProgress,
                )
            }
            currentCoroutineContext().ensureActive()
            if (!isActive(transfer)) return@withLock false
            subtitles.join()
            if (!destination.isFile && !partialFile.renameTo(destination)) {
                throw IOException("Could not finalize the downloaded file")
            }
            val bytes = destination.length()
            val expected = store.get(fileName)?.item?.totalBytes
            if (bytes <= 0L || (expected != null && bytes != expected)) {
                destination.delete()
                throw IOException("Final file size does not match the complete transfer; retry to download again")
            }
            val metadata = completedSkip(destination.toURI().toString())
            val exportedUri = exportFolder?.let { AndroidDownloadExport.copyInto(it, destination).toString() }
            val completed = updateActive(transfer) { current ->
                if (exportedUri != null) {
                    AndroidDownloadExport.moveSubtitles(destination, exportedUri)
                    destination.delete()
                }
                current.copy(item = current.item.copy(
                    status = DownloadStatus.Completed,
                    localFileUri = exportedUri ?: destination.toURI().toString(),
                    offlineSkip = metadata,
                    downloadedBytes = bytes,
                    totalBytes = bytes,
                    errorMessage = null,
                ))
            }
            if (exportedUri != null && completed?.item?.localFileUri != exportedUri) {
                AndroidDownloadExport.delete(exportedUri)
            }
            false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (!isActive(transfer)) return@withLock false
            if (error is DownloadHttpException && error.statusCode in setOf(401, 403, 404, 410) && transfer.retryCount < 4) {
                val current = store.get(fileName)?.takeIf { it.generation == transfer.generation } ?: return@withLock false
                val refreshed = DownloadSourceRefresh.resolve(current.item)
                currentCoroutineContext().ensureActive()
                if (!isActive(transfer)) return@withLock false
                if (refreshed != null) {
                    updateActive(transfer) { it.copy(item = refreshed, validator = null, retryCount = it.retryCount + 1) }
                    return@withLock true
                }
                fail(transfer, IOException("Source access failed (HTTP ${error.statusCode}); no safe matching renewal was available. Partial data was kept. Open sources to reselect, or explicitly restart."))
                return@withLock false
            }
            val retry = shouldRetryAndroidDownload(error, transfer.retryCount)
            if (retry) updateActive(transfer) { it.copy(retryCount = it.retryCount + 1) }
            else fail(transfer, error)
            retry
        } finally {
            subtitles.cancel()
            skipMetadata.cancel()
            if (network != null) withContext(NonCancellable + Dispatchers.IO) { client.connectionPool.evictAll() }
        }
    }

    private fun directPartial(
        transfer: AndroidDownloadTransfer,
        folder: androidx.documentfile.provider.DocumentFile,
    ): String? {
        val current = store.get(transfer.item.fileName)?.takeIf { it.generation == transfer.generation }
            ?: return null
        if (!current.directWrite) return null
        current.partialDocumentUri?.takeIf(AndroidDownloadExport::exists)?.let { return it }
        if (File(directory, "${transfer.item.fileName}.part").isFile) return null
        val created = AndroidDownloadExport.createPartial(folder, transfer.item.fileName)
        val usable = created?.takeIf(AndroidDownloadExport::probeDirectWrite)
        if (created != null && usable == null) AndroidDownloadExport.delete(created.toString())
        val updated = updateActive(transfer) {
            it.copy(partialDocumentUri = usable?.toString(), directWrite = usable != null)
        }
        if (updated?.partialDocumentUri != usable?.toString()) {
            usable?.let { AndroidDownloadExport.delete(it.toString()) }
            return null
        }
        if (usable == null) Log.i(TAG, "Download location can't be written in place, staging ${transfer.item.fileName}")
        return usable?.toString()
    }

    fun isActive(transfer: AndroidDownloadTransfer): Boolean = store.get(transfer.item.fileName)?.let {
        it.generation == transfer.generation && it.item.status == DownloadStatus.Downloading
    } == true

    fun fail(transfer: AndroidDownloadTransfer, error: Exception) {
        updateActive(transfer) {
            it.copy(item = it.item.copy(status = DownloadStatus.Failed, errorMessage = error.message ?: "Download failed"))
        }
    }

    fun notifyCurrent(fileName: String) {
        store.get(fileName)?.let { DownloadsLiveStatusPlatform.notifyTransfer(it.item) }
    }

    private fun updateActive(
        transfer: AndroidDownloadTransfer,
        update: (AndroidDownloadTransfer) -> AndroidDownloadTransfer,
    ): AndroidDownloadTransfer? = store.update(transfer.item.fileName, transfer.generation) {
        if (it.item.status == DownloadStatus.Downloading) {
            update(it).let { changed -> changed.copy(item = changed.item.copy(updatedAtEpochMs = System.currentTimeMillis())) }
        } else it
    }

    private fun lock(fileName: String): Mutex = locks.computeIfAbsent(fileName) { Mutex() }
    private fun workName(transfer: AndroidDownloadTransfer) = "nuvio-download-${transfer.jobId}"

    companion object {
        const val FILE_NAME = "download_file_name"
        const val GENERATION = "download_generation"
        const val JOB_NAMESPACE = "nuvio-downloads"
        private const val TAG = "NuvioDownloads"
    }
}

internal fun shouldRetryAndroidDownload(error: Exception, retries: Int): Boolean =
    retries < 4 && when (error) {
        is DownloadResumeException -> false
        is DownloadHttpException -> error.statusCode == 408 || error.statusCode == 429 || error.statusCode in 500..599
        is IOException -> true
        else -> false
    }
