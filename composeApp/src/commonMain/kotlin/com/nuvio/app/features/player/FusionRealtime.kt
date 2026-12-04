package com.nuvio.app.features.player

internal expect suspend fun startRealtimeLocalRecovery(source: String, resumeMs: Long): String?
internal expect fun releaseRealtimeLocalRecovery(url: String)
