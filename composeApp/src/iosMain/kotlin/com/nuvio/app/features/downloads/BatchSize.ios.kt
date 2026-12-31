package com.nuvio.app.features.downloads
import com.nuvio.app.features.streams.StreamItem
internal actual suspend fun probeBatchSize(stream: StreamItem): SourceSize? = null
internal actual fun batchStorageBytes(): Long? = null
