package com.nuvio.app.features.player

import android.os.SystemClock
import com.nuvio.app.core.logging.InAppLogger
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Protocol
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.atomic.AtomicLong

/** Per-call timings from actual OkHttp callbacks, not inferred from an aggregate bandwidth meter. */
internal class PlaybackNetworkEvents(private val onFinished: (Call) -> Unit = {}) : EventListener() {
    private val id = nextId.incrementAndGet()
    private var started = 0L
    private var dnsStarted = 0L
    private var connectStarted = 0L
    private var tlsStarted = 0L
    private var requestSent = 0L
    private var bodyStarted = 0L
    private var dnsMs = 0L
    private var connectMs = 0L
    private var tlsMs = 0L
    private var headersTtfbMs = -1L
    private var bodyMs = 0L
    private var bytes = 0L
    private var newConnection = false
    private var protocol = "unknown"

    override fun callStart(call: Call) { started = now() }
    override fun dnsStart(call: Call, domainName: String) { dnsStarted = now() }
    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
        dnsMs += now() - dnsStarted
    }
    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        newConnection = true
        connectStarted = now()
    }
    override fun secureConnectStart(call: Call) { tlsStarted = now() }
    override fun secureConnectEnd(call: Call, handshake: Handshake?) { tlsMs += now() - tlsStarted }
    override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) {
        connectMs += now() - connectStarted // Includes TLS; tlsMs is separately reported, not added twice.
    }
    override fun connectionAcquired(call: Call, connection: Connection) { protocol = connection.protocol().toString() }
    override fun requestHeadersEnd(call: Call, request: okhttp3.Request) { requestSent = now() }
    override fun responseHeadersEnd(call: Call, response: okhttp3.Response) {
        headersTtfbMs = now() - requestSent
    }
    override fun responseBodyStart(call: Call) { bodyStarted = now() }
    override fun responseBodyEnd(call: Call, byteCount: Long) {
        bytes += byteCount
        bodyMs += now() - bodyStarted
    }
    override fun callEnd(call: Call) { onFinished(call); report("complete", call) }
    override fun callFailed(call: Call, ioe: IOException) {
        onFinished(call)
        // No exception message: transport exceptions can contain signed URLs or credentials.
        report("failed:${ioe.javaClass.simpleName}", call)
    }
    private fun report(outcome: String, call: Call) {
        PlaybackTransferStats.sample(bytes, bodyMs, headersTtfbMs, call.request().header("Range") != null, dnsMs, connectMs, tlsMs)
        val total = (now() - started).coerceAtLeast(0L)
        val bodyKbps = if (bodyMs > 0L) bytes.toDouble() * 8.0 / bodyMs else 0.0
        InAppLogger.info("Player/NetworkTiming", "request=$id outcome=$outcome protocol=$protocol " +
            "reused=${!newConnection} dnsMs=$dnsMs connectIncludingTlsMs=$connectMs tlsMs=$tlsMs " +
            "headersTtfbMs=$headersTtfbMs bodyMs=$bodyMs bodyBytes=$bytes bodyKbps=${bodyKbps.toLong()} totalMs=$total")
    }
    private fun now(): Long = SystemClock.elapsedRealtime()
    private companion object { val nextId = AtomicLong() }
}
