package com.nuvio.app.features.downloads

import com.nuvio.app.core.diagnostics.Observability

import com.nuvio.app.core.logging.InAppLogger
import java.util.concurrent.atomic.AtomicLong
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor

/** Execution-local cookies; never import browser cookies or persist new session credentials. */
internal class DownloadHttpSession(source: String, headers: Map<String, String>, private val delegate: CookieJar) : CookieJar {
    private val cookies = mutableListOf<Cookie>()
    init {
        val url = source.toHttpUrl()
        headers.entries.firstOrNull { it.key.equals("Cookie", true) }?.value?.split(';')?.forEach { part ->
            val name = part.substringBefore('=').trim()
            if ('=' in part && name.isNotEmpty()) runCatching {
                Cookie.Builder().name(name).value(part.substringAfter('=').trim()).hostOnlyDomain(url.host)
                    .path("/").apply { if (url.isHttps) secure() }.build()
            }.getOrNull()?.let(cookies::add)
        }
    }
    @Synchronized override fun saveFromResponse(url: HttpUrl, incoming: List<Cookie>) {
        incoming.forEach { cookie ->
            cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
            if (cookie.expiresAt > System.currentTimeMillis()) cookies += cookie
        }
        // Keep transient download cookies transient even when an upstream client has a persistent jar.
    }
    @Synchronized override fun loadForRequest(url: HttpUrl): List<Cookie> {
        cookies.removeAll { it.expiresAt <= System.currentTimeMillis() }
        val local = cookies.filter { it.matches(url) }
        return delegate.loadForRequest(url).filter { original -> local.none { it.name == original.name } } + local
    }
}

/** Omit all paths, hosts, arbitrary header names/values, validators, cookie values and error messages. */
internal fun downloadDiagnostic(event: String, detail: String) = InAppLogger.info("DownloadHTTP", "$event $detail")

internal fun downloadHttpDiagnostics(taskId: String? = null): Interceptor {
    val sequence = AtomicLong()
    return Interceptor { chain ->
        val request = chain.request()
        val id = sequence.incrementAndGet()
        val start = System.nanoTime()
        val exchange = Observability.newOperationId()
        val range = request.header("Range")?.takeIf { Regex("bytes=\\d+-\\d*").matches(it) } ?: "none"
        fun elapsed() = (System.nanoTime() - start) / 1_000_000
        val rangeStart = range.substringAfter("bytes=", "").substringBefore('-').toLongOrNull() ?: -1L
        val rangeEnd = range.substringAfter('-', "").toLongOrNull() ?: -1L
        val agent = request.header("User-Agent").orEmpty()
        val agentKind = when { "Chrome/" in agent -> "chrome"; agent.startsWith("okhttp/") -> "okhttp"; agent.isEmpty() -> "none"; else -> "source-custom" }
        downloadDiagnostic("request", "exchange=$id method=${request.method} range=$range " +
            "ua=${request.header("User-Agent") != null} uaKind=$agentKind identityEncoding=${request.header("Accept-Encoding").equals("identity", true)} referer=${request.header("Referer") != null} " +
            "origin=${request.header("Origin") != null} sessionCookie=${request.header("Cookie") != null} " +
            "auth=${request.header("Authorization") != null}")
        Observability.event("download-http", "request", "DEBUG", mapOf(
            "rangeStart" to rangeStart, "rangeEndInclusive" to rangeEnd,
            "rangeRequested" to if (request.header("Range") != null) 1L else 0L,
            "cookiePresent" to if (request.header("Cookie") != null) 1L else 0L,
            "authPresent" to if (request.header("Authorization") != null) 1L else 0L,
            "refererPresent" to if (request.header("Referer") != null) 1L else 0L),
            correlation = exchange, parent = taskId)
        try {
            val response = chain.proceed(request)
            val returnedRange = response.header("Content-Range")?.takeIf {
                Regex("bytes (?:\\d+-\\d+|\\*)/(?:\\d+|\\*)").matches(it)
            } ?: "none"
            val mime = response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
            val kind = when {
                mime.startsWith("video/") -> "video"
                mime.startsWith("audio/") -> "audio"
                "mpegurl" in mime || "dash+xml" in mime -> "manifest"
                mime in setOf("text/html", "application/json") -> "error-document"
                else -> "other"
            }
            downloadDiagnostic("response", "exchange=$id status=${response.code} headersMs=${elapsed()} " +
                "redirect=${response.isRedirect} length=${response.body?.contentLength()} " +
                "protocol=${response.protocol} contentKind=$kind returnedRange=$returnedRange partial=${response.code == 206} rangeAdvertised=${response.header("Accept-Ranges").equals("bytes", true)} " +
                "validator=${response.header("ETag") != null || response.header("Last-Modified") != null} " +
                "newCookies=${response.headers.values("Set-Cookie").size}")
            Observability.event("download-http", "response-headers", if (response.code >= 400) "WARN" else "DEBUG", mapOf(
                "status" to response.code.toLong(), "headersMs" to elapsed(),
                "contentLength" to (response.header("Content-Length")?.toLongOrNull() ?: -1L),
                "acceptRanges" to if (response.header("Accept-Ranges").equals("bytes", true)) 1L else 0L,
                "hasContentRange" to if (returnedRange != "none") 1L else 0L,
                "redirect" to if (response.isRedirect) 1L else 0L,
                "validatorPresent" to if (response.header("ETag") != null || response.header("Last-Modified") != null) 1L else 0L),
                kind, exchange, taskId)
            response
        } catch (error: java.io.IOException) {
            val cancelled = chain.call().isCanceled()
            Observability.event("download-http", if (cancelled) "request-cancelled" else "request-failure",
                if (cancelled) "INFO" else "WARN", mapOf(
                "headersMs" to elapsed(), "status" to ((error as? DownloadHttpException)?.statusCode ?: -1).toLong(),
                "cancelled" to if (chain.call().isCanceled()) 1L else 0L,
                "requestedRange" to if (range == "none") 0L else 1L
            ), error.javaClass.simpleName, exchange, taskId)
            downloadDiagnostic("failure", "exchange=$id headersMs=${elapsed()} kind=${error.javaClass.simpleName}")
            throw error
        }
    }
}

internal fun downloadRetryAfter(response: okhttp3.Response): Long? {
    val value = response.header("Retry-After") ?: return null
    val seconds = value.toLongOrNull()
    val millis = if (seconds != null) seconds.coerceIn(0L, 3600L) * 1000 else runCatching {
        java.time.ZonedDateTime.parse(value, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
            .toInstant().toEpochMilli() - System.currentTimeMillis()
    }.getOrNull() ?: return null
    return millis.coerceIn(0L, 3_600_000L)
}
