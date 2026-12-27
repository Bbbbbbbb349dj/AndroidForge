package com.nuvio.app.features.player

import android.content.Context
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.nuvio.app.core.diagnostics.SentryNetworkBreadcrumbInterceptor
import com.nuvio.app.core.network.IPv4FirstDns
import com.nuvio.app.core.network.NetworkErrorInterceptor
import java.net.HttpURLConnection
import java.net.URL
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

internal object PlayerPlaybackNetworking {
    internal const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val DEFAULT_STREAM_HEADERS = mapOf(
        "User-Agent" to DEFAULT_USER_AGENT,
    )

    internal val playbackHttpClient: OkHttpClient by lazy {
        com.nuvio.app.core.network.SharedOkHttpClient.base.newBuilder()
            .dns(IPv4FirstDns())
            .eventListenerFactory { PlaybackNetworkEvents() }
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .addInterceptor(MediaResponseValidationInterceptor())
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                val origin = chain.call().request().url
                if (origin.isHttps && !request.url.isHttps) {
                    throw MediaResponseException(MediaResponseFailure.UNSAFE_REDIRECT, "HTTPS media redirected to insecure HTTP")
                }
                val sameOrigin = request.url.scheme == origin.scheme &&
                    request.url.host == origin.host && request.url.port == origin.port
                // OkHttp strips Authorization on redirect, but provider-supplied Cookie also
                // needs origin isolation. Referer/Origin are retained for CDN compatibility.
                val safeRequest = if (sameOrigin) request else request.newBuilder()
                    .removeHeader("Authorization")
                    .removeHeader("Proxy-Authorization")
                    .removeHeader("Cookie")
                    .build()
                chain.proceed(safeRequest)
            }
            .addInterceptor(NetworkErrorInterceptor())
            .addInterceptor(SentryNetworkBreadcrumbInterceptor())
            .build()
    }

    private val loopbackPlaybackHttpClient: OkHttpClient by lazy {
        playbackHttpClient.newBuilder()
            .addInterceptor { chain ->
                val request = chain.request()
                val requestChain = if (isLoopbackHost(request.url.host)) {
                    chain.withReadTimeout(65, TimeUnit.SECONDS)
                } else {
                    chain
                }
                requestChain.proceed(request)
            }
            .build()
    }

    fun createHttpDataSourceFactory(
        defaultHeaders: Map<String, String> = emptyMap(),
        useLongReadTimeout: Boolean = false,
        startupProgress: PlaybackStartupProgress? = null,
        callScope: PlaybackCallScope? = null,
        providerInterceptor: okhttp3.Interceptor? = null,
    ): DataSource.Factory {
        val requestHeaders = sanitizeHeaders(defaultHeaders)
        val resolvedScope = callScope ?: PlaybackCallScope()
        val transport = if (useLongReadTimeout) loopbackPlaybackHttpClient else playbackHttpClient
        val baseClient = transport.newBuilder()
            .apply { providerInterceptor?.let { addInterceptor(it) } }
            .eventListenerFactory { PlaybackNetworkEvents { call -> resolvedScope.finished(call) } }
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                startupProgress?.stage(PlaybackStartupStage.VALIDATING_RESPONSE)
                response
            }.build()
        val client = requestHeaders.headerValue("Authorization")?.let { authorization ->
            baseClient.newBuilder()
                .addNetworkInterceptor { chain ->
                    val request = chain.request()
                    val origin = chain.call().request().url
                    // Never reattach a media-server credential after a CDN/host redirect.
                    val sameOrigin = request.url.scheme == origin.scheme &&
                        request.url.host == origin.host && request.url.port == origin.port
                    if (sameOrigin && request.header("Authorization") == null) {
                        chain.proceed(
                            request.newBuilder()
                                .header("Authorization", authorization)
                                .build()
                        )
                    } else {
                        chain.proceed(request)
                    }
                }
                .build()
        } ?: baseClient

        return OkHttpDataSource.Factory(resolvedScope.factory(client)).apply {
            setDefaultRequestProperties(requestHeaders)
            if (requestHeaders.headerValue("User-Agent") == null) {
                setUserAgent(DEFAULT_USER_AGENT)
            }
        }
    }

    fun createDataSourceFactory(
        context: Context,
        defaultHeaders: Map<String, String> = emptyMap(),
        useLongReadTimeout: Boolean = false,
        callScope: PlaybackCallScope? = null,
        startupProgress: PlaybackStartupProgress? = null,
    ): DataSource.Factory {
        return DefaultDataSource.Factory(
            context,
            createHttpDataSourceFactory(defaultHeaders, useLongReadTimeout, startupProgress = startupProgress, callScope = callScope),
        )
    }

    // Legacy connection-construction compatibility; no playback consumer uses this path.
    fun openConnection(
        url: String,
        headers: Map<String, String>,
        method: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        range: String? = null,
    ): HttpURLConnection {
        val mergedHeaders = withDefaultUserAgent(headers)
        return (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            requestMethod = method
            setRequestProperty("User-Agent", mergedHeaders.headerValue("User-Agent") ?: DEFAULT_USER_AGENT)
            mergedHeaders.forEach { (key, value) ->
                if (key.equals("Range", ignoreCase = true)) return@forEach
                if (key.equals("User-Agent", ignoreCase = true)) return@forEach
                setRequestProperty(key, value)
            }
            range?.let { setRequestProperty("Range", it) }
        }
    }

    private fun sanitizeHeaders(headers: Map<String, String>): Map<String, String> =
        headers.mapNotNull { (rawKey, rawValue) ->
            val key = rawKey.trim()
            val value = rawValue.trim()
            if (key.isBlank() || value.isBlank() || key.equals("Range", ignoreCase = true)) {
                null
            } else {
                key to value
            }
        }.toMap()

    private fun isLoopbackHost(host: String): Boolean = when (host.lowercase()) {
        "127.0.0.1", "localhost", "::1" -> true
        else -> false
    }

    private fun withDefaultUserAgent(headers: Map<String, String>): Map<String, String> {
        val sanitized = sanitizeHeaders(headers)
        if (sanitized.headerValue("User-Agent") != null) return sanitized
        return DEFAULT_STREAM_HEADERS + sanitized
    }

    private fun Map<String, String>.headerValue(name: String): String? =
        entries.firstOrNull { (key, _) -> key.equals(name, ignoreCase = true) }?.value
}
