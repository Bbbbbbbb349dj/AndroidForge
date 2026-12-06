package com.nuvio.app.features.player

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.nuvio.app.core.network.MediaRequestScheduler
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/** Unknown values stay absent. Rates include consumer pacing and are never called physical link speed. */
internal object PlaybackTransferStats {
    val cacheHits = AtomicLong()
    val cacheBytes = AtomicLong()
    val prefetchFailures = AtomicLong()
    val retries = AtomicLong()
    val transferredBytes = AtomicLong()
    @Volatile var rangeLatencyMs = 0L; private set
    @Volatile private var rangeLatencyObserved = false
    @Volatile var headersTtfbMs: Long? = null; private set
    @Volatile var effectiveBytesPerSecond: Long? = null; private set
    @Volatile var smoothedBytesPerSecond: Long? = null; private set
    @Volatile var dnsMs: Long? = null; private set
    @Volatile var tlsMs: Long? = null; private set
    @Volatile var connectMs: Long? = null; private set
    @Volatile var thermalStatus = 0; private set
    @Volatile var droppedFrames = 0L
    @Volatile var codecQuerySummary: String? = null
    @Volatile var mediaBitrate: Int? = null
    @Volatile var bufferMs = 0L
    @Volatile var memoryLow = false; private set
    private var context: Context? = null
    @Volatile private var currentDefaultNetwork: Network? = null
    @Volatile private var memorySampleAt = -1L
    @Volatile private var freeSystemBytes: Long? = null
    fun refreshMemoryState() {
        val now = SystemClock.elapsedRealtime()
        if (memorySampleAt >= 0 && now - memorySampleAt < 2_000) return
        val manager = context?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        memoryLow = memory.lowMemory
        freeSystemBytes = memory.availMem
        memorySampleAt = now
    }
    private val events = ArrayDeque<JSONObject>()
    @Synchronized fun initialize(context: Context) {
        if (this.context != null) return
        this.context = context.applicationContext
        refreshMemoryState()
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (Build.VERSION.SDK_INT >= 29) {
            thermalStatus = power.currentThermalStatus
            power.addThermalStatusListener { thermalStatus = it }
        }
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (Build.VERSION.SDK_INT >= 24) try {
            currentDefaultNetwork = manager?.activeNetwork
            manager?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (network != currentDefaultNetwork) { currentDefaultNetwork = network; networkChanged() }
                }
                override fun onLost(network: Network) {
                    // Android may deliver the old network's loss after the replacement's arrival.
                    if (network == currentDefaultNetwork) { currentDefaultNetwork = null; networkChanged() }
                }
            })
        } catch (_: SecurityException) { event("network_observer_unavailable") }
    }
    private fun networkChanged() {
        MediaRequestScheduler.networkChanged()
        com.nuvio.app.core.network.SharedOkHttpClient.base.connectionPool.evictAll()
        smoothedBytesPerSecond = null
        effectiveBytesPerSecond = null
        headersTtfbMs = null
        rangeLatencyMs = 0L
        rangeLatencyObserved = false
        dnsMs = null; connectMs = null; tlsMs = null
        event("network_changed")
    }
    @Synchronized fun sample(bytes: Long, durationMs: Long, headerMs: Long, range: Boolean, dns: Long, connect: Long, tls: Long) {
        transferredBytes.addAndGet(bytes)
        if (headerMs >= 0) headersTtfbMs = headerMs
        dnsMs = dns; connectMs = connect; tlsMs = tls
        if (range && headerMs >= 0) { rangeLatencyMs = headerMs; rangeLatencyObserved = true }
        if (bytes > 0 && durationMs > 0) {
            val rate = bytes * 1000L / durationMs
            effectiveBytesPerSecond = rate
            smoothedBytesPerSecond = smoothedBytesPerSecond?.let { (it * 3 + rate) / 4 } ?: rate
        }
    }
    @Synchronized fun event(type: String, stage: String? = null, durationMs: Long? = null) {
        val event = JSONObject().put("time_ms", SystemClock.elapsedRealtime()).put("type", type)
        if (stage != null) event.put("stage", stage)
        if (durationMs != null) event.put("duration_ms", durationMs)
        events.addLast(event)
        while (events.size > 128) events.removeFirst()
    }
    @Synchronized fun append(json: String, startup: PlaybackStartupSnapshot? = null): String {
        val info = try { JSONObject(json) } catch (_: Exception) { JSONObject() }
        refreshMemoryState()
        val runtime = Runtime.getRuntime()
        val diagnostic = JSONObject()
            .put("scope", "process transport counters; stage and frame belong to current session")
            .put("codec_capability_queries", codecQuerySummary ?: JSONObject.NULL)
            .put("scheduler", MediaRequestScheduler.snapshot()).put("range_header_latency_ms", if (rangeLatencyObserved) rangeLatencyMs else JSONObject.NULL)
            .put("cache_hits", cacheHits.get()).put("cache_bytes", cacheBytes.get())
            .put("network_bytes", transferredBytes.get()).put("prefetch_failures", prefetchFailures.get())
            .put("retries", retries.get()).put("thermal_status", if (Build.VERSION.SDK_INT >= 29) thermalStatus else JSONObject.NULL)
            .put("buffer_ms", bufferMs).put("dropped_frames", droppedFrames)
            .put("java_heap_bytes", runtime.totalMemory() - runtime.freeMemory())
            .put("free_system_memory_bytes", freeSystemBytes ?: JSONObject.NULL).put("memory_low", if (freeSystemBytes == null) JSONObject.NULL else memoryLow)
            .put("media_bitrate_bps", mediaBitrate ?: JSONObject.NULL)
            .put("headers_ttfb_ms", headersTtfbMs ?: JSONObject.NULL)
            .put("effective_body_bytes_per_second", effectiveBytesPerSecond ?: JSONObject.NULL)
            .put("smoothed_body_bytes_per_second", smoothedBytesPerSecond ?: JSONObject.NULL)
            .put("rate_note", "body-consumption rate, not physical/sustainable link capacity")
            .put("dns_ms", dnsMs ?: JSONObject.NULL).put("connect_including_tls_ms", connectMs ?: JSONObject.NULL)
            .put("tls_ms", tlsMs ?: JSONObject.NULL)
        startup?.let {
            diagnostic.put("session", it.sessionId).put("stage", it.stage.name)
                .put("stage_elapsed_ms", SystemClock.elapsedRealtime() - it.stageStartedAtMs)
                .put("startup_elapsed_ms", (it.firstFrameAtMs ?: SystemClock.elapsedRealtime()) - it.startedAtMs)
                .put("first_frame_ms", it.firstFrameAtMs?.minus(it.startedAtMs) ?: JSONObject.NULL)
                .put("video_decoder_ms", it.videoDecoderInitializedAtMs?.minus(it.startedAtMs) ?: JSONObject.NULL)
                .put("audio_decoder_ms", it.audioDecoderInitializedAtMs?.minus(it.startedAtMs) ?: JSONObject.NULL)
        }
        diagnostic.put("events", org.json.JSONArray(events.toList()))
        info.put("diagnostics", diagnostic)
        return info.toString()
    }
}
