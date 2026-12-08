@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.downloads

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.database.DatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.scheduler.Requirements
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.android.asCoroutineDispatcher

private class NativeDownloadDatabase(context: Context, file: File) :
    SQLiteOpenHelper(context, file.absolutePath, null, 1), DatabaseProvider {
    override fun onCreate(database: SQLiteDatabase) = Unit
    override fun onUpgrade(database: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
}

/**
 * The actual Media3 DownloadManager owns the transfer, retry state and SQLite download index.
 * No custom CacheWriter loop, span hashing callback or whole-prefix origin reread runs here.
 * Android's existing UIDT/WorkManager owner keeps this manager inside a permitted execution window.
 */
internal suspend fun runNativeDownloadManager(
    context: Context,
    execution: DownloadExecution,
    folder: File,
    factory: CacheDataSource.Factory,
    request: DownloadRequest,
): Download {
    val thread = HandlerThread("NuvioDownloadManager").apply { start() }
    val dispatcher = Handler(thread.looper).asCoroutineDispatcher("NuvioDownloadManager")
    val executor = Executors.newFixedThreadPool(if (downloadPlaybackBusy()) 1 else 2)
    val database = NativeDownloadDatabase(context, File(folder, "manager-index.db"))
    var manager: DownloadManager? = null
    val finished = CompletableDeferred<Download>()
    try {
        return withContext(dispatcher) {
            val instance = DownloadManager(context, DefaultDownloadIndex(database), DefaultDownloaderFactory(factory, executor))
            manager = instance
            instance.setMaxParallelDownloads(1)
            // The outer queue has bounded, visible retries. Do not multiply hidden retry loops.
            instance.setMinRetryCount(0)
            // UIDT/WorkManager and Nuvio's network policy own connectivity constraints.
            instance.setRequirements(Requirements(0))
            instance.addListener(object : DownloadManager.Listener {
                override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
                    if (download.request.id != request.id) return
                    when (download.state) {
                        Download.STATE_COMPLETED -> finished.complete(download)
                        Download.STATE_FAILED -> finished.completeExceptionally(finalException ?: IOException("Download manager failed (${download.failureReason})"))
                    }
                }
            })
            instance.addDownload(request, Download.STOP_REASON_NONE)
            instance.resumeDownloads()
            var lastBytes = -1L
            var lastAdvance = android.os.SystemClock.elapsedRealtime()
            while (!finished.isCompleted) {
                ensureActive()
                val download = instance.currentDownloads.firstOrNull { it.request.id == request.id }
                if (download != null) {
                    val bytes = download.bytesDownloaded
                    val total = download.contentLength.takeIf { it > 0L }
                    if (bytes != lastBytes) {
                        lastBytes = bytes
                        lastAdvance = android.os.SystemClock.elapsedRealtime()
                        execution.onProgress(bytes, total)
                    }
                }
                // Covers a frozen manager/task too, not only an idle OkHttp response body.
                if (android.os.SystemClock.elapsedRealtime() - lastAdvance >= 60_000L) {
                    throw IOException("Download manager stopped making progress. Saved data retained for retry.")
                }
                delay(250)
            }
            finished.await().also { execution.onProgress(it.bytesDownloaded, it.contentLength.takeIf { size -> size > 0 }) }
        }
    } finally {
        withContext(NonCancellable + dispatcher) {
            execution.client.dispatcher.cancelAll()
            manager?.release()
        }
        executor.shutdownNow()
        withContext(NonCancellable + Dispatchers.IO) { executor.awaitTermination(5, TimeUnit.SECONDS) }
        database.close()
        thread.quitSafely()
    }
}
