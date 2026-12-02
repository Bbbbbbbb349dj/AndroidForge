package com.nuvio.app.features.player.cloudstream

import android.content.Context
import android.content.res.Resources
import android.net.ConnectivityManager
import android.util.Log
import java.io.File

internal fun debugAssert(condition: () -> Boolean, message: () -> String) {
    if (condition()) Log.e("CloudStreamPlayer", message())
}
internal fun debugWarning(message: () -> String) { Log.w("CloudStreamPlayer", message()) }
internal fun Context.isUsingMobileData(): Boolean =
    (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.isActiveNetworkMetered == true
internal val Int.toPx: Int get() = (this * Resources.getSystem().displayMetrics.density).toInt()
internal fun deleteFileOnExit(file: File) { file.deleteOnExit() }

/** Nuvio owns skip-provider lookup; the engine receives its resolved timestamps. */
data class VideoSkipStamp(val timestamp: SkipTimestamp, val skipToNextEpisode: Boolean = false)
data class SkipTimestamp(val startMs: Long, val endMs: Long)

internal val cloudStreamHttpClient by lazy {
    com.nuvio.app.core.network.SharedOkHttpClient.base.newBuilder()
        .connectTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
        .retryOnConnectionFailure(true).build()
}
