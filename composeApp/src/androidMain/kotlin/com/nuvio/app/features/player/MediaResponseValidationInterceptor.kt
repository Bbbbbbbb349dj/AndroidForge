package com.nuvio.app.features.player

import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.Response
import okhttp3.ResponseBody
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import java.io.EOFException
import java.io.IOException
import java.net.ProtocolException
import java.util.concurrent.TimeUnit

internal enum class MediaResponseFailure { INVALID_RANGE, INVALID_CONTENT, EMPTY_BODY, TRUNCATED_BODY, UNSAFE_REDIRECT }

/** Source failures must never trigger codec cycling. Messages intentionally contain no URL/token/body. */
internal class MediaResponseException(val failure: MediaResponseFailure, detail: String, cause: Throwable? = null) :
    IOException(detail, cause)

/** Runs on the real pooled Media3 HTTP client, before bytes reach an extractor or the disk cache. */
internal class MediaResponseValidationInterceptor(
    private val sniffTimeoutMillis: Long = 5_000L,
) : Interceptor {
    init { require(sniffTimeoutMillis in 1..5_000L) }

    private fun sniffPrefix(response: Response): ByteArray {
        val timeout = response.body!!.source().timeout()
        val hadDeadline = timeout.hasDeadline()
        val oldDeadline = if (hadDeadline) timeout.deadlineNanoTime() else Long.MAX_VALUE
        // Bound elapsed prefix inspection, not just each individual read. Restore the caller's
        // deadline so this small initial probe cannot become a deadline for the whole movie.
        val sniffDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(sniffTimeoutMillis)
        timeout.deadlineNanoTime(minOf(oldDeadline, sniffDeadline))
        return try { response.peekBody(SNIFF_BYTES).bytes() }
        finally {
            if (hadDeadline) timeout.deadlineNanoTime(oldDeadline) else timeout.clearDeadline()
        }
    }
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        if (request.method != "GET" || !response.isSuccessful) return response
        try {
            val body = response.body
            val lengthHeader = response.header("Content-Length")
            val length = lengthHeader?.trim()?.toLongOrNull()
            if (lengthHeader != null && length == null) {
                throw MediaResponseException(MediaResponseFailure.INVALID_RANGE, "Invalid Content-Length")
            }
            MediaResponseValidation.rangeProblem(
                requestRange = request.header("Range"),
                status = response.code,
                contentRange = response.header("Content-Range"),
                contentLength = length,
                contentEncoding = response.header("Content-Encoding"),
            )?.let { throw MediaResponseException(MediaResponseFailure.INVALID_RANGE, it) }
            if (body == null || body.contentLength() == 0L) {
                throw MediaResponseException(MediaResponseFailure.EMPTY_BODY, "Empty media response")
            }
            val start = if (response.code == 206) {
                MediaResponseValidation.parseContentRange(response.header("Content-Range"))?.start
            } else 0L
            // Offset-zero only: arbitrary compressed/encrypted/index bytes are not document headers.
            // Prefix inspection is byte/time bounded and non-consuming; bytes remain available to Media3.
            if (start == 0L) {
                val prefix = sniffPrefix(response)
                if (prefix.isEmpty()) throw MediaResponseException(MediaResponseFailure.EMPTY_BODY, "Empty media response")
                MediaResponseValidation.errorDocument(prefix)?.let {
                    throw MediaResponseException(MediaResponseFailure.INVALID_CONTENT, it)
                }
            }
            val expected = if (response.code == 206) {
                MediaResponseValidation.parseContentRange(response.header("Content-Range"))!!.length
            } else body.contentLength()
            return response.newBuilder().body(LengthCheckedBody(body, expected)).build()
        } catch (error: Throwable) {
            response.close()
            if (error is EOFException || error is ProtocolException) {
                throw MediaResponseException(MediaResponseFailure.TRUNCATED_BODY, "Truncated media response", error)
            }
            throw error
        }
    }

    private class LengthCheckedBody(
        private val delegate: ResponseBody,
        private val expected: Long,
    ) : ResponseBody() {
        private val checkedSource: BufferedSource by lazy {
            object : ForwardingSource(delegate.source()) {
                private var received = 0L
                override fun read(sink: okio.Buffer, byteCount: Long): Long {
                    val read = try {
                        super.read(sink, byteCount)
                    } catch (error: IOException) {
                        if (error is EOFException || error is ProtocolException) {
                            throw MediaResponseException(MediaResponseFailure.TRUNCATED_BODY, "Truncated media response", error)
                        }
                        throw error
                    }
                    if (read > 0L) received += read
                    if (read == -1L && contentLength() >= 0L && received < contentLength()) {
                        throw MediaResponseException(MediaResponseFailure.TRUNCATED_BODY, "Truncated media response")
                    }
                    return read
                }
            }.buffer()
        }
        override fun contentType(): MediaType? = delegate.contentType()
        override fun contentLength(): Long = expected
        override fun source(): BufferedSource = checkedSource
    }

    private companion object { const val SNIFF_BYTES = 512L }
}
