package com.nuvio.app.features.downloads

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.nuvio.app.core.deeplink.buildDownloadsDeepLinkUrl
import com.nuvio.app.features.settings.AppIconPlatform
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

internal actual object DownloadsLiveStatusPlatform {
    private const val channelId = "downloads_live_status"
    private const val terminalChannelId = "downloads_results"
    private const val notificationsPrefName = "nuvio_download_live_notifications"
    private const val trackedDownloadIdsKey = "tracked_download_ids"

    private var appContext: Context? = null
    private val lastRenderStateById = mutableMapOf<String, RenderState>()

    fun initialize(context: Context) {
        appContext = context.applicationContext
        ensureNotificationChannel()
    }

    actual fun onItemsChanged(items: List<DownloadItem>) {
        val context = appContext ?: return
        if (!canPostNotifications(context)) return

        val manager = NotificationManagerCompat.from(context)
        val trackedBefore = preferences(context)
            .getStringSet(trackedDownloadIdsKey, emptySet())
            .orEmpty()
            .toMutableSet()

        val activeItems = items.filter { item ->
            item.status == DownloadStatus.Downloading ||
                item.status == DownloadStatus.Paused ||
                item.status == DownloadStatus.Failed
        }
        val managedIds = DownloadsPlatformDownloader.managedTransfers().map { it.item.id }.toSet()

        val trackedNow = items.filter { it.isActive || it.isResumable }.mapTo(mutableSetOf()) { it.id }
        activeItems.filterNot { it.id in managedIds }.forEach { item ->
            val renderState = RenderState(
                status = item.status,
                progressPercent = progressPercent(item),
                downloadedBucket = item.downloadedBytes / (512L * 1024L),
                totalBytes = item.totalBytes,
                errorMessage = item.errorMessage,
            )

            val existingState = lastRenderStateById[item.id]
            if (existingState == renderState) {
                trackedNow += item.id
                return@forEach
            }

            manager.notify(notificationId(item.id), buildNotification(context, item))
            lastRenderStateById[item.id] = renderState
            trackedNow += item.id
        }

        val staleIds = trackedBefore - trackedNow
        staleIds.forEach { downloadId ->
            manager.cancel(notificationId(downloadId))
            lastRenderStateById.remove(downloadId)
        }

        preferences(context)
            .edit()
            .putStringSet(trackedDownloadIdsKey, trackedNow)
            .apply()
    }

    @Synchronized internal fun notifyTransfer(item: DownloadItem) {
        val context = appContext ?: return
        if (!canPostNotifications(context)) return
        val manager = NotificationManagerCompat.from(context)
        if (item.status == DownloadStatus.Completed) {
            speedSamples.remove(item.id)
            val key = "completed:" + item.id
            if (!preferences(context).getBoolean(key, false)) {
                manager.notify(notificationId(key), buildNotification(context, item))
                preferences(context).edit().putBoolean(key, true).apply()
            }
        } else {
            // Terminal alerts use a separate slot from Android's foreground-job notification.
            if (item.status == DownloadStatus.Failed) {
                manager.notify(notificationId("failed:" + item.id), buildNotification(context, item))
                return
            }
            manager.cancel(notificationId("failed:" + item.id))
            manager.cancel(notificationId("inactive:${item.id}"))
            manager.notify(notificationId(item.id), buildNotification(context, item))
        }
    }

    internal fun checkpointFile(name: String): java.io.File? {
        val base = appContext?.filesDir ?: return null
        if (name.isBlank() || name.contains('/') || name.contains('\\')) return null
        val dir = java.io.File(base, "download-checkpoints")
        if (!dir.isDirectory) dir.mkdirs()
        return java.io.File(dir, name)
    }

    private val speedSamples = java.util.concurrent.ConcurrentHashMap<String, LongArray>()

    private fun currentSpeedBytesPerSec(item: DownloadItem): Long? {
        val now = System.currentTimeMillis()
        val sample = speedSamples.compute(item.id) { _, previous ->
            if (previous == null) {
                longArrayOf(item.downloadedBytes, now, 0L)
            } else {
                val elapsedMs = now - previous[1]
                val deltaBytes = item.downloadedBytes - previous[0]
                val ema = if (elapsedMs in 1..60_000L && deltaBytes >= 0L) {
                    val instant = deltaBytes * 1_000L / elapsedMs
                    if (previous[2] == 0L) instant else (previous[2] * 7L + instant * 3L) / 10L
                } else {
                    previous[2]
                }
                longArrayOf(item.downloadedBytes, now, ema)
            }
        } ?: return null
        return sample[2].takeIf { it > 0L }
    }

    internal fun removeNotification(downloadId: String) {
        val context = appContext ?: return
        NotificationManagerCompat.from(context).apply {
            cancel(notificationId(downloadId))
            cancel(notificationId("inactive:$downloadId"))
            cancel(notificationId("failed:$downloadId"))
            cancel(notificationId("completed:$downloadId"))
        }
        speedSamples.remove(downloadId)
        preferences(context).edit().remove("completed:$downloadId").apply()
    }

    internal fun buildNotification(context: Context, item: DownloadItem): android.app.Notification {
        val subtitle = buildSubtitle(item)
        val launchIntent = Intent().apply {
            component = AppIconPlatform.currentLauncherComponent(context)
            action = Intent.ACTION_VIEW
            data = android.net.Uri.parse(buildDownloadsDeepLinkUrl())
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val launchPendingIntent = PendingIntent.getActivity(
            context,
            notificationId(item.id),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notificationBuilder = NotificationCompat.Builder(context, if (item.status == DownloadStatus.Completed || item.status == DownloadStatus.Failed) terminalChannelId else channelId)
            .setSmallIcon(com.nuvio.app.R.drawable.ic_notification_small)
            .setContentTitle(item.notificationSourceTitle)
            .setContentText(subtitle)
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(item.notificationSourceTitle).bigText("${item.notificationSourceTitle}\n$subtitle"))
            .setOnlyAlertOnce(true)
            .setContentIntent(launchPendingIntent)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)

        when (item.status) {
            DownloadStatus.Downloading -> {
                notificationBuilder
                    .setOngoing(true)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .addAction(
                        0,
                        runBlocking { getString(Res.string.compose_action_pause) },
                        buildActionPendingIntent(
                            context = context,
                            action = DownloadsNotificationActionReceiver.actionPause,
                            downloadId = item.id,
                            fileName = item.fileName,
                        ),
                    )
                    .addAction(
                        0,
                        runBlocking { getString(Res.string.action_cancel) },
                        buildActionPendingIntent(
                            context = context,
                            action = DownloadsNotificationActionReceiver.actionCancel,
                            downloadId = item.id,
                            fileName = item.fileName,
                        ),
                    )

                val progress = progressPercent(item)
                if (progress >= 0) {
                    notificationBuilder.setProgress(100, progress, false)
                } else {
                    notificationBuilder.setProgress(100, 0, true)
                }
            }

            DownloadStatus.Completed -> {
                notificationBuilder.setOngoing(false).setAutoCancel(true).setProgress(0, 0, false)
            }
            DownloadStatus.Paused,
            DownloadStatus.Failed,
            DownloadStatus.Queued,
            -> {
                notificationBuilder
                    .setOngoing(false)
                    .setAutoCancel(false)
                    .setPriority(
                        if (item.status == DownloadStatus.Failed) {
                            NotificationCompat.PRIORITY_DEFAULT
                        } else {
                            NotificationCompat.PRIORITY_LOW
                        },
                    )
                    .setProgress(0, 0, false)
                    .addAction(
                        0,
                        runBlocking { getString(Res.string.action_resume) },
                        buildActionPendingIntent(
                            context = context,
                            action = DownloadsNotificationActionReceiver.actionResume,
                            downloadId = item.id,
                            fileName = item.fileName,
                        ),
                    )
            }
        }

        return notificationBuilder.build()
    }

    private fun buildSubtitle(item: DownloadItem): String {
        // Section 9: "Title — S04E01 / Source: Provider | 1080p | SUB / progress".
        val sourceLine = item.sourceInfoLine
        val episode = listOfNotNull(item.seasonNumber?.let { "S$it" }, item.episodeNumber?.let { "E$it" }).joinToString(" ")
        val detail = listOf(item.title, episode, item.displaySubtitle, sourceLine, item.transferMessage.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")
        return when (item.status) {
            DownloadStatus.Downloading -> {
                val downloaded = formatBytes(item.downloadedBytes)
                val total = item.displayTotal?.let { (if (item.totalBytes == null) "~" else "") + formatBytes(it) }
                val base = if (total != null) {
                    runBlocking { getString(Res.string.downloads_live_downloading_with_total, detail, downloaded, total) }
                } else {
                    runBlocking { getString(Res.string.downloads_live_downloading, detail, downloaded) }
                }
                val extras = buildList {
                    item.providerName.takeIf { it.isNotBlank() }?.let(::add)
                    item.audioVariant?.let(::add)
                    currentSpeedBytesPerSec(item)?.let { add("${formatBytes(it)}/s") }
                    progressPercent(item).takeIf { it >= 0 }?.let { add("$it%") }
                }
                if (extras.isEmpty()) base else "$base \u2022 ${extras.joinToString(" \u2022 ")}"
            }

            DownloadStatus.Paused -> runBlocking { getString(Res.string.downloads_live_paused, detail) }
            DownloadStatus.Failed -> "$detail\n${item.errorMessage?.takeIf { it.isNotBlank() } ?: runBlocking { getString(Res.string.downloads_live_failed) }}"
            DownloadStatus.Completed -> "$detail\n${runBlocking { getString(Res.string.downloads_live_completed) }}"
            DownloadStatus.Queued -> "$detail\n${runBlocking { getString(Res.string.downloads_status_queued) }}"
        }
    }

    private fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L).toDouble()
        val units = runBlocking {
            arrayOf(
                getString(Res.string.unit_bytes_b),
                getString(Res.string.unit_bytes_kb),
                getString(Res.string.unit_bytes_mb),
                getString(Res.string.unit_bytes_gb),
                getString(Res.string.unit_bytes_tb),
            )
        }
        var value = safe
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex += 1
        }
        return if (unitIndex == 0) {
            "${value.toLong()} ${units[unitIndex]}"
        } else {
            "${"%.1f".format(value)} ${units[unitIndex]}"
        }
    }

    private fun progressPercent(item: DownloadItem): Int {
        val total = item.displayTotal ?: return -1
        return ((item.downloadedBytes.toDouble() / total.toDouble()) * 100.0)
            .toInt()
            .coerceIn(0, 100)
    }

    private fun buildActionPendingIntent(
        context: Context,
        action: String,
        downloadId: String,
        fileName: String,
    ): PendingIntent {
        val intent = Intent(context, DownloadsNotificationActionReceiver::class.java).apply {
            this.action = action
            putExtra(DownloadsNotificationActionReceiver.extraDownloadId, downloadId)
            putExtra(AndroidDownloadScheduler.FILE_NAME, fileName)
        }
        return PendingIntent.getBroadcast(
            context,
            notificationId("$action:$downloadId"),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureNotificationChannel() {
        val context = appContext ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (manager.getNotificationChannel(terminalChannelId) == null) manager.createNotificationChannel(
            NotificationChannel(terminalChannelId, "Download results", NotificationManager.IMPORTANCE_DEFAULT))
        if (manager.getNotificationChannel(channelId) != null) return

        manager.createNotificationChannel(
            NotificationChannel(
                channelId,
                runBlocking { getString(Res.string.downloads_channel_name) },
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = runBlocking { getString(Res.string.downloads_channel_description) }
            },
        )
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permissionState = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            )
            if (permissionState != PackageManager.PERMISSION_GRANTED) {
                return false
            }
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun preferences(context: Context) =
        context.getSharedPreferences(notificationsPrefName, Context.MODE_PRIVATE)

    internal fun notificationId(downloadId: String): Int = (downloadId.hashCode() and Int.MAX_VALUE).coerceAtLeast(1)

    private data class RenderState(
        val status: DownloadStatus,
        val progressPercent: Int,
        val downloadedBucket: Long,
        val totalBytes: Long?,
        val errorMessage: String?,
    )
}
