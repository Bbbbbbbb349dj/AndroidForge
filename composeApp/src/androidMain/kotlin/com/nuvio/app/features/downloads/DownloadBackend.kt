package com.nuvio.app.features.downloads

import okhttp3.OkHttpClient

internal class DetectedAdaptive(val format: String) : java.io.IOException("Adaptive source detected")

/** Queue, source identity, UI and Android execution ownership stay above the transfer engine. */
internal data class DownloadExecution(
    val item: DownloadItem,
    val sink: DownloadSink,
    val validator: String?,
    val client: OkHttpClient,
    val onHeaders: (Long?, String?) -> Unit,
    val onProgress: (Long, Long?) -> Unit,
    val onPhase: (String?) -> Unit,
    val onEstimate: (Long?) -> Unit = {},
)

internal fun interface DownloadBackend {
    suspend fun transfer(request: DownloadExecution)
}
