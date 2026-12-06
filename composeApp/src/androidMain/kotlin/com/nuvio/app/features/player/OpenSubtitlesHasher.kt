@file:OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
package com.nuvio.app.features.player

import com.nuvio.app.core.network.MediaPriority
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Exact OpenSubtitles 64KiB head/tail hash, through the pooled validated/cancellable transport. */
internal object OpenSubtitlesHasher {
    private const val CHUNK_SIZE = 65536L
    data class Result(val hash: String, val fileSize: Long)
    suspend fun compute(url: String, headers: Map<String, String>): Result? = withContext(Dispatchers.IO) {
        val scope = PlaybackCallScope(MediaPriority.SELECTED_SUBTITLE)
        val cancellation = currentCoroutineContext()[Job]?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause -> if (cause != null) scope.close() }
        val client = PlayerPlaybackNetworking.playbackHttpClient.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build()
        val factory = scope.factory(client)
        fun request() = Request.Builder().url(url).apply { headers.forEach { (name, value) -> if (!name.equals("Range", true)) header(name, value) } }.header("Accept-Encoding", "identity")
        try {
            val head = factory.newCall(request().head().build())
            val identity = try {
                head.execute().use {
                    if (!it.isSuccessful) return@withContext null
                    val length = it.header("Content-Length")?.toLongOrNull()?.takeIf { length -> length >= CHUNK_SIZE * 2 } ?: return@withContext null
                    val etag = it.header("ETag")?.takeIf { value -> value.startsWith('"') && value.endsWith('"') } ?: return@withContext null
                    Triple(length, etag, it.request.url)
                }
            } finally { scope.finished(head) }
            fun sum(offset: Long): Long {
                val call = factory.newCall(request().header("Range", "bytes=$offset-${offset + CHUNK_SIZE - 1}").header("If-Match", identity.second).build())
                try {
                    call.execute().use { response ->
                        val range = MediaResponseValidation.parseContentRange(response.header("Content-Range"))
                        if (response.code != 206 || range == null || range.start != offset || range.end != offset + CHUNK_SIZE - 1 || range.total != identity.first || response.header("ETag") != identity.second || response.request.url != identity.third) throw IOException("Subtitle hash resource changed")
                        val source = response.body?.source() ?: throw EOFException("Missing subtitle hash body")
                        var sum = 0L
                        repeat((CHUNK_SIZE / 8).toInt()) { sum += source.readLongLe() }
                        return sum
                    }
                } finally { scope.finished(call) }
            }
            Result("%016x".format(identity.first + sum(0) + sum(identity.first - CHUNK_SIZE)), identity.first)
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            PlaybackTransferStats.event("subtitle_hash_unavailable")
            null
        } finally { cancellation?.dispose(); scope.close() }
    }
    internal fun ByteArray.toLongLE(): Long {
        var value = 0L
        for (i in 0 until 8) value = value or ((this[i].toLong() and 255) shl (i * 8))
        return value
    }
}
