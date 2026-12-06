@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.net.Uri
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import com.nuvio.app.core.network.MediaPriority
import com.nuvio.app.core.network.SharedOkHttpClient
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException

/** Optional inspection is lower priority than playback; size is bounded before decoding/parsing. */
internal actual suspend fun loadQualityPlaylist(url: String, headers: Map<String, String>): QualityPlaylistDocument =
    suspendCancellableCoroutine { continuation ->
        val scope = PlaybackCallScope(MediaPriority.QUALITY)
        val request = Request.Builder().url(url).apply { headers.forEach { (name, value) -> header(name, value) } }.build()
        val call = scope.factory(SharedOkHttpClient.base).newCall(request)
        continuation.invokeOnCancellation { scope.close() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                scope.finished(call); scope.close()
                if (continuation.isActive) continuation.resumeWith(Result.failure(e))
            }
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        if (!it.isSuccessful) throw IOException("HLS inspection HTTP ${it.code}")
                        val body = it.body ?: throw IOException("Empty HLS inspection response")
                        if (body.contentLength() > MAX_PLAYLIST) throw IOException("HLS playlist exceeds inspection limit")
                        val output = ByteArrayOutputStream()
                        body.byteStream().use { stream ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                val read = stream.read(buffer)
                                if (read < 0) break
                                if (output.size() + read > MAX_PLAYLIST) throw IOException("HLS playlist exceeds inspection limit")
                                if (read > 0) output.write(buffer, 0, read)
                            }
                        }
                        val bytes = output.toByteArray()
                        val finalUrl = it.request.url.toString()
                        HlsPlaylistParser().parse(Uri.parse(finalUrl), bytes.inputStream())
                        QualityPlaylistDocument(finalUrl, bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF"))
                    }
                }
                scope.finished(call); scope.close()
                if (continuation.isActive) continuation.resumeWith(result)
            }
        })
    }
private const val MAX_PLAYLIST = 1024 * 1024
