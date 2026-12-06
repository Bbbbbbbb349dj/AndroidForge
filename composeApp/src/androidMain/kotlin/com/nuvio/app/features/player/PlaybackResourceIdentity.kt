@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/** Session-local identities observed after a real open, not reconstructed from provider metadata. */
internal class PlaybackResourceIdentity {
    private val resolved = LinkedHashMap<Uri, Uri>()
    @Synchronized fun record(request: Uri, finalUri: Uri) {
        resolved[request] = finalUri
        while (resolved.size > 32) resolved.remove(resolved.keys.first())
    }
    @Synchronized fun resolvedUri(request: Uri): Uri? = resolved[request]
}

internal fun DataSource.Factory.observingResourceIdentity(identity: PlaybackResourceIdentity): DataSource.Factory {
    val factory = this
    return DataSource.Factory {
        val upstream = factory.createDataSource()
        object : DataSource {
            override fun open(dataSpec: DataSpec): Long = upstream.open(dataSpec).also {
                upstream.uri?.let { finalUri -> identity.record(dataSpec.uri, finalUri) }
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int) = upstream.read(buffer, offset, length)
            override fun getUri(): Uri? = upstream.uri
            override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders
            override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)
            override fun close() = upstream.close()
        }
    }
}
