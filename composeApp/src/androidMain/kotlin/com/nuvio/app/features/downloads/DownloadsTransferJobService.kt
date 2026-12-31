package com.nuvio.app.features.downloads

import android.app.job.JobParameters
import android.app.job.JobService
import android.net.Network
import android.os.SystemClock
import androidx.annotation.RequiresApi
import com.nuvio.app.core.diagnostics.DownloadEvidence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Capability/bandwidth callbacks for the same Network must not tear down a healthy socket. */
internal fun <T> requiresDownloadNetworkHandoff(previous: T?, current: T?): Boolean =
    current != null && previous != current

@RequiresApi(34)
class DownloadsTransferJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private data class Run(val network: Network?, val job: Job)
    private val runs = mutableMapOf<String, Run>()

    override fun onStartJob(params: JobParameters): Boolean = startTransfer(params)

    override fun onNetworkChanged(params: JobParameters) {
        val generation = params.extras.getString(AndroidDownloadScheduler.GENERATION) ?: return
        val running = runs[generation] ?: return
        // No replacement on a mere change of network capabilities or bandwidth.
        if (running.job.isActive && requiresDownloadNetworkHandoff(running.network, params.network)) {
            startTransfer(params)
        }
    }

    private fun startTransfer(params: JobParameters): Boolean {
        val scheduler = DownloadsPlatformDownloader.scheduler(this)
        val fileName = params.extras.getString(AndroidDownloadScheduler.FILE_NAME) ?: return false
        val generation = params.extras.getString(AndroidDownloadScheduler.GENERATION) ?: return false
        val transfer = scheduler.store.get(fileName)?.takeIf { it.generation == generation } ?: return false
        if (!scheduler.isActive(transfer)) return false
        val network = params.network
        val previous = runs[generation]
        if (previous?.job?.isActive == true && !requiresDownloadNetworkHandoff(previous.network, network)) return true

        DownloadsLiveStatusPlatform.initialize(this)
        setNotification(params, DownloadsLiveStatusPlatform.notificationId(transfer.item.id),
            DownloadsLiveStatusPlatform.buildNotification(this, transfer.item), JOB_END_NOTIFICATION_POLICY_REMOVE)
        if (previous != null) DownloadEvidence.event(transfer.item, "worker-network-handoff", subsystem = "download-recovery")
        val run = scope.launch(start = CoroutineStart.LAZY) {
            try {
                // A second handoff must wait for the entire previous cancellation chain, even
                // if this intermediary run itself gets cancelled before its predecessor exits.
                withContext(NonCancellable) { previous?.job?.cancelAndJoin() }
                currentCoroutineContext().ensureActive()
                var reportedTotal: Long? = null
                var lastReportAt = 0L
                var accountingFailureReported = false
                scheduler.executeUntilSettled(transfer, network) { updated ->
                    val now = SystemClock.elapsedRealtime()
                    val total = updated.item.totalBytes
                    try {
                        if (total != null && total != reportedTotal) {
                            updateEstimatedNetworkBytes(params, total, 0L)
                            reportedTotal = total
                        }
                        if (now - lastReportAt >= 5_000L || updated.item.downloadedBytes == total) {
                            updateTransferredNetworkBytes(params, updated.item.downloadedBytes, 0L)
                            lastReportAt = now
                        }
                    } catch (error: IllegalStateException) {
                        // Reporting to a stopped OS job must not turn a healthy transfer into a source failure.
                        if (!accountingFailureReported) {
                            accountingFailureReported = true
                            DownloadEvidence.event(updated.item, "worker-accounting-unavailable", severity = "WARN",
                                code = error.javaClass.simpleName, subsystem = "download-recovery")
                        }
                    }
                    DownloadsLiveStatusPlatform.notifyTransfer(updated.item)
                }
                if (runs[generation]?.job === currentCoroutineContext()[Job]) {
                    jobFinished(params, false)
                    scheduler.notifyCurrent(fileName)
                }
            } finally {
                if (runs[generation]?.job === currentCoroutineContext()[Job]) runs.remove(generation)
            }
        }
        runs[generation] = Run(network, run)
        run.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val scheduler = DownloadsPlatformDownloader.scheduler(this)
        val fileName = params.extras.getString(AndroidDownloadScheduler.FILE_NAME) ?: return false
        val generation = params.extras.getString(AndroidDownloadScheduler.GENERATION) ?: return false
        val transfer = scheduler.store.get(fileName)?.takeIf { it.generation == generation }
        runs[generation]?.job?.cancel()
        if (transfer == null) return false
        DownloadEvidence.event(transfer.item, "worker-os-stop", mapOf("stopReason" to params.stopReason.toLong()), subsystem = "download-recovery")
        if (params.stopReason == JobParameters.STOP_REASON_USER) {
            scheduler.pause(fileName)
            return false
        }
        return scheduler.isActive(transfer)
    }

    override fun onDestroy() {
        if (runs.isNotEmpty()) {
            val transfers = DownloadsPlatformDownloader.scheduler(this).store.transfers.value.values
            for (transfer in transfers) if (runs[transfer.generation]?.job?.isActive == true) {
                DownloadEvidence.event(transfer.item, "worker-service-destroyed", subsystem = "download-recovery")
            }
        }
        scope.cancel()
        super.onDestroy()
    }
}
