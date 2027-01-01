package com.nuvio.app.features.downloads

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.nuvio.app.core.diagnostics.DownloadEvidence
import kotlinx.coroutines.CancellationException

/** The OS may stop this worker without cancelling a transfer or changing the video's status. */
class OfflineAssetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val name = inputData.getString(AndroidDownloadScheduler.FILE_NAME) ?: return Result.failure()
        val generation = inputData.getString(AndroidDownloadScheduler.GENERATION) ?: return Result.failure()
        val scheduler = DownloadsPlatformDownloader.scheduler(applicationContext)
        val row = scheduler.store.get(name)?.takeIf { it.generation == generation && it.hasPendingAssets }
            ?: return Result.success()
        if (!DownloadQueueCoordinator.networkAllowed(applicationContext)) return Result.retry()
        return try {
            scheduler.assets.process(name, generation)
            val current = scheduler.store.get(name)
            if(current?.generation==generation) PortableWorker.schedule(applicationContext,current)
            if (current?.generation == generation && current.hasPendingAssets) Result.retry() else Result.success()
        } catch (error: CancellationException) {
            DownloadEvidence.event(row.item, "offline-assets-os-stop", mapOf("stopReason" to stopReason.toLong()),
                subsystem = "media-assets")
            throw error
        } catch (error: Exception) {
            DownloadEvidence.event(row.item, "offline-assets-worker-failed", severity = "WARN",
                code = error.javaClass.simpleName, subsystem = "media-assets")
            Result.retry()
        }
    }

    internal companion object {
        fun schedule(context: Context, row: AndroidDownloadTransfer) {
            val mobile = DownloadsSettingsRepository.allowMobileDataDownloads.value
            val work = OneTimeWorkRequestBuilder<OfflineAssetWorker>()
                .setInputData(workDataOf(AndroidDownloadScheduler.FILE_NAME to row.item.fileName,
                    AndroidDownloadScheduler.GENERATION to row.generation))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(
                    if (mobile) NetworkType.CONNECTED else NetworkType.UNMETERED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("nuvio-assets-${row.generation}", ExistingWorkPolicy.KEEP, work)
        }
    }
}
