package com.lagradost.cloudstream3.network

import android.content.Context
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.nicehttp.Requests
import okhttp3.Cache
import okhttp3.Headers
import okhttp3.Headers.Companion.toHeaders
import okhttp3.OkHttpClient
import org.conscrypt.Conscrypt
import java.io.File
import java.security.Security

private val defaultHeaders = mapOf("user-agent" to USER_AGENT)

/**
 * Initializes the NiceHttp global client expected by CloudStream extensions.
 *
 * CloudStream performs this from its Application/Activity lifecycle. Mew hosts
 * the CloudStream runtime inside its own process, so the same initialization
 * must be performed explicitly here.
 */
fun Requests.initClient(context: Context) {
    this.baseClient = buildDefaultClient(context)
}

// Keep the two JVM signatures/default-argument bridges used by upstream plugins.
// The host deliberately maintains normal certificate validation.
@Suppress("UNUSED_PARAMETER")
fun Requests.initClient(context: Context, ignoreSSL: Boolean = false) {
    this.baseClient = buildDefaultClient(context, ignoreSSL)
}

fun buildDefaultClient(context: Context): OkHttpClient = buildDefaultClient(context, false)

@Suppress("UNUSED_PARAMETER")
fun buildDefaultClient(context: Context, ignoreSSL: Boolean = false): OkHttpClient {
    // Match CloudStream's Android networking setup. Conscrypt is important for
    // modern TLS interoperability on Android and is installed before OkHttp
    // creates connections.
    runCatching { Security.insertProviderAt(Conscrypt.newProvider(), 1) }

    return OkHttpClient.Builder().eventListenerFactory(com.nuvio.app.core.diagnostics.DiagnosticNetworkListener.factory("cloudstream"))
        .dispatcher(okhttp3.Dispatcher().apply {
            maxRequests = 12
            maxRequestsPerHost = 4
        })
        .addInterceptor(com.nuvio.app.core.network.MediaServerBackoffInterceptor())
        .addInterceptor(CloudStreamHttpAdmission())
        .followRedirects(true)
        .followSslRedirects(true)
        .cache(
            Cache(
                directory = File(context.cacheDir, "cloudstream_http_cache"),
                maxSize = 50L * 1024L * 1024L,
            ),
        )
        .build()
}

fun getHeaders(headers: Map<String, String>, cookie: Map<String, String>): Headers {
    val cookieHeader = if (cookie.isEmpty()) {
        emptyMap()
    } else {
        mapOf("Cookie" to cookie.entries.joinToString(" ") { "${it.key}=${it.value};" })
    }
    return (defaultHeaders + headers + cookieHeader).toHeaders()
}


/** Covers synchronous extension calls as well as the asynchronous dispatcher. */
private class CloudStreamHttpAdmission : okhttp3.Interceptor {
    private class HostGate {
        val permits = java.util.concurrent.Semaphore(4, true)
        var callers = 0
    }
    private val hosts = mutableMapOf<String, HostGate>()
    private val global = java.util.concurrent.Semaphore(12, true)

    override fun intercept(chain: okhttp3.Interceptor.Chain): okhttp3.Response {
        val host = chain.request().url.host
        val gate = synchronized(hosts) { hosts.getOrPut(host) { HostGate() }.also { it.callers++ } }
        val deadline = android.os.SystemClock.elapsedRealtime() + 20_000L
        var acquiredHost = false
        var acquiredGlobal = false
        try {
            fun acquire(semaphore: java.util.concurrent.Semaphore) {
                while (!chain.call().isCanceled() && android.os.SystemClock.elapsedRealtime() < deadline) {
                    if (semaphore.tryAcquire(100L, java.util.concurrent.TimeUnit.MILLISECONDS)) return
                }
                throw java.io.InterruptedIOException("CloudStream HTTP admission canceled or timed out")
            }
            acquire(gate.permits)
            acquiredHost = true
            acquire(global)
            acquiredGlobal = true
            return chain.proceed(chain.request())
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw java.io.InterruptedIOException("CloudStream HTTP admission interrupted").apply { initCause(interrupted) }
        } finally {
            if (acquiredGlobal) global.release()
            if (acquiredHost) gate.permits.release()
            synchronized(hosts) {
                gate.callers--
                if (gate.callers == 0 && hosts[host] === gate) hosts.remove(host)
            }
        }
    }
}
