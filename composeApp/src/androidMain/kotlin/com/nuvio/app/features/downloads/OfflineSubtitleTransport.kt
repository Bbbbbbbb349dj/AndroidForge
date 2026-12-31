package com.nuvio.app.features.downloads

import com.nuvio.app.features.autosync.SubtitleCharsetDetector
import com.nuvio.app.features.player.InternetSubtitlePlatform
import com.nuvio.app.features.player.copySubtitleBounded
import com.nuvio.app.features.streams.StreamSubtitle
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response

/** No activity, player call scope or playback cache is needed for an offline track. */
internal suspend fun readOfflineTrack(track: StreamSubtitle): String {
    if (track.url.startsWith("file:") || track.url.startsWith("content:")) {
        return InternetSubtitlePlatform.readSubtitle(track.url)
    }
    val headers = track.headers.orEmpty()
    val client = downloadHttpClient.newBuilder()
        .cookieJar(DownloadHttpSession(track.url, headers, downloadHttpClient.cookieJar))
        .addNetworkInterceptor(downloadOrigins)
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (response.isRedirect || response.isSuccessful) return@addNetworkInterceptor response
            response.use { throw DownloadHttpException(it.code, downloadRetryAfter(it)) }
        }.build()
    val request = buildDownloadRequest(track.url, headers.filterKeys { !it.equals("Cookie", true) })
    return suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val status = (e as? DownloadHttpException)?.statusCode
                val failure = if (status == null) e else OfflineSubtitleFailure("http", status)
                if (continuation.isActive) continuation.resumeWith(Result.failure(failure))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        if (!it.isSuccessful) throw OfflineSubtitleFailure("http", it.code)
                        val body = it.body ?: throw OfflineSubtitleFailure("empty")
                        if (body.contentLength() > 2 * 1024 * 1024) throw OfflineSubtitleFailure("size-limit")
                        Result.success(decodeOfflineTrack(body.byteStream()))
                    }
                } catch (error: Exception) { Result.failure(error) }
                if (continuation.isActive) continuation.resumeWith(result)
            }
        })
    }
}

internal fun decodeOfflineTrack(stream: InputStream): String {
    fun bounded(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        copySubtitleBounded(input, output)
        return output.toByteArray()
    }
    val bytes = bounded(stream)
    val raw = when {
        bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte() ->
            GZIPInputStream(bytes.inputStream()).use(::bounded)
        bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte() ->
            ZipInputStream(bytes.inputStream()).use { zip ->
                // Never extract paths or guess which episode a multi-file pack contains.
                val first = zip.nextEntry ?: throw OfflineSubtitleFailure("empty")
                if (first.isDirectory || first.name.substringAfterLast('.').lowercase() !in
                    setOf("srt", "vtt", "ass", "ssa", "ttml")) throw OfflineSubtitleFailure("unsupported-format")
                val data = bounded(zip)
                if (zip.nextEntry != null) throw OfflineSubtitleFailure("multi-track-archive")
                data
            }
        else -> bytes
    }
    return SubtitleCharsetDetector.decode(raw)
}
