package com.nuvio.app.features.downloads

import android.media.MediaMetadataRetriever
import android.net.Uri
import com.nuvio.app.core.storage.PlaybackPrivateStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Local-file inspection only. Does not fetch media or block the video transfer itself. */
internal suspend fun inspectOfflineDuration(localUri: String): Long = withContext(Dispatchers.IO) {
    val reader = MediaMetadataRetriever()
    try {
        reader.setDataSource(PlaybackPrivateStorage.context, Uri.parse(localUri))
        reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.coerceAtLeast(0) ?: 0
    } finally { reader.release() }
}

internal actual suspend fun offlineVideoDuration(localUri: String): Long = inspectOfflineDuration(localUri)
