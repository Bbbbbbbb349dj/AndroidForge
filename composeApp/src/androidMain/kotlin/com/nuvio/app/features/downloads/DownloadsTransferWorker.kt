package com.nuvio.app.features.downloads

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.nuvio.app.core.build.AppFeaturePolicy
import kotlinx.coroutines.CancellationException

class DownloadsTransferWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val scheduler = DownloadsPlatformDownloader.scheduler(applicationContext)
        val fileName = inputData.getString(AndroidDownloadScheduler.FILE_NAME) ?: return Result.failure()
        val generation = inputData.getString(AndroidDownloadScheduler.GENERATION) ?: return Result.failure()
        val transfer = scheduler.store.get(fileName)?.takeIf { it.generation == generation } ?: return Result.success()
        if (!scheduler.isActive(transfer)) return Result.success()
        DownloadsLiveStatusPlatform.initialize(applicationContext)
        try {
            // API 34+ primary transfers run as user-initiated jobs. A denied job can
            // still make checkpointed progress in a regular, time-limited worker.
            if (AppFeaturePolicy.downloadForegroundServiceEnabled && Build.VERSION.SDK_INT < 34) {
                try {
                setForeground(ForegroundInfo(
                    DownloadsLiveStatusPlatform.notificationId(transfer.item.id),
                    DownloadsLiveStatusPlatform.buildNotification(applicationContext, transfer.item),
                    if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
                ))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (generateSequence<Throwable>(error) { it.cause }.take(5).none {
                            it.javaClass.simpleName == "ForegroundServiceStartNotAllowedException"
                        }) throw error
                    com.nuvio.app.core.diagnostics.DownloadEvidence.event(transfer.item,
                        "foreground-denied-regular-worker",severity="WARN",subsystem="download-recovery")
                }
            } else if (Build.VERSION.SDK_INT >= 34) {
                com.nuvio.app.core.diagnostics.DownloadEvidence.event(transfer.item,
                    "regular-worker-admitted",mapOf("attempt" to runAttemptCount.toLong()),subsystem="download-recovery")
            }
            scheduler.executeUntilSettled(transfer) { DownloadsLiveStatusPlatform.notifyTransfer(it.item) }
            return Result.success()
        } catch (cancelled: CancellationException) {
            com.nuvio.app.core.diagnostics.DownloadEvidence.event(transfer.item, "worker-workmanager-stop",
                mapOf("stopReason" to stopReason.toLong(), "workAttempt" to runAttemptCount.toLong()),
                subsystem = "download-recovery")
            throw cancelled
        } catch (error: Exception) {
            scheduler.fail(transfer, error)
            scheduler.notifyCurrent(fileName)
            return Result.failure()
        }
    }
}
