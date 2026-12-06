package com.nuvio.app.features.trailer

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.nuvio.app.core.network.SharedOkHttpClient
import java.util.concurrent.TimeUnit
import androidx.media3.datasource.TransferListener
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_error_unable_to_play_stream
import org.jetbrains.compose.resources.getString

/**
 * A DataSource.Factory that wraps an OkHttp data source (so it uses the app's DNS) and appends YouTube's
 * `&range=start-end` query parameter on each request. YouTube throttles (and
 * kills) connections that try to download full adaptive streams in one shot,
 * but honours chunked range-param requests at full speed.
 *
 * Only activates for googlevideo.com URLs; all other URLs pass through untouched.
 */
@UnstableApi
class YoutubeChunkedDataSourceFactory(
    private val defaultRequestHeaders: Map<String, String> = emptyMap(),
    private val chunkSizeBytes: Long = CHUNK_SIZE,
    private val sharedUpstreamFactory: DataSource.Factory? = null,
) : DataSource.Factory {

    companion object {
        private const val TAG = "YTChunkedDS"
        /** 10 MB chunks – large enough to avoid too many requests, small enough to dodge throttle. */
        private const val CHUNK_SIZE = 10L * 1024 * 1024
    }

    init { require(chunkSizeBytes in 64L * 1024..20L * 1024 * 1024) }
    override fun createDataSource(): DataSource {
        val upstreamFactory = OkHttpDataSource.Factory(trailerHttpClient)
        if (defaultRequestHeaders.isNotEmpty()) {
            upstreamFactory.setDefaultRequestProperties(defaultRequestHeaders)
        }
        val upstream = (sharedUpstreamFactory ?: upstreamFactory).createDataSource()
        return YoutubeChunkedDataSource(upstream, chunkSizeBytes)
    }

    private class YoutubeChunkedDataSource(
        private val upstream: DataSource,
        private val chunkSize: Long
    ) : DataSource {

        private var currentUri: Uri? = null
        private var isYouTubeStream = false
        private var totalContentLength = C.LENGTH_UNSET.toLong()
        private var currentChunkStart = 0L
        private var currentChunkEnd = 0L
        private var bytesReadInChunk = 0L
        private var originalDataSpec: DataSpec? = null

        override fun addTransferListener(transferListener: TransferListener) {
            upstream.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val uri = dataSpec.uri
            val host = uri.host.orEmpty()
            isYouTubeStream = host.equals("googlevideo.com", true) || host.endsWith(".googlevideo.com", true)
            currentUri = uri

            if (!isYouTubeStream) {
                return upstream.open(dataSpec)
            }

            originalDataSpec = dataSpec
            currentChunkStart = dataSpec.position
            totalContentLength = dataSpec.length

            return openNextChunk()
        }

        private fun openNextChunk(): Long {
            val spec = originalDataSpec ?: throw IllegalStateException(
                runBlocking { getString(Res.string.player_error_unable_to_play_stream) },
            )
            if (currentChunkStart < 0 || currentChunkStart > Long.MAX_VALUE - chunkSize) throw java.io.IOException("YouTube chunk offset overflow")
            val end = if (totalContentLength != C.LENGTH_UNSET.toLong()) {
                currentChunkStart + minOf(chunkSize, totalContentLength) - 1
            } else {
                currentChunkStart + chunkSize - 1
            }
            currentChunkEnd = end

            // Append &range=start-end to the URL (YouTube's own range param, not HTTP Range header)
            val retainedQuery = spec.uri.encodedQuery.orEmpty().split('&').filter {
                it.isNotEmpty() && !Uri.decode(it.substringBefore('=')).equals("range", true)
            }.joinToString("&")
            val rangedUri = spec.uri.buildUpon().encodedQuery(
                retainedQuery + (if (retainedQuery.isEmpty()) "" else "&") + "range=$currentChunkStart-$currentChunkEnd"
            ).build()

            val chunkedSpec = spec.buildUpon()
                .setUri(rangedUri)
                .setPosition(0)           // position within this chunk's response
                .setLength(C.LENGTH_UNSET.toLong()) // let the server decide
                .build()

            bytesReadInChunk = 0
            val receivedLength = upstream.open(chunkedSpec)
            if (receivedLength > currentChunkEnd - currentChunkStart + 1) {
                upstream.close()
                throw java.io.IOException("YouTube server ignored bounded range query")
            }
            return if (totalContentLength != C.LENGTH_UNSET.toLong()) totalContentLength else C.LENGTH_UNSET.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (!isYouTubeStream) {
                return upstream.read(buffer, offset, length)
            }

            val bytesRead = upstream.read(buffer, offset, length)
            if (bytesRead == C.RESULT_END_OF_INPUT) {
                // Current chunk exhausted — open the next one
                val chunkBytesReceived = bytesReadInChunk
                upstream.close()

                // If this chunk returned fewer bytes than requested, the stream is done
                if (chunkBytesReceived < (currentChunkEnd - currentChunkStart + 1)) {
                    if (totalContentLength != C.LENGTH_UNSET.toLong() && chunkBytesReceived < totalContentLength)
                        throw java.io.EOFException("YouTube chunk truncated before requested range completed")
                    return C.RESULT_END_OF_INPUT
                }

                currentChunkStart += chunkBytesReceived
                if (totalContentLength != C.LENGTH_UNSET.toLong()) {
                    totalContentLength -= chunkBytesReceived
                    if (totalContentLength <= 0) {
                        return C.RESULT_END_OF_INPUT
                    }
                }

                openNextChunk()
                // Count the first read of the new chunk too. A transport error must propagate,
                // not masquerade as clean EOF (which silently truncated adaptive audio/video).
                val next = upstream.read(buffer, offset, length)
                if (next > 0) bytesReadInChunk += next
                return next
            }

            bytesReadInChunk += bytesRead
            return bytesRead
        }

        override fun getUri(): Uri? = upstream.uri ?: currentUri
        override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

        override fun close() {
            upstream.close()
            currentUri = null
            originalDataSpec = null
        }
    }
}

/** Follows redirects across protocols like the DefaultHttpDataSource it replaced. */
private val trailerHttpClient by lazy {
    SharedOkHttpClient.base.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
}
