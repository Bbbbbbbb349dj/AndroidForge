package com.nuvio.app.features.downloads

import com.nuvio.app.core.diagnostics.DownloadEvidence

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

internal class AndroidDownloadScheduler(
    val context: Context,
    private val transferClient: okhttp3.OkHttpClient = downloadHttpClient,
    private val prepareSubtitles: suspend (DownloadItem, String) -> Unit = { item, uri -> DownloadSubtitles.prepare(item, uri) },
    private val sidecarGraceMs: Long = 30_000L,
    transferStore: AndroidDownloadStore? = null,
    private val backend: DownloadBackend = CloudStreamDownloadBackend(context),
    private val networkAllowed: () -> Boolean = { DownloadQueueCoordinator.networkAllowed(context) },
) {
    val store = transferStore ?: AndroidDownloadStore(File(context.filesDir, "download-transfers"))
    val directory = File(context.filesDir, "downloads")
    private val executions = ConcurrentHashMap<String, kotlinx.coroutines.Job>()
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
        DownloadEvidence.event(transfer.item, "worker-schedule", mapOf("jobId" to transfer.jobId.toLong(),
            "resumeBytes" to transfer.item.downloadedBytes, "externalDestination" to if (exportTreeUri != null) 1L else 0L))
        previous?.takeIf { it.item.id == item.id }?.partialDocumentUri
            ?.takeIf { it != transfer.partialDocumentUri }
            ?.let { stale -> cleanupScope.launch { AndroidDownloadExport.delete(stale) } }
        val existing = previous?.generation == transfer.generation
        if (existing && Build.VERSION.SDK_INT >= 34 &&
            jobScheduler().getPendingJob(transfer.jobId) != null
        ) return transfer
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                check(jobScheduler().schedule(buildJob(transfer)) == JobScheduler.RESULT_SUCCESS) {
                    "Android could not start the download. Open the app and try again."
                }
            } else {
                enqueuePersistentWorker(transfer, existing)
            }
        } catch (error: Exception) {
            if (Build.VERSION.SDK_INT >= 34) {
                DownloadEvidence.event(transfer.item, "scheduler-fallback", severity = "WARN", code = error.javaClass.simpleName, subsystem = "download-recovery")
                Log.w(TAG, "JobScheduler refused the job; using persistent foreground work", error)
                try { enqueuePersistentWorker(transfer, existing) }
                catch (fallbackError: Exception) { fail(transfer, fallbackError) }
            } else {
                fail(transfer, error)
            }
        }
        return store.get(item.fileName) ?: transfer
    }

    private fun enqueuePersistentWorker(transfer: AndroidDownloadTransfer, existing: Boolean) {
        store.update(transfer.item.fileName, transfer.generation) { it.copy(workManagerFallback = true) }
        val work = OneTimeWorkRequestBuilder<DownloadsTransferWorker>()
            .setInputData(workDataOf(FILE_NAME to transfer.item.fileName, GENERATION to transfer.generation))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (mobileDataAllowed()) NetworkType.CONNECTED else NetworkType.UNMETERED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        val operation = WorkManager.getInstance(context).enqueueUniqueWork(
            workName(transfer), if (existing) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE, work,
        )
        operation.result.addListener({
            try { operation.result.get() }
            catch (error: Exception) { fail(transfer, error); notifyCurrent(transfer.item.fileName) }
        }, ContextCompat.getMainExecutor(context))
    }

    /** Retry while this execution still owns its job, not via an opaque OS backoff with a frozen UI. */
    suspend fun executeUntilSettled(
        initial: AndroidDownloadTransfer,
        network: Network? = null,
        onProgress: (AndroidDownloadTransfer) -> Unit,
    ) = withContext(Dispatchers.IO) {
        if (!isActive(initial)) return@withContext
        val owner = requireNotNull(currentCoroutineContext()[Job])
        var admitted: Int
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!isActive(initial)) return@withContext
            var predecessor: Job? = null
            admitted = synchronized(executions) {
                predecessor = executions[initial.generation]
                if (predecessor != null) 0
                else {
                    val policy = DownloadQueuePolicy.current().let {
                        it.copy(maxDownloads = minOf(it.maxDownloads, DownloadResourceBudget.runtimeActiveLimit()),
                            isNetworkAllowed = networkAllowed())
                    }
                    val active = store.transfers.value.values.filter { executions.containsKey(it.generation) }.map { it.item }
                    if (executions.size >= policy.maxDownloads || !policy.canStart(initial.item.showKey, active)) -1
                    else { executions[initial.generation] = owner; 1 }
                }
            }
            if (admitted != 0) break
            // A new OS execution can arrive while the old worker is still releasing
            // sockets/cache. Wait for that owner instead of finishing the replacement job.
            val previous = predecessor ?: continue
            if (previous === owner) return@withContext
            previous.join()
        }
        if (admitted < 0) {
            deferExecution(initial, "Waiting for available download resources")
            return@withContext
        }
        DownloadEvidence.event(initial.item, "worker-start", mapOf("resumeBytes" to initial.item.downloadedBytes,
            "retryCount" to initial.retryCount.toLong(), "networkBound" to if (network != null) 1L else 0L,
            "activeWorkers" to executions.size.toLong(), "heapPercent" to DownloadResourceBudget.heapPercent().toLong()))
        try {
            if (initial.item.recoverySearchInProgress && !initial.item.replacementSelected) {
                fail(initial, IOException("Replacement search was interrupted; retry manually."))
                notifyCurrent(initial.item.fileName)
                return@withContext
            }
            runDownloadRetryLoop { _ ->
                val current = store.get(initial.item.fileName)?.takeIf { it.generation == initial.generation }
                    ?: return@runDownloadRetryLoop false
                if (!isActive(current)) return@runDownloadRetryLoop false
                if (DownloadResourceBudget.runtimeActiveLimit() == 0) {
                    deferExecution(current, "Waiting for available memory")
                    return@runDownloadRetryLoop false
                }
                if (!networkAllowed()) {
                    updateActive(current) { it.copy(item = it.item.copy(status = DownloadStatus.Queued, transferMessage = "Waiting for network")) }
                    return@runDownloadRetryLoop false
                }
                val serverWait = current.retryNotBeforeEpochMs - System.currentTimeMillis()
                if (serverWait > 0) {
                    DownloadEvidence.event(current.item, "retry-wait", mapOf("delayMs" to serverWait, "retryCount" to current.retryCount.toLong()), subsystem = "download-recovery")
                    updateActive(current) { it.copy(item = it.item.copy(transferMessage = "Server requested a pause · retrying automatically")) }?.let(onProgress)
                    kotlinx.coroutines.delay(serverWait)
                    currentCoroutineContext().ensureActive()
                    if (store.get(current.item.fileName)?.generation != current.generation || !isActive(current)) return@runDownloadRetryLoop false
                }
                val retry = execute(current, network, onProgress)
                if (retry) {
                    updateActive(current) { it.copy(item = it.item.copy(transferMessage = "Connection interrupted · retry ${store.get(initial.item.fileName)?.retryCount ?: 0}/4")) }
                        ?.let(onProgress)
                }
                retry
            }
            val failed = store.get(initial.item.fileName)?.takeIf {
                it.generation == initial.generation && it.recoveryEligible &&
                    it.item.status == DownloadStatus.Failed && !it.item.recoveryAttempted
            }
            if (failed != null && networkAllowed() && DownloadResourceBudget.runtimeActiveLimit() > 0) {
                val replacement = recoverOnce(failed, onProgress)
                if (replacement != null) execute(replacement, network, onProgress)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { fail(initial, error) }
        finally {
            executions.remove(initial.generation, owner)
            DownloadEvidence.event(initial.item, "worker-owner-released", subsystem = "download-recovery")
            if (store.get(initial.item.fileName)?.item?.status == DownloadStatus.Completed) {
                withContext(NonCancellable + Dispatchers.IO) { CloudStreamDownloadBackend.cleanup(context, initial.item.fileName) }
            }
            DownloadQueueCoordinator.kick()
        }
        notifyCurrent(initial.item.fileName)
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

    fun restore(item: DownloadItem): DownloadItem = store.get(item.fileName)?.takeIf { it.item.id == item.id }?.item
        ?.copy(offlineSkip = item.offlineSkip ?: store.get(item.fileName)?.item?.offlineSkip)?.restoreOfflineSkipCompanion() ?: item

    internal suspend fun hasExecutionOwner(transfer: AndroidDownloadTransfer): Boolean {
        // Cancelling owners still own their generation until backend cleanup finishes.
        if (executions.containsKey(transfer.generation)) return true
        if (Build.VERSION.SDK_INT >= 34 && jobScheduler().getPendingJob(transfer.jobId) != null) return true
        return try {
            WorkManager.getInstance(context).getWorkInfosForUniqueWork(workName(transfer))
                .get(5, TimeUnit.SECONDS).any { !it.state.isFinished }
        } catch (_: Exception) { true } // Query failure is not permission to duplicate a possibly running transfer.
    }

    internal fun cancelOwnership(fileName: String) {
        store.get(fileName)?.let { transfer ->
            executions[transfer.generation]?.cancel()
            cancelScheduled(transfer)
        }
    }

    /** Requeue without deleting partial files, resetting retry history, or replacing an active generation. */
    internal fun deferExecution(transfer: AndroidDownloadTransfer, message: String) {
        updateActive(transfer) { it.copy(item = it.item.copy(status = DownloadStatus.Queued, transferMessage = message)) }
        DownloadEvidence.event(transfer.item, "worker-deferred", mapOf("activeWorkers" to executions.size.toLong(),
            "heapPercent" to DownloadResourceBudget.heapPercent().toLong()), subsystem = "download-recovery")
        DownloadQueueCoordinator.kick()
    }

    internal fun activeWorkerCount(): Int = executions.size

    fun pause(fileName: String) {
        val transfer = store.get(fileName) ?: return
        if (transfer.item.status != DownloadStatus.Downloading) return
        val paused = store.update(fileName, transfer.generation) {
            it.copy(item = it.item.copy(status = DownloadStatus.Paused, errorMessage = null))
        }
        executions[transfer.generation]?.cancel()
        cancelScheduled(transfer)
        DownloadQueueCoordinator.kick()
        paused?.let { DownloadsLiveStatusPlatform.notifyTransfer(it.item) }
    }

    fun remove(fileName: String) {
        val transfer = store.get(fileName)
        store.remove(fileName)
        transfer?.let { executions[it.generation]?.cancel(); cancelScheduled(it) }
        transfer?.let { DownloadsLiveStatusPlatform.removeNotification(it.item.id) }
        cleanupScope.launch {
            lock(fileName).withLock {
                if (store.get(fileName) == null) {
                    CloudStreamDownloadBackend.cleanup(context, fileName)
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
        WorkManager.getInstance(context).cancelUniqueWork(workName(transfer))
    }

    suspend fun execute(
        initialTransfer: AndroidDownloadTransfer,
        network: Network? = null,
        onProgress: (AndroidDownloadTransfer) -> Unit,
    ): Boolean = lock(initialTransfer.item.fileName).withLock {
        val fileName = initialTransfer.item.fileName
        var transfer = store.get(fileName)?.takeIf { it.generation == initialTransfer.generation } ?: return@withLock false
        if (!isActive(transfer)) return@withLock false
        updateActive(transfer) { it.copy(item = it.item.copy(transferMessage = "Connecting to source…")) }?.let(onProgress)
        if (!transfer.item.recoveryAttempted && transfer.item.downloadedBytes == 0L &&
            transfer.item.needsQueuedSourceRefresh(System.currentTimeMillis())) {
            DownloadEvidence.event(transfer.item, "queued-source-refresh-start", subsystem = "download-recovery")
            updateActive(transfer) { it.copy(item = it.item.copy(transferMessage = "Refreshing the selected source…")) }?.let(onProgress)
            val refreshedQueuedSource = DownloadSourceRefresh.resolve(transfer.item)
            DownloadEvidence.event(transfer.item, "queued-source-refresh-result", severity = if (refreshedQueuedSource == null) "WARN" else "INFO",
                code = if (refreshedQueuedSource == null) "unavailable" else "resolved", subsystem = "download-recovery")
            refreshedQueuedSource?.let { refreshed ->
                // The manager checks its original persisted validator against the renewed source; never replay a saved prefix.
                val updated = updateActive(transfer) { it.copy(item = refreshed, validator = null) }
                if (updated != null) transfer = updated
            }
            if (refreshedQueuedSource == null) updateActive(transfer) { it.copy(item = it.item.copy(sourceResolvedAtEpochMs = System.currentTimeMillis())) }?.let { transfer = it }
            if (!isActive(transfer)) return@withLock false
        }
        val destination = File(directory, fileName)
        val client = if (network != null) {
            transferClient.newBuilder()
                .socketFactory(network.socketFactory)
                .dns { network.getAllByName(it).toList() }
                .connectionPool(ConnectionPool())
                .build()
        } else transferClient
        val skipMetadata = CoroutineScope(currentCoroutineContext()).async {
            try { if (transfer.item.recoveryFilters.saveSkipMarkers) kotlinx.coroutines.withTimeoutOrNull(8_000L) { fetchOfflineSkipMetadata(transfer.item) } else null }
            catch (e: CancellationException) { throw e } catch (_: Exception) { transfer.item.offlineSkip }
        }
        suspend fun completedSkip(mediaUri: String): OfflineSkipMetadata? = try {
            val duration = offlineVideoDuration(mediaUri)
            (kotlinx.coroutines.withTimeoutOrNull(2_000L) { skipMetadata.await() } ?: transfer.item.offlineSkip)?.let { metadata ->
                metadata.copy(durationMs = duration, segments = metadata.segments.validOfflineSegments(duration))
            }?.also { metadata ->
                transfer.item.copy(localFileUri = destination.toURI().toString(), offlineSkip = metadata).saveOfflineSkipCompanion()
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { transfer.item.offlineSkip }
        val subtitles = CoroutineScope(currentCoroutineContext()).launch {
            try {
                prepareSubtitles(transfer.item, destination.toURI().toString())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                DownloadEvidence.event(transfer.item, "subtitle-preparation-failed", severity = "WARN", code = error.javaClass.simpleName, subsystem = "media-assets")
                Log.w(TAG, "Subtitle preparation failed for $fileName", error)
            }
        }
        try {
            var lastProgressAt = 0L
            var lastEvidenceAt = SystemClock.elapsedRealtime()
            var lastEvidenceBytes = transfer.item.downloadedBytes
            val attemptStarted = lastEvidenceAt
            DownloadEvidence.event(transfer.item, "transfer-attempt", mapOf("retryCount" to transfer.retryCount.toLong(), "resumeBytes" to lastEvidenceBytes))
            var lastPhaseAt = 0L
            var previousPhase: String? = null
            val reportPhase: (String?) -> Unit = { message ->
                val now = SystemClock.elapsedRealtime()
                if (message != previousPhase && (message == null || previousPhase == null || now - lastPhaseAt >= 1_000L)) {
                    previousPhase = message
                    lastPhaseAt = now
                    updateActive(transfer) { it.copy(item = it.item.copy(transferMessage = message)) }?.let(onProgress)
                }
            }
            val onHeaders: (Long?, String?) -> Unit = { total, validator ->
                DownloadEvidence.event(transfer.item, "transfer-headers", mapOf("expectedBytes" to (total ?: -1L),
                    "validatorPresent" to if (validator != null) 1L else 0L, "elapsedMs" to (SystemClock.elapsedRealtime() - attemptStarted)))
                updateActive(transfer) { it.copy(validator = validator, item = it.item.copy(totalBytes = total)) }
            }
            val reportProgress: (Long, Long?) -> Unit = { bytes, total ->
                val maxBytes = transfer.item.recoveryFilters.maximumSizeMb?.times(1_000_000L)
                if (maxBytes != null && (bytes > maxBytes || (total ?: 0L) > maxBytes)) throw DownloadPreferenceException("Download exceeds selected size limit")

                val now = SystemClock.elapsedRealtime()
                if (now - lastEvidenceAt >= 5_000L || bytes == total) {
                    val elapsed = (now - lastEvidenceAt).coerceAtLeast(1)
                    val speed = (bytes - lastEvidenceBytes).coerceAtLeast(0) * 1000 / elapsed
                    DownloadEvidence.event(transfer.item, "transfer-progress", mapOf("downloadedBytes" to bytes,
                        "expectedBytes" to (total ?: -1L), "intervalMs" to elapsed, "throughputBytesPerSecond" to speed,
                        "estimatedRemainingMs" to if (total != null && speed > 0) (total - bytes).coerceAtLeast(0) * 1000 / speed else -1L), "DEBUG")
                    lastEvidenceAt = now; lastEvidenceBytes = bytes
                }
                if (now - lastProgressAt >= 2_000L || bytes == total) {
                    lastProgressAt = now
                    updateActive(transfer) {
                        it.copy(
                            item = it.item.copy(downloadedBytes = bytes, totalBytes = total,
                                storedBytes = CloudStreamDownloadBackend.stagingBytes(context, fileName) +
                                    (File(directory, "$fileName.part").takeIf { file -> file.isFile }?.length() ?: 0L) +
                                    (it.partialDocumentUri?.let { uri -> runCatching { AndroidDownloadExport.sink(uri).length() }.getOrDefault(0L) } ?: 0L),
                                transferMessage = null),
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
                backend.transfer(DownloadExecution(
                    item = transfer.item,
                    sink = AndroidDownloadExport.sink(partialDocument),
                    validator = transfer.validator,
                    client = client,
                    onHeaders = onHeaders,
                    onProgress = reportProgress,
                    onPhase = reportPhase,
                ))
                DownloadEvidence.event(transfer.item, "transfer-returned", code = "saf")
                currentCoroutineContext().ensureActive()
                updateActive(transfer) { it.copy(item = it.item.copy(transferMessage = "Finishing video · saving optional subtitles")) }?.let(onProgress)
                if (!awaitOptionalDownloadWork(sidecarGraceMs) { subtitles.join() }) {
                    DownloadEvidence.event(transfer.item, "subtitle-grace-expired", severity = "WARN", subsystem = "media-assets")
                }
                subtitles.cancel(); subtitles.join()
                val mediaFacts = if (backend is CloudStreamDownloadBackend) verifyDownloadMedia(transfer.item) {
                    verifyOfflineContainer(context, android.net.Uri.parse(partialDocument), diagnosticItem = transfer.item)
                } else null
                val partialBytes = AndroidDownloadExport.sink(partialDocument).length()
                val expectedBytes = store.get(fileName)?.item?.totalBytes
                if (partialBytes <= 0L || (expectedBytes != null && partialBytes != expectedBytes)) {
                    throw DownloadResumeException("Partial document size does not match the complete transfer; saved data retained")
                }
                val metadata = completedSkip(partialDocument.toString())
                updateActive(transfer) { current ->
                    val finalUri = AndroidDownloadExport.finalizePartial(partialDocument, fileName).toString()
                    runCatching { AndroidDownloadExport.moveSubtitles(destination, finalUri) }
                    val bytes = AndroidDownloadExport.sink(finalUri).length()
                    if (bytes <= 0L || (current.item.totalBytes != null && bytes != current.item.totalBytes)) {
                        throw IOException("Final document size does not match the complete transfer")
                    }
                    DownloadEvidence.event(current.item, "file-finalized", mapOf("actualBytes" to bytes, "expectedBytes" to (current.item.totalBytes ?: -1L)),
                        subsystem = "file-validation", code = "saf")
                    current.copy(
                        partialDocumentUri = null,
                        item = current.item.copy(
                            status = DownloadStatus.Completed,
                            localFileUri = finalUri,
                            offlineSkip = metadata,
                            verifiedMedia = mediaFacts,
                            downloadedBytes = bytes,
                            storedBytes = bytes,
                            totalBytes = bytes,
                            errorMessage = null,
                            transferMessage = null,
                        ),
                    )
                }
                return@withLock false
            }

            val partialFile = File(directory, "$fileName.part")
            if (!destination.isFile) {
                backend.transfer(DownloadExecution(
                    item = transfer.item,
                    sink = FileDownloadSink(partialFile),
                    validator = transfer.validator,
                    client = client,
                    onHeaders = onHeaders,
                    onProgress = reportProgress,
                    onPhase = reportPhase,
                ))
            }
            DownloadEvidence.event(transfer.item, "transfer-returned", code = "local")
            currentCoroutineContext().ensureActive()
            if (!isActive(transfer)) return@withLock false
            updateActive(transfer) { it.copy(item = it.item.copy(transferMessage = "Finishing video · saving optional subtitles")) }?.let(onProgress)
            if (!awaitOptionalDownloadWork(sidecarGraceMs) { subtitles.join() }) {
                    DownloadEvidence.event(transfer.item, "subtitle-grace-expired", severity = "WARN", subsystem = "media-assets")
                }
            subtitles.cancel(); subtitles.join()
            val verifiedFile = if (destination.isFile) destination else partialFile
            val mediaFacts = if (backend is CloudStreamDownloadBackend) verifyDownloadMedia(transfer.item) {
                verifyOfflineContainer(verifiedFile, requireVideo = true, diagnosticItem = transfer.item)
            } else null
            val candidateBytes = verifiedFile.length()
            val candidateExpected = store.get(fileName)?.item?.totalBytes
            if (candidateBytes <= 0L || (candidateExpected != null && candidateBytes != candidateExpected)) {
                throw DownloadResumeException("File size does not match complete transfer; saved data retained")
            }
            if (!destination.isFile && !partialFile.renameTo(destination)) {
                throw IOException("Could not finalize the downloaded file")
            }
            val bytes = destination.length()
            val expected = store.get(fileName)?.item?.totalBytes
            if (bytes <= 0L || (expected != null && bytes != expected)) {
                throw DownloadResumeException("Final file size does not match the complete transfer; saved data retained")
            }
            DownloadEvidence.event(transfer.item, "file-finalized", mapOf("actualBytes" to bytes, "expectedBytes" to (expected ?: -1L)),
                subsystem = "file-validation", code = "local")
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
                    verifiedMedia = mediaFacts,
                    downloadedBytes = bytes,
                            storedBytes = bytes,
                    totalBytes = bytes,
                    errorMessage = null,
                    transferMessage = null,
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
            DownloadEvidence.event(transfer.item, "transfer-failure", mapOf(
                "status" to ((error as? DownloadHttpException)?.statusCode ?: -1).toLong(),
                "retryCount" to transfer.retryCount.toLong()), "WARN", error.javaClass.simpleName)
            if (error is DownloadHttpException && error.statusCode in setOf(401, 403, 404, 410) && !transfer.item.recoveryAttempted && transfer.retryCount == 0 && transfer.item.sourceRefreshPreference != null) {
                val current = store.get(fileName)?.takeIf { it.generation == transfer.generation } ?: return@withLock false
                DownloadEvidence.event(current.item, "expired-source-refresh-start", mapOf("status" to error.statusCode.toLong()), subsystem = "download-recovery")
                val refreshed = DownloadSourceRefresh.resolve(current.item)
                DownloadEvidence.event(current.item, "expired-source-refresh-result", severity = if (refreshed == null) "WARN" else "INFO",
                    code = if (refreshed == null) "unavailable" else "resolved", subsystem = "download-recovery")
                currentCoroutineContext().ensureActive()
                if (!isActive(transfer)) return@withLock false
                if (refreshed != null) {
                    val unchanged = refreshed.sourceUrl == current.item.sourceUrl &&
                        refreshed.sourceHeaders == current.item.sourceHeaders
                    if (unchanged) {
                        fail(transfer, IOException("Source access failed (HTTP ${error.statusCode}); provider returned the same URL. Partial data was kept. Open sources to select a different link."), allowReplacement = true)
                        return@withLock false
                    }
                    val backoffMs = minOf(30_000L, 2_000L shl transfer.retryCount.coerceIn(0, 4))
                    updateActive(transfer) {
                        it.copy(
                            item = refreshed,
                            validator = null,
                            retryCount = it.retryCount + 1,
                            retryNotBeforeEpochMs = System.currentTimeMillis() + backoffMs,
                        )
                    }
                    return@withLock true
                }
                fail(transfer, IOException("Source access failed (HTTP ${error.statusCode}); no safe matching renewal was available. Partial data was kept. Open sources to reselect, or explicitly restart."), allowReplacement = true)
                return@withLock false
            }
            val retry = !transfer.item.recoveryAttempted && shouldRetryAndroidDownload(error, transfer.retryCount)
            DownloadEvidence.event(transfer.item, "retry-decision", mapOf("retry" to if (retry) 1L else 0L,
                "retryCount" to transfer.retryCount.toLong(), "serverDelayMs" to ((error as? DownloadHttpException)?.retryAfterMs ?: 0L)),
                if (retry) "INFO" else "WARN", error.javaClass.simpleName, "download-recovery")
            if (retry) updateActive(transfer) { it.copy(retryCount = it.retryCount + 1,
                retryNotBeforeEpochMs = System.currentTimeMillis() + ((error as? DownloadHttpException)?.retryAfterMs ?: 0L)) }
            else fail(transfer, error, allowReplacement = isReplacementEligibleFailure(error))
            retry
        } finally {
            withContext(NonCancellable) {
                subtitles.cancel(); skipMetadata.cancel()
                subtitles.join(); skipMetadata.join()
            }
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

    fun fail(transfer: AndroidDownloadTransfer, error: Exception, allowReplacement: Boolean = false) {
        DownloadEvidence.event(transfer.item, "terminal-failure", severity = "ERROR", code = error.javaClass.simpleName)
        updateActive(transfer) {
            it.copy(recoveryEligible = allowReplacement && !it.item.recoveryAttempted, item = it.item.copy(status = DownloadStatus.Failed, recoverySearchInProgress = false, transferMessage = null, errorMessage = error.message ?: "Download failed"))
        }
    }

    /** Persist the one-shot claim before making any provider request. The original
     * generation owns search, cleanup, and replacement; stale workers cannot retry. */
    private suspend fun recoverOnce(failed: AndroidDownloadTransfer, onProgress: (AndroidDownloadTransfer) -> Unit): AndroidDownloadTransfer? {
        val claimed = store.update(failed.item.fileName, failed.generation) { current ->
            if (current.item.status != DownloadStatus.Failed || !current.recoveryEligible || current.item.recoveryAttempted) current
            else current.copy(recoveryEligible = false, item = current.item.copy(
                recoveryAttempted = true, recoverySearchInProgress = true, status = DownloadStatus.Downloading,
                transferMessage = "Searching once for matching replacement", errorMessage = null))
        } ?: return null
        if (!isActive(claimed) || !claimed.item.recoveryAttempted || claimed.item.replacementSelected) return null
        onProgress(claimed)
        DownloadEvidence.event(claimed.item, "replacement-search-start", subsystem = "download-recovery")
        val candidate = DownloadSourceRefresh.resolve(claimed.item, replacement = true)
        currentCoroutineContext().ensureActive()
        if (!isActive(claimed)) return null
        if (candidate == null) {
            fail(claimed, IOException("No replacement source matched the saved preferences. Automatic recovery exhausted."))
            return null
        }
        return lock(claimed.item.fileName).withLock {
            if (!isActive(claimed)) return@withLock null
            // A different source has no proven byte or timeline compatibility.
            val name = claimed.item.fileName
            if (!CloudStreamDownloadBackend.cleanup(context, name)) {
                fail(claimed, IOException("Could not safely clear replacement staging data."))
                return@withLock null
            }
            val partial = File(directory, "$name.part")
            val destination = File(directory, name)
            if ((partial.exists() && !partial.delete()) || (destination.exists() && !destination.delete()) ||
                (claimed.partialDocumentUri?.let { AndroidDownloadExport.exists(it) && !AndroidDownloadExport.delete(it) } == true)) {
                fail(claimed, IOException("Could not safely clear incompatible partial data. Retry manually."))
                return@withLock null
            }
            DownloadSubtitleStorage(destination.toURI().toString()).remove()
            val updated = updateActive(claimed) { current -> current.copy(item = candidate,
                validator = null, partialDocumentUri = null, retryCount = 0, retryNotBeforeEpochMs = 0L) }
            if (updated == null || !isActive(updated)) return@withLock null
            DownloadEvidence.event(updated.item, "replacement-selected", subsystem = "download-recovery")
            onProgress(updated)
            updated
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
        is DownloadPreferenceException, is DownloadResumeException -> false
        is DownloadHttpException -> error.statusCode == 404 || error.statusCode == 408 || error.statusCode == 429 || error.statusCode in 500..599
        is IOException -> true
        else -> false
    }

/** Storage and cancellation failures are not source failures. */
internal fun isReplacementEligibleFailure(error: Exception): Boolean = when (error) {
    is DownloadHttpException -> error.statusCode in setOf(401, 403, 404, 408, 410, 429) || error.statusCode in 500..599
    is DownloadPreferenceException, is DownloadResumeException, is java.net.SocketException, is java.net.SocketTimeoutException, is java.io.EOFException -> true
    else -> false
}

private class DownloadPreferenceException(message: String) : IOException(message)
private val mediaVerificationSlot = kotlinx.coroutines.sync.Mutex()

/** Read verified container properties once; never label source claims as actual video properties. */
private suspend fun verifyDownloadMedia(item: DownloadItem, inspect: () -> OfflineMediaFacts): OfflineMediaFacts =
    mediaVerificationSlot.withLock {
        val facts = try { inspect() } catch (error: Exception) {
            if (error is CancellationException) throw error
            throw DownloadResumeException("Offline media could not be verified")
        }
        val target = item.recoveryFilters.quality?.let(::batchQualityHeight)
            ?: item.selectedVideoHeight ?: batchQualityHeight(item.sourceRefreshPreference?.quality)
        if (target != null && facts.height != null && facts.width != null &&
            facts.height < target && facts.width.toLong() * 9 < target.toLong() * 16) {
            throw DownloadPreferenceException("Verified resolution does not match the selected quality")
        }
        if (facts.audioMime == null && (item.selectedAudioLanguage != null || item.recoveryFilters.languageCode != null)) {
            throw DownloadPreferenceException("Requested audio track is missing")
        }
        val lang = item.recoveryFilters.languageCode ?: item.selectedAudioLanguage
        if (lang != null && lang !in listOf("multi", "?") && facts.audioLanguages.isNotEmpty() &&
            com.nuvio.app.features.player.normalizeLanguageCode(lang)?.let { it !in facts.audioLanguages } == true) {
            throw DownloadPreferenceException("Verified audio language does not match preferences")
        }
        facts
    }
