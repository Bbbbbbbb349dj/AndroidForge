package com.nuvio.app.features.cloudstream

import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.watchprogress.WatchProgressPlaybackSession

internal data class NativeCloudStreamAction(val id: String, val name: String)
internal data class NativeCloudStreamActionContext(
    val session: WatchProgressPlaybackSession,
    val positionMs: Long,
    val durationMs: Long,
)

internal expect object CloudStreamNativeActions {
    suspend fun available(stream: StreamItem, context: NativeCloudStreamActionContext): List<NativeCloudStreamAction>
    suspend fun execute(actionId: String, stream: StreamItem, context: NativeCloudStreamActionContext): Result<Unit>
}
