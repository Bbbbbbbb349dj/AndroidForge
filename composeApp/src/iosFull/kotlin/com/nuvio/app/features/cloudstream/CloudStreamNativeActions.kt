package com.nuvio.app.features.cloudstream

import com.nuvio.app.features.streams.StreamItem

internal actual object CloudStreamNativeActions {
    actual suspend fun available(stream: StreamItem, context: NativeCloudStreamActionContext): List<NativeCloudStreamAction> = emptyList()
    actual suspend fun execute(actionId: String, stream: StreamItem, context: NativeCloudStreamActionContext): Result<Unit> =
        Result.failure(UnsupportedOperationException("Native Android extension actions are unavailable"))
}
