package com.nuvio.app.features.downloads

import java.io.IOException
import okhttp3.Interceptor

internal class DownloadRangeException(message: String) : DownloadResumeException(message)

/** Explicit safety differences from upstream CloudStream: never accept wrong resume offsets. */
internal fun cloudStreamHttpSafety() = Interceptor { chain ->
    val response = chain.proceed(chain.request())
    // Network interceptors see redirect exchanges too. Let OkHttp follow legitimate redirects;
    // apply status/range/representation checks to the final media response instead.
    if (response.isRedirect) return@Interceptor response
    try {
        if (!response.isSuccessful) throw DownloadHttpException(response.code, downloadRetryAfter(response))
        val contentType = response.header("Content-Type").orEmpty().lowercase()
        if (contentType.contains("text/html") || contentType.contains("application/json")) throw DownloadResumeException("Source returned an access page instead of media")
        val requested = chain.request().header("Range")?.let { Regex("bytes=(\\d+)-(\\d*)").matchEntire(it) }
        if (requested != null) {
            val start = requested.groupValues[1].toLong()
            if (response.code != 206 && start > 0) throw DownloadRangeException("Source ignored the resume range. Partial data retained; no prefix replay was performed.")
            if (response.code == 206) {
                val actual = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)").matchEntire(response.header("Content-Range").orEmpty())
                    ?: throw IOException("Invalid Content-Range")
                val first = actual.groupValues[1].toLong()
                val last = actual.groupValues[2].toLong()
                val total = actual.groupValues[3].toLongOrNull()
                if (first != start || last < first || total != null && last >= total ||
                    requested.groupValues[2].toLongOrNull()?.let { last != minOf(it, total?.minus(1) ?: it) } == true) throw IOException("Source returned the wrong byte range")
                val encoding = response.header("Content-Encoding")
                if (encoding != null && !encoding.equals("identity", true)) throw IOException("Source compressed a byte-range response")
            }
        }
        response
    } catch (error: Exception) { response.close(); throw error }
}
