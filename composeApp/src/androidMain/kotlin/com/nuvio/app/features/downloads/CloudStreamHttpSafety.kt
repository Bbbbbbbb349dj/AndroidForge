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
        if (requested == null && response.code == 206) throw IOException("Unexpected partial response")
        if (requested != null) {
            val start = requested.groupValues[1].toLong()
            if (response.code != 206 && start > 0) throw DownloadRangeException("Source ignored the resume range. Partial data retained; no prefix replay was performed.")
            if (response.code == 206) {
                validatePartialResponse(start, requested.groupValues[2].toLongOrNull(), response.header("Content-Range"),
                    response.header("Content-Length")?.let { it.toLongOrNull() ?: throw IOException("Invalid Content-Length") })
                val encoding = response.header("Content-Encoding")
                if (encoding != null && !encoding.equals("identity", true)) throw IOException("Source compressed a byte-range response")
            }
        }
        response
    } catch (error: Exception) { response.close(); throw error }
}
