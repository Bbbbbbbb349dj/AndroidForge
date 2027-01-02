package com.nuvio.app.features.downloads
@androidx.compose.runtime.Composable internal actual fun PortableSettings() {}
@androidx.compose.runtime.Composable internal actual fun DownloadRepairActions(item:DownloadItem) {}
internal actual suspend fun openVerifiedDownload(item:DownloadItem,url:String):String = "External playback unavailable"
