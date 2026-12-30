package com.nuvio.app.core.diagnostics

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Response
import okhttp3.Handshake
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Observes call lifecycle without touching requests, headers, bodies, DNS or scheduling. */
internal open class DiagnosticNetworkListener(private val origin: String, private val parentId: String? = null) : EventListener() {
    private val id = UUID.randomUUID().toString()
    private var started = 0L
    private var dnsAt = 0L
    private var connectAt = 0L
    private var tlsAt = 0L
    private var dnsNs = 0L
    private var connectNs = 0L
    private var tlsNs = 0L
    private var firstHeadersNs = 0L
    private var bytes = 0L
    private var requests = 0L
    private var status = 0L
    private var cached = false
    private var duplicate = false
    private var tracked = false
    private var key = 0L
    private var observed = false

    override fun callStart(call: Call) {
        started = System.nanoTime()
        observed = parentId != null || Observability.mode.value != RecordingMode.Standard || Observability.sessionActive.value
        if (!observed) return
        // Keyed digest is process-local, not reversible by guessing titles/IDs from an export.
        key = fingerprint(call.request().method + " " + call.request().url)
        synchronized(inFlight) {
            if (key in inFlight || inFlight.size < 2048) {
                val prior = inFlight[key] ?: 0
                duplicate = prior > 0
                inFlight[key] = prior + 1
                tracked = true
            }
        }
        Observability.event("network", "call-start", "DEBUG", mapOf("concurrentDuplicate" to if (duplicate) 1L else 0L, "requestFingerprint" to key), origin, id, parentId)
    }
    override fun dnsStart(call: Call, domainName: String) { if (observed) dnsAt = System.nanoTime() }
    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) { if (observed && dnsAt != 0L) { dnsNs += System.nanoTime() - dnsAt; dnsAt = 0 } }
    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) { if (observed) connectAt = System.nanoTime() }
    override fun secureConnectStart(call: Call) { if (observed) tlsAt = System.nanoTime() }
    override fun secureConnectEnd(call: Call, handshake: Handshake?) { if (observed && tlsAt != 0L) { tlsNs += System.nanoTime() - tlsAt; tlsAt = 0 } }
    override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: okhttp3.Protocol?) { finishConnect() }
    override fun connectFailed(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: okhttp3.Protocol?, ioe: IOException) { finishConnect() }
    private fun finishConnect() { if (observed && connectAt != 0L) { connectNs += System.nanoTime() - connectAt; connectAt = 0 } }
    override fun requestHeadersStart(call: Call) { if (observed) requests++ }
    override fun responseHeadersEnd(call: Call, response: Response) {
        status = response.code.toLong()
        if (!observed) return
        if (firstHeadersNs == 0L) firstHeadersNs = System.nanoTime() - started
    }
    override fun cacheHit(call: Call, response: Response) { cached = true; status = response.code.toLong() }
    override fun responseBodyEnd(call: Call, byteCount: Long) { if (observed) bytes += byteCount }
    override fun callEnd(call: Call) { finish(call, false, null) }
    override fun callFailed(call: Call, ioe: IOException) { finish(call, true, ioe.javaClass.simpleName) }
    private fun finish(call: Call, failed: Boolean, error: String?) {
        if (!observed) {
            val canceled = call.isCanceled()
            val durationMs = ((System.nanoTime() - started) / 1_000_000).coerceAtLeast(0L)
            if (failed && !canceled) Observability.event("network", "call-failed", "WARN",
                metrics = mapOf("originFingerprint" to origin.hashCode().toLong(), "durationMs" to durationMs,
                    "status" to status), code = error)
            recordStandardOutcome(origin, failed, canceled, status, durationMs, cached)
            return
        }
        if (tracked) synchronized(inFlight) {
            val remaining = (inFlight[key] ?: 1) - 1
            if (remaining <= 0) inFlight.remove(key) else inFlight[key] = remaining
        }
        Observability.event("network", if (failed) "call-failed" else "call-end", if ((failed && !call.isCanceled()) || status >= 400) "WARN" else "DEBUG",
            mapOf("durationMs" to (System.nanoTime() - started) / 1_000_000, "originFingerprint" to origin.hashCode().toLong(),
                "dnsMs" to dnsNs / 1_000_000, "connectMs" to connectNs / 1_000_000, "tlsMs" to tlsNs / 1_000_000,
                "firstHeadersMs" to firstHeadersNs / 1_000_000, "bytes" to bytes, "status" to status,
                "requestAttempts" to requests, "cacheHit" to if (cached) 1L else 0L,
                "duplicate" to if (duplicate) 1L else 0L, "requestFingerprint" to key, "canceled" to if (call.isCanceled()) 1L else 0L),
            error ?: origin, id, parentId)
    }

    companion object {
        private val inFlight = mutableMapOf<Long, Int>()
        private data class Outcomes(var complete: Long = 0, var failed: Long = 0,
            var canceled: Long = 0, var httpErrors: Long = 0, var cached: Long = 0, var duration: Long = 0)
        private val outcomes = mutableMapOf<String, Outcomes>()
        private fun recordStandardOutcome(origin: String, failed: Boolean, canceled: Boolean,
            status: Long, durationMs: Long, cached: Boolean) {
            val batch = synchronized(outcomes) {
                if (origin !in outcomes && outcomes.size >= 32) outcomes.remove(outcomes.keys.first())
                val bucket = outcomes.getOrPut(origin) { Outcomes() }
                bucket.complete++
                if (canceled) bucket.canceled++ else if (failed) bucket.failed++
                if (status >= 400) bucket.httpErrors++
                if (cached) bucket.cached++
                bucket.duration += durationMs
                if (bucket.complete >= 16) outcomes.remove(origin) else null
            } ?: return
            Observability.event("network", "standard-call-batch", "INFO",
                mapOf("originFingerprint" to origin.hashCode().toLong(), "completedCalls" to batch.complete,
                    "transportFailures" to batch.failed, "canceledCalls" to batch.canceled,
                    "httpErrors" to batch.httpErrors, "cacheHits" to batch.cached, "durationTotalMs" to batch.duration))
        }
        private val salt = ByteArray(32).apply { java.security.SecureRandom().nextBytes(this) }
        private val macByThread = object : ThreadLocal<Mac>() {
            override fun initialValue(): Mac = Mac.getInstance("HmacSHA256").apply {
                init(SecretKeySpec(salt, "HmacSHA256"))
            }
        }
        private fun fingerprint(input: String): Long {
            val digest = requireNotNull(macByThread.get()).doFinal(input.toByteArray())
            var value = 0L
            for (i in 0..7) value = (value shl 8) or (digest[i].toLong() and 0xffL)
            return value ushr 4 // same first 15 hex digits, without per-byte formatting allocations
        }
        fun factory(origin: String) = EventListener.Factory { DiagnosticNetworkListener(origin) }
    }
}
