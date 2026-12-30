package com.nuvio.app.features.downloads

internal expect object DownloadsLiveStatusPlatform {
    fun onItemsChanged(items: List<DownloadItem>)
}

/** Explain disabled notifications and request Android permission in context. */
@androidx.compose.runtime.Composable
internal expect fun DownloadNotificationPermissionBanner(hasDownloads: Boolean)
