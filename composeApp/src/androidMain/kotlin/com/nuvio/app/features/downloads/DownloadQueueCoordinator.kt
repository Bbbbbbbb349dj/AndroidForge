package com.nuvio.app.features.downloads

import com.nuvio.app.core.diagnostics.DownloadEvidence
import com.nuvio.app.core.diagnostics.Observability

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.*
import com.nuvio.app.features.profiles.ProfileRepository
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.collect

/** The database, not an Activity or UI handle, owns every accepted episode. Android owns execution. */
internal object DownloadQueueCoordinator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val signals = Channel<Unit>(Channel.CONFLATED)
    private val pumpMutex = Mutex()
    private val scheduled = ConcurrentHashMap<String, Long>()
    private val assetsScheduledAt = mutableMapOf<String, Long>()
    private var lastSummaryAt = 0L
    @Volatile private var scheduler: AndroidDownloadScheduler? = null

    @Synchronized fun initialize(context: Context, instance: AndroidDownloadScheduler) {
        if (scheduler != null) return
        scheduler = instance
        DownloadsSettingsStorage.initialize(context)
        DownloadsStorage.initialize(context)
        DownloadNetworkGuard.initialize(context)
        scope.launch {
            instance.store.importLegacyHistory(context.applicationContext)
            var previous = emptyMap<String, AndroidDownloadTransfer>()
            instance.store.transfers.collect { values ->
                val changed = previous.size != values.size || values.any { (name, next) ->
                    val old = previous[name]
                    old?.generation != next.generation || old.item.status != next.item.status ||
                        old.item.localFileUri != next.item.localFileUri
                }
                previous = values
                withContext(Dispatchers.Main.immediate) {
                    DownloadsRepository.onPersistentTransfers(instance.store.transfers.value.values.filter { it.ownerProfileId == ProfileRepository.activeProfileId }.map { it.item })
                }
                if (changed) {
                    PrivateMoves.completed(context.applicationContext, values.values)
                    signals.trySend(Unit)
                }
            }
        }
        scope.launch { for (signal in signals) runCatching { pump(instance) }.onFailure {
            android.util.Log.e("DownloadQueue", "Queue scheduling failed; retained for Android retry", it)
        } }
        scope.launch { DownloadsSettingsRepository.concurrencyLimits.drop(1).collect { kick() } }
        scope.launch { while (isActive) { delay(20_000); signals.trySend(Unit) } }
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork("nuvio-durable-queue-watch", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DownloadQueueWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        kick()
    }

    fun kick() { signals.trySend(Unit) }
    suspend fun recover() { scheduler?.let { pump(it) } }

    fun networkAllowed(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = manager?.activeNetwork?.let { manager.getNetworkCapabilities(it) } ?: return false
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        val mobile = context.getSharedPreferences("nuvio_downloads_settings", Context.MODE_PRIVATE)
            .getBoolean("allow_mobile_data_downloads", false)
        return mobile || capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private suspend fun pump(scheduler: AndroidDownloadScheduler) = pumpMutex.withLock {
        val network = networkAllowed(scheduler.context)
        var all = scheduler.store.transfers.value.values.toList()
        // Only retain scheduling debounce entries for current tasks.
        scheduled.keys.retainAll(all.asSequence().filter { it.item.status == DownloadStatus.Downloading || it.item.status == DownloadStatus.Queued }.map { it.generation }.toSet())
        for (transfer in all.filter { it.item.status == DownloadStatus.Downloading }) {
            if (System.currentTimeMillis() - (scheduled[transfer.generation] ?: 0) < 10_000L) continue
            if (!scheduler.hasExecutionOwner(transfer)) {
                scheduled.remove(transfer.generation)
                DownloadEvidence.event(transfer.item, "execution-owner-missing", mapOf("resumeBytes" to transfer.item.downloadedBytes),
                    "WARN", subsystem = "download-recovery")
                scheduler.deferExecution(transfer, "Recovering interrupted download")
            }
        }
        DownloadsSettingsRepository.ensureLoaded()
        // Re-read after recovery transitions; stale running rows must not occupy slots.
        all = scheduler.store.transfers.value.values.toList()
        val policy = DownloadQueuePolicy.current().let {
            it.copy(maxDownloads = minOf(it.maxDownloads, DownloadResourceBudget.runtimeActiveLimit(scheduler.context)),
                isNetworkAllowed = network)
        }
        val currentTime = System.currentTimeMillis()
        val byName = all.associateBy { it.item.fileName }
        // A journaled archive has no network work remaining. Offline admission must never select remote jobs.
        val selected = policy.copy(isNetworkAllowed=true).itemsToStart(all.filter {
            (network || it.archiveJournal!=null || it.item.status!=DownloadStatus.Queued) && (
            it.item.status != DownloadStatus.Queued || (it.retryNotBeforeEpochMs <= currentTime &&
                currentTime - (scheduled[it.generation] ?: 0L) >= 10_000L))
        }.map { it.item })
        val now = System.currentTimeMillis()
        val running = all.count { it.item.status == DownloadStatus.Downloading }
        if (selected.isNotEmpty() || now - lastSummaryAt >= 15_000L) {
            lastSummaryAt = now
            Observability.event("downloads", "scheduler-decision", if (running > policy.maxDownloads) "WARN" else "DEBUG",
                mapOf("active" to running.toLong(), "selected" to selected.size.toLong(),
                    "queued" to all.count { it.item.status == DownloadStatus.Queued }.toLong(),
                    "paused" to all.count { it.item.status == DownloadStatus.Paused }.toLong(),
                    "failed" to all.count { it.item.status == DownloadStatus.Failed }.toLong(),
                    "completed" to all.count { it.item.status == DownloadStatus.Completed }.toLong(),
                    "heapPercent" to DownloadResourceBudget.heapPercent().toLong(),
                    "maxDownloads" to policy.maxDownloads.toLong(), "maxEpisodesPerShow" to policy.maxEpisodesPerShow.toLong(),
                    "maxShows" to policy.maxShows.toLong(), "networkAllowed" to if (network) 1L else 0L))
        }
        selected.forEach { item ->
            val expected = byName[item.fileName] ?: return@forEach
            DownloadEvidence.event(item, "scheduler-selected")
            scheduler.enqueueQueued(expected)?.let { generation -> scheduled[generation] = System.currentTimeMillis() }
        }
        // Video slots are assigned first. The completion transaction is the durable
        // outbox, so process death between that write and enqueue is recoverable.
        val pending = all.filter { it.hasPendingAssets }
        assetsScheduledAt.keys.retainAll(pending.mapTo(hashSetOf()) { it.generation })
        val elapsed = android.os.SystemClock.elapsedRealtime()
        for (row in pending) {
            if (assetsScheduledAt[row.generation]?.let { elapsed - it < 300_000L } == true) continue
            try {
                OfflineAssetWorker.schedule(scheduler.context, row)
                assetsScheduledAt[row.generation] = elapsed
            } catch (error: Exception) {
                DownloadEvidence.event(row.item, "offline-assets-schedule-failed", severity = "WARN",
                    code = error.javaClass.simpleName, subsystem = "media-assets")
            }
        }
        if (!network) all.filter { it.item.status == DownloadStatus.Queued && it.item.transferMessage != "Waiting for network" }.forEach { transfer ->
            scheduler.store.update(transfer.item.fileName, transfer.generation) { it.copy(item = it.item.copy(transferMessage = "Waiting for network")) }
        }
    }
}

class DownloadQueueWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        DownloadsPlatformDownloader.initialize(applicationContext)
        DownloadQueueCoordinator.recover()
        return Result.success()
    }
}

class DownloadQueueRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // No foreground service is launched from boot. WorkManager/JobScheduler apply platform restrictions.
        DownloadsPlatformDownloader.initialize(context.applicationContext)
        WorkManager.getInstance(context).enqueueUniqueWork("nuvio-durable-queue-wake", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<DownloadQueueWorker>().setConstraints(Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
    }
}
