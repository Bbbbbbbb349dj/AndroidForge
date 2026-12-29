package com.nuvio.app.core.diagnostics

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.core.content.FileProvider
import com.nuvio.app.core.build.AppVersionConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal actual object Observability {
    actual val supported = true
    private val recording = MutableStateFlow(RecordingMode.Standard)
    actual val mode: StateFlow<RecordingMode> = recording
    private val active = MutableStateFlow(false)
    actual val sessionActive: StateFlow<Boolean> = active
    private val sample = MutableStateFlow<DiagnosticLiveSample?>(null)
    actual val liveSample: StateFlow<DiagnosticLiveSample?> = sample
    private val showOverlay = MutableStateFlow(false)
    actual val overlayEnabled: StateFlow<Boolean> = showOverlay
    private val overlayViews = mutableMapOf<Activity, android.widget.TextView>()
    private val resumedActivities = mutableSetOf<Activity>()
    private val touchCount = AtomicLong()
    private val touchDispatchNs = AtomicLong()
    private val touchQueueDelayMs = AtomicLong()
    private val maxTouchDispatchNs = AtomicLong()
    private val frameGpuNs = AtomicLong()
    private val gpuFrameCount = AtomicLong()
    private val tracing = java.util.concurrent.atomic.AtomicBoolean(false)
    private val traceLock = Any()
    @Volatile private var traceGeneration = 0L
    private var traceTask: java.util.concurrent.ScheduledFuture<*>? = null
    @Volatile private var refreshRate = 0f
    @Volatile private var session = UUID.randomUUID().toString()
    private val sequence = AtomicLong()
    private val dropped = AtomicLong()
    private val writeFailures = AtomicLong()
    @Volatile private var context: Application? = null
    private val writer = ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, ArrayBlockingQueue(512),
        { runnable -> Thread(runnable, "nuvio-diagnostics-io").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()).apply { allowCoreThreadTimeOut(true) }
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "nuvio-diagnostics-monitor").apply { isDaemon = true } }
    private val foreground = AtomicLong()
    private val lastHeartbeat = AtomicLong()
    private val frames = AtomicLong()
    private val jank = AtomicLong()
    private val frozen = AtomicLong()
    private val totalFrameNs = AtomicLong()
    private val missedFrameCallbacks = AtomicLong()
    private var stallReported = false
    private var cpuMs = 0L
    private var sampledAt = 0L
    private var launchAt = 0L
    private var firstResume = true
    private var firstActivityCreatedAt = 0L
    private const val MAX_LOG_BYTES = 512 * 1024L
    private const val LOG_COUNT = 4

    fun initialize(app: Application) {
        if (context != null) return
        context = app
        launchAt = SystemClock.elapsedRealtime()
        val main = Handler(Looper.getMainLooper())
        val frameThread = HandlerThread("nuvio-frame-metrics").apply { start() }
        val frameHandler = Handler(frameThread.looper)
        val listeners = mutableMapOf<Activity, Window.OnFrameMetricsAvailableListener>()
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) {
                if (firstResume && firstActivityCreatedAt == 0L) firstActivityCreatedAt = SystemClock.elapsedRealtime()
                if (Build.VERSION.SDK_INT >= 24) {
                    val refresh = a.window.decorView.display?.refreshRate?.takeIf { it > 0 } ?: 60f
                    refreshRate = refresh
                    val budget = (1e9 / refresh).toLong()
                    val listener = Window.OnFrameMetricsAvailableListener { _, metrics, missed ->
                        val ns = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
                        if (ns >= 0) {
                            frames.incrementAndGet()
                            totalFrameNs.addAndGet(ns)
                            val deadline = if (Build.VERSION.SDK_INT >= 31) metrics.getMetric(FrameMetrics.DEADLINE) else budget
                            if (ns > (if (deadline > 0) deadline else budget)) jank.incrementAndGet()
                            if (ns >= 700_000_000) frozen.incrementAndGet()
                            if (Build.VERSION.SDK_INT >= 31) {
                                val gpu = metrics.getMetric(FrameMetrics.GPU_DURATION)
                                if (gpu >= 0) { frameGpuNs.addAndGet(gpu); gpuFrameCount.incrementAndGet() }
                            }
                        }
                        missedFrameCallbacks.addAndGet(missed.toLong())
                    }
                    runCatching {
                        a.window.addOnFrameMetricsAvailableListener(listener, frameHandler)
                        listeners[a] = listener
                    }
                }
                event("lifecycle", "activity-created", code = a.javaClass.simpleName)
            }
            override fun onActivityStarted(a: Activity) { foreground.incrementAndGet(); lastHeartbeat.set(SystemClock.elapsedRealtime()) }
            override fun onActivityResumed(a: Activity) {
                resumedActivities.add(a)
                if (showOverlay.value) attachOverlay(a)
                event("lifecycle", "activity-resumed", code = a.javaClass.simpleName)
                if (firstResume) {
                    firstResume = false
                    val now = SystemClock.elapsedRealtime()
                    event("performance", "first-activity-resume", metrics = mapOf(
                        "elapsedMs" to (now - firstActivityCreatedAt.takeIf { it > 0L }.let { it ?: now }),
                        "processAgeMs" to (now - launchAt)))
                }
            }
            override fun onActivityPaused(a: Activity) {
                resumedActivities.remove(a); detachOverlay(a)
                event("lifecycle", "activity-paused", code = a.javaClass.simpleName)
            }
            override fun onActivityStopped(a: Activity) { foreground.decrementAndGet() }
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
            override fun onActivityDestroyed(a: Activity) {
                resumedActivities.remove(a); detachOverlay(a)
                if (Build.VERSION.SDK_INT >= 24) listeners.remove(a)?.let { runCatching { a.window.removeOnFrameMetricsAvailableListener(it) } }
                if (recording.value == RecordingMode.DeepProfiling) {
                    val weak = java.lang.ref.WeakReference(a)
                    val name = a.javaClass.simpleName
                    scheduler.schedule({
                        event("memory", "destroyed-activity-reachability", "DEBUG",
                            mapOf("stillReachable" to if (weak.get() != null) 1L else 0L), name)
                    }, 30, TimeUnit.SECONDS)
                }
            }
        })
        main.post(object : Runnable {
            override fun run() {
                lastHeartbeat.set(SystemClock.elapsedRealtime())
                main.postDelayed(this, 1000)
            }
        })
        scheduler.scheduleWithFixedDelay({ runCatching { monitor(app) } }, 2, 2, TimeUnit.SECONDS)
        event("lifecycle", "process-start")
        enqueue { recordExits(app) }
    }

    actual fun setOverlayEnabled(enabled: Boolean) {
        showOverlay.value = enabled
        if (context == null) return
        Handler(Looper.getMainLooper()).post {
            if (enabled) resumedActivities.toList().forEach(::attachOverlay)
            else overlayViews.keys.toList().forEach(::detachOverlay)
        }
    }

    private fun attachOverlay(activity: Activity) {
        if (overlayViews.containsKey(activity)) return
        val root = activity.window.decorView as? android.widget.FrameLayout ?: return
        val view = android.widget.TextView(activity).apply {
            setTextColor(android.graphics.Color.WHITE); setBackgroundColor(0xd9101612.toInt())
            textSize = 11f; setPadding(12, 8, 12, 8); isClickable = false; isFocusable = false
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            text = "Nuvio diagnostics: collecting"
        }
        val params = android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP or android.view.Gravity.END)
        params.topMargin = (48 * activity.resources.displayMetrics.density).toInt()
        params.marginEnd = (8 * activity.resources.displayMetrics.density).toInt()
        root.addView(view, params)
        overlayViews[activity] = view
    }

    private fun detachOverlay(activity: Activity) {
        overlayViews.remove(activity)?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
    }

    fun touchDispatch(queueMs: Long, durationNs: Long) {
        if (context == null || (!active.value && recording.value == RecordingMode.Standard)) return
        touchCount.incrementAndGet(); touchQueueDelayMs.addAndGet(queueMs.coerceAtLeast(0))
        touchDispatchNs.addAndGet(durationNs.coerceAtLeast(0))
        maxTouchDispatchNs.accumulateAndGet(durationNs) { old, new -> maxOf(old, new) }
    }

    // Sampling is opt-in and bounded. Only method/class/line and anonymous thread IDs
    // are captured; native VM trace files can expose arbitrary thread names.
    private fun startCpuTrace() = synchronized(traceLock) {
        if (tracing.get()) return@synchronized
        runCatching {
            val output = File(directory(), "cpu-stack-samples.txt")
            output.writeText("Nuvio Java stack samples; wall-clock sampling, not CPU time\n")
            tracing.set(true); traceGeneration++
            val generation = traceGeneration
            val start = SystemClock.elapsedRealtime()
            traceTask = scheduler.scheduleWithFixedDelay({
                synchronized(traceLock) {
                    if (tracing.get() && traceGeneration == generation) {
                        runCatching {
                            if (SystemClock.elapsedRealtime() - start >= 30_000 || output.length() >= 2L * 1024 * 1024) {
                                stopCpuTrace()
                            } else {
                                val record = buildString {
                                    appendLine("elapsedMs=${SystemClock.elapsedRealtime() - start}")
                                    Thread.getAllStackTraces().entries.take(48).forEach { (thread, stack) ->
                                        appendLine("threadId=${thread.id} state=${thread.state.name}")
                                        stack.take(24).forEach { appendLine("${it.className}.${it.methodName}:${it.lineNumber}") }
                                    }
                                }
                                if (output.length() + record.toByteArray().size <= 2L * 1024 * 1024) output.appendText(record) else stopCpuTrace()
                            }
                        }.onFailure { stopCpuTrace(); writeFailures.incrementAndGet() }
                    }
                }
            }, 0, 500, TimeUnit.MILLISECONDS)
            event("performance", "java-stack-sampling-start")
        }.onFailure { tracing.set(false); event("performance", "java-stack-sampling-unavailable", "WARN", code = it.javaClass.simpleName) }
    }

    private fun stopCpuTrace() = synchronized(traceLock) {
        if (!tracing.getAndSet(false)) return@synchronized
        traceTask?.cancel(false); traceTask = null
        event("performance", "java-stack-sampling-stop")
    }

    private fun directory(): File = File(requireNotNull(context).noBackupFilesDir, "diagnostics-v1").apply { mkdirs() }
    private fun enqueue(block: () -> Unit) {
        try { writer.execute { runCatching(block).onFailure { writeFailures.incrementAndGet() } } }
        catch (_: java.util.concurrent.RejectedExecutionException) { dropped.incrementAndGet() }
    }

    actual fun event(subsystem: String, operation: String, severity: String, metrics: Map<String, Long>, code: String?, correlation: String?) {
        if (context == null) return
        if (recording.value == RecordingMode.Standard && (severity == "DEBUG" || severity == "TRACE") && !active.value) return
        val eventSession = session
        val id = sequence.incrementAndGet()
        val time = System.currentTimeMillis()
        val monotonic = SystemClock.elapsedRealtime()
        val threadId = Thread.currentThread().id
        // No free-form messages, thread names, paths, headers or request URLs are written.
        enqueue {
            val line = buildJsonObject {
                put("timestampMs", time); put("elapsedRealtimeMs", monotonic); put("sessionId", eventSession)
                put("eventId", id); put("threadId", threadId); put("pid", Process.myPid())
                put("subsystem", DiagnosticPrivacy.safeCode(subsystem)); put("operation", DiagnosticPrivacy.safeCode(operation))
                put("severity", DiagnosticPrivacy.safeCode(severity))
                code?.let { put("code", DiagnosticPrivacy.safeCode(it)) }
                correlation?.let { put("correlationId", DiagnosticPrivacy.safeCode(it)) }
                putJsonObject("metrics") { metrics.entries.take(32).forEach { (key, value) -> put(DiagnosticPrivacy.safeCode(key), value) } }
            }.toString()
            append(line)
        }
    }

    private fun append(line: String) = DiagnosticJournal(directory(), MAX_LOG_BYTES, LOG_COUNT).append(line)

    actual fun setMode(mode: RecordingMode) {
        recording.value = mode
        if (mode != RecordingMode.DeepProfiling) scheduler.execute { stopCpuTrace() }
        event("diagnostics", "mode-changed", code = mode.name)
    }
    actual fun startSession() {
        if (active.value) return
        session = UUID.randomUUID().toString()
        active.value = true
        event("diagnostics", "session-start")
        if (recording.value == RecordingMode.DeepProfiling) scheduler.execute { if (active.value && recording.value == RecordingMode.DeepProfiling) startCpuTrace() }
    }
    actual fun stopSession() {
        if (!active.value) return
        event("diagnostics", "session-stop")
        active.value = false
        scheduler.execute { stopCpuTrace() }
    }
    actual fun markIssue() { incident("manual-marker") }

    private fun incident(reason: String) {
        val capturedAt = SystemClock.elapsedRealtime()
        val capturedHeartbeatAge = capturedAt - lastHeartbeat.get()
        val capturedSession = session
        event("incidents", reason, "WARN", mapOf("mainHeartbeatAgeMs" to capturedHeartbeatAge))
        val main = Looper.getMainLooper().thread.stackTrace.take(80)
        val deep = recording.value == RecordingMode.DeepProfiling
        enqueue {
            val threads = if (deep) runCatching { Thread.getAllStackTraces().entries.take(64).map { it.key.id to it.value.take(40) } }.getOrDefault(emptyList()) else emptyList()
            val dir = directory()
            val target = File(dir, "incident-latest.txt")
            // Class/method/file/line only, not exception messages or arbitrary thread names.
            target.writeText("reason=$reason\nsession=$capturedSession\nelapsedRealtimeMs=$capturedAt\nmainHeartbeatAgeMs=$capturedHeartbeatAge\n" +
                main.joinToString("\n") { "${it.className}.${it.methodName}:${it.lineNumber}" } +
                threads.joinToString("\n") { (id, stack) -> "\nthreadId=$id\n" + stack.joinToString("\n") { "${it.className}.${it.methodName}:${it.lineNumber}" } })
            // Preserve the recent disk ring even if subsequent requests rotate it.
            for (i in 0 until LOG_COUNT) {
                val dst = File(dir, "incident-events-$i.jsonl")
                val src = File(dir, "events-$i.jsonl")
                if (src.isFile) src.copyTo(dst, overwrite = true) else dst.delete()
            }
        }
    }

    fun captureCrash(error: Throwable) {
        // Emergency, separate bounded file. Do not wait for the normal writer, which may have crashed.
        runCatching {
            val causes = generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }.take(8)
            File(directory(), "crash-latest.txt").writeText(buildString {
                appendLine("session=$session timestampMs=${System.currentTimeMillis()}")
                causes.forEach { e ->
                    appendLine(e.javaClass.name)
                    e.stackTrace.take(100).forEach { appendLine("${it.className}.${it.methodName}:${it.lineNumber}") }
                }
            }.take(64_000))
        }
    }

    private fun recordExits(app: Application) {
        if (Build.VERSION.SDK_INT < 30) return
        val am = app.getSystemService(ActivityManager::class.java)
        val entries = am.getHistoricalProcessExitReasons(app.packageName, 0, 16)
        File(directory(), "process-exits.json").writeText(buildJsonArray {
            entries.forEach { e -> add(buildJsonObject {
                put("timeMs", e.timestamp); put("reason", e.reason); put("status", e.status)
                put("importance", e.importance); put("pssKb", e.pss); put("rssKb", e.rss)
            }) }
        }.toString())
    }

    private var heapPressureReported = false

    private fun monitor(app: Application) {
        if (foreground.get() <= 0) { stallReported = false; return }
        val now = SystemClock.elapsedRealtime()
        val delay = now - lastHeartbeat.get()
        if (delay >= 3000 && !stallReported) { stallReported = true; incident("main-thread-stall") }
        else if (delay < 2000 && stallReported) { stallReported = false; event("incidents", "main-thread-recovered") }
        if (now - sampledAt < 5000) return
        val cpu = Process.getElapsedCpuTime()
        val runtime = Runtime.getRuntime()
        val heapUsed = runtime.totalMemory() - runtime.freeMemory()
        val heapMax = runtime.maxMemory()
        if (!heapPressureReported && heapUsed >= heapMax - heapMax / 10L) {
            heapPressureReported = true
            event("incidents", "heap-pressure", "WARN", mapOf("heapUsedBytes" to heapUsed, "heapMaxBytes" to heapMax))
        } else if (heapUsed < heapMax * 3L / 4L) heapPressureReported = false
        val n = frames.getAndSet(0)
        val elapsed = now - sampledAt
        val cpuDelta = cpu - cpuMs
        val metrics = mutableMapOf("heapUsedBytes" to runtime.totalMemory() - runtime.freeMemory(),
            "heapMaxBytes" to runtime.maxMemory(), "nativeHeapBytes" to Debug.getNativeHeapAllocatedSize(),
            "frames" to n, "jankyFrames" to jank.getAndSet(0), "frozenFrames" to frozen.getAndSet(0),
            "totalFrameNs" to totalFrameNs.getAndSet(0), "missedCallbacks" to missedFrameCallbacks.getAndSet(0),
            "mainHeartbeatAgeMs" to delay)
        metrics["touchDispatchEvents"] = touchCount.getAndSet(0)
        metrics["touchDispatchTotalNs"] = touchDispatchNs.getAndSet(0)
        metrics["touchQueueDelayTotalMs"] = touchQueueDelayMs.getAndSet(0)
        metrics["touchDispatchMaxNs"] = maxTouchDispatchNs.getAndSet(0)
        metrics["gpuFrames"] = gpuFrameCount.getAndSet(0)
        metrics["gpuTotalNs"] = frameGpuNs.getAndSet(0)
        if (sampledAt != 0L) { metrics["intervalMs"] = elapsed; metrics["processCpuMs"] = cpuDelta }
        cpuMs = cpu; sampledAt = now
        if (recording.value != RecordingMode.Standard || active.value) {
            metrics["pssKb"] = Debug.getPss()
            Debug.getRuntimeStat("art.gc.gc-count")?.toLongOrNull()?.let { metrics["gcCount"] = it }
            Debug.getRuntimeStat("art.gc.gc-time")?.toLongOrNull()?.let { metrics["gcTimeMs"] = it }
            Debug.getRuntimeStat("art.gc.bytes-allocated")?.toLongOrNull()?.let { metrics["allocatedBytes"] = it }
            if (Build.VERSION.SDK_INT >= 29) metrics["thermalStatus"] = app.getSystemService(PowerManager::class.java).currentThermalStatus.toLong()
        }
        sample.value = DiagnosticLiveSample(
            frames = n, jankyFrames = metrics.getValue("jankyFrames"), frozenFrames = metrics.getValue("frozenFrames"),
            averageFrameMs = if (n > 0) metrics.getValue("totalFrameNs").toDouble() / n / 1_000_000 else null,
            processCpuPercent = metrics["intervalMs"]?.takeIf { it > 0 }?.let { cpuDelta * 100.0 / it },
            heapMb = metrics.getValue("heapUsedBytes") / 1_048_576, pssMb = metrics["pssKb"]?.div(1024),
            heartbeatAgeMs = delay,
        )
        if (showOverlay.value) {
            val value = sample.value
            Handler(Looper.getMainLooper()).post {
                overlayViews.values.forEach { view ->
                    view.text = "Nuvio QA · ${value?.frames ?: 0} frames/sample\nJank ${value?.jankyFrames ?: 0}  Frozen ${value?.frozenFrames ?: 0}\nHeap ${value?.heapMb ?: 0} MB  PSS ${value?.pssMb ?: "-"} MB"
                }
            }
        }
        event("performance", "sample", metrics = metrics)
    }

    private fun deviceInfo(app: Application) = buildJsonObject {
        put("version", AppVersionConfig.VERSION_NAME); put("build", AppVersionConfig.VERSION_CODE); put("gitSha", AppVersionConfig.GIT_SHA)
        put("debuggable", (app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
        put("package", app.packageName); put("androidApi", Build.VERSION.SDK_INT); put("android", Build.VERSION.RELEASE)
        put("manufacturer", Build.MANUFACTURER); put("model", Build.MODEL); put("abis", Build.SUPPORTED_ABIS.joinToString())
        put("cpuCores", Runtime.getRuntime().availableProcessors())
        val ram = ActivityManager.MemoryInfo()
        app.getSystemService(ActivityManager::class.java).getMemoryInfo(ram)
        put("totalRamBytes", ram.totalMem); put("availableRamBytes", ram.availMem)
        put("availableStorageBytes", app.filesDir.usableSpace)
        put("lastWindowRefreshHz", refreshRate.toDouble())
        put("openGlEsVersion", app.getSystemService(ActivityManager::class.java).deviceConfigurationInfo.glEsVersion)
        runCatching {
            val battery = app.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (battery != null) {
                put("batteryLevel", battery.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1))
                put("batteryScale", battery.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1))
                put("batteryStatus", battery.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1))
            }
        }
        runCatching {
            val manager = app.getSystemService(android.net.ConnectivityManager::class.java)
            val caps = manager.getNetworkCapabilities(manager.activeNetwork)
            put("network", when {
                caps == null -> "none-or-unavailable"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                else -> "other"
            })
            put("networkValidated", caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
        }
        runCatching {
            putJsonArray("videoDecoderCapabilities") {
                android.media.MediaCodecList(android.media.MediaCodecList.ALL_CODECS).codecInfos
                    .filterNot { it.isEncoder }.take(128).forEach { codec ->
                        codec.supportedTypes.filter { it.startsWith("video/") }.forEach { mime ->
                            runCatching {
                                val video = codec.getCapabilitiesForType(mime).videoCapabilities ?: return@runCatching
                                add(buildJsonObject {
                                    put("name", codec.name); put("mime", mime)
                                    put("maxWidth", video.supportedWidths.upper); put("maxHeight", video.supportedHeights.upper)
                                    if (Build.VERSION.SDK_INT >= 29) put("hardwareAccelerated", codec.isHardwareAccelerated)
                                })
                            }
                        }
                    }
            }
        }
        val settings = com.nuvio.app.features.player.PlayerSettingsRepository.uiState.value
        putJsonObject("playbackConfiguration") {
            put("engine", settings.androidPlaybackEngine.name); put("resize", settings.resizeMode.name)
            put("autoFallback", settings.autoSwitchPlaybackEngineOnError); put("tunneling", settings.tunnelingEnabled)
            put("decoderPriority", settings.decoderPriority); put("customBuffers", settings.customPlaybackBuffersEnabled)
            put("vodDiskCache", settings.vodDiskCacheEnabled); put("minBufferSeconds", settings.playbackMinBufferSeconds)
            put("maxBufferSeconds", settings.playbackMaxBufferSeconds)
        }
        val cloud = com.nuvio.app.features.cloudstream.CloudStreamRepository.uiState.value
        put("cloudStreamRepositories", cloud.repositories.size)
        put("cloudStreamInstalledPlugins", cloud.plugins.count { it.isInstalled })
        put("cloudStreamRunnablePlugins", cloud.plugins.count { it.isRunnable })
        putJsonArray("extensionVersions") {
            cloud.plugins.filter { it.isInstalled }.take(256).forEach { plugin ->
                add(buildJsonObject {
                    put("pluginFingerprint", plugin.metadata.id.value.hashCode()); put("version", plugin.installedVersion ?: -1)
                    put("enabled", plugin.enabled); put("verified", plugin.verified)
                    put("runtime", plugin.compatibility.runtimeKind.name)
                })
            }
        }
        val downloads = com.nuvio.app.features.downloads.DownloadsRepository.uiState.value.items
        putJsonObject("downloadQueueCounts") {
            downloads.groupingBy { it.status.name }.eachCount().forEach { (status, count) -> put(status, count) }
        }
        put("screenWidthPx", app.resources.displayMetrics.widthPixels); put("screenHeightPx", app.resources.displayMetrics.heightPixels)
    }

    actual suspend fun runSelfChecks(): String = withContext(Dispatchers.IO) {
        val checks = linkedMapOf<String, String>()
        checks["privacy-counters"] = if (DiagnosticPrivacy.counters("token=123 count=5 https://secret/path") == mapOf("count" to 5L)) "PASS" else "FAIL"
        checks["private-storage"] = runCatching {
            val temp = File.createTempFile("selfcheck", ".tmp", directory())
            try { temp.writeText("test"); check(temp.readText() == "test") } finally { temp.delete() }
            "PASS"
        }.getOrDefault("FAIL")
        checks["journal-rotation"] = runCatching {
            val temp = File.createTempFile("journal-check", ".tmp", directory())
            check(temp.delete() && temp.mkdir())
            try {
                DiagnosticJournal(temp, 4, 2).apply { append("one"); append("two"); append("tri") }
                check(File(temp, "events-0.jsonl").readText() == "tri\n")
                check(File(temp, "events-1.jsonl").readText() == "two\n")
                check(temp.listFiles()?.size == 2)
            } finally { temp.deleteRecursively() }
            "PASS"
        }.getOrDefault("FAIL")
        checks["zip-roundtrip"] = runCatching {
            val temp = File.createTempFile("zip-check", ".zip", directory())
            try {
                ZipOutputStream(temp.outputStream()).use { stream ->
                    stream.putNextEntry(ZipEntry("check.txt")); stream.write("test".toByteArray()); stream.closeEntry()
                }
                java.util.zip.ZipFile(temp).use { archive ->
                    check(archive.getInputStream(archive.getEntry("check.txt")).bufferedReader().use { it.readText() } == "test")
                }
            } finally { temp.delete() }
            "PASS"
        }.getOrDefault("FAIL")
        checks["playback-ui-extension-network-device-tests"] = "SKIPPED"
        val report = buildJsonObject { checks.forEach { (k, v) -> put(k, v) } }
        runCatching { File(directory(), "self-checks.json").writeText(report.toString()) }
        checks.entries.joinToString("\n") { "${it.key}: ${it.value}" }
    }

    actual suspend fun exportAndShare(): Boolean {
        val app = context ?: return false
        val file = withContext(Dispatchers.IO) {
            runCatching {
                stopCpuTrace()
                writer.submit(Callable {
                    val dir = directory()
                    val outputDir = File(app.cacheDir, "diagnostic-exports").apply { mkdirs() }
                    val output = File(outputDir, "Nuvio-Diagnostics-1.70-372-${System.currentTimeMillis()}.zip")
                    try {
                        ZipOutputStream(output.outputStream().buffered()).use { zip ->
                            fun addText(name: String, contents: String) {
                                zip.putNextEntry(ZipEntry(name)); zip.write(contents.toByteArray()); zip.closeEntry()
                            }
                            val files = dir.listFiles().orEmpty().filter { it.isFile && (it.name.matches(Regex("(?:incident-)?events-[0-3]\\.jsonl")) || it.name in setOf("incident-latest.txt", "crash-latest.txt", "process-exits.json", "self-checks.json") || (it.name == "cpu-stack-samples.txt" && !tracing.get() && it.length() in 1L..(2L * 1024 * 1024))) }
                            val sections = linkedMapOf<String, StringBuilder>()
                            var invalidRecords = 0
                            files.filter { it.name.matches(Regex("events-[0-3]\\.jsonl")) }
                                .sortedByDescending { it.name }.forEach { log ->
                                    log.useLines { lines -> lines.forEach { record ->
                                        val subsystem = runCatching { Json.parseToJsonElement(record).jsonObject["subsystem"]?.jsonPrimitive?.content }.getOrNull()
                                        val name = when (subsystem) {
                                            "network" -> "network/requests.jsonl"
                                            "performance" -> "performance/samples.jsonl"
                                            "cloudstream" -> "extensions/events.jsonl"
                                            "media3", "vlc", "playback", "playback-quality", "subtitles" -> "playback/events.jsonl"
                                            "downloads", "local-metadata" -> "downloads/events.jsonl"
                                            "cache", "metadata" -> "metadata/events.jsonl"
                                            "database" -> "database/events.jsonl"
                                            "memory" -> "performance/memory.jsonl"
                                            "lifecycle", "navigation", "incidents", "diagnostics", "app-log" -> "logs/application.jsonl"
                                            else -> null
                                        }
                                        if (name == null) invalidRecords++ else sections.getOrPut(name) { StringBuilder() }.appendLine(record)
                                    } }
                                }
                            addText("summary.txt", "Nuvio ${AppVersionConfig.VERSION_NAME} (${AppVersionConfig.VERSION_CODE}) diagnostic export\n" +
                                "Session: $session\nMode: ${recording.value.name}\nDropped events: ${dropped.get()}\nWrite failures: ${writeFailures.get()}\nUnclassified/invalid records: $invalidRecords\n" +
                                "Raw ring records are retained with session IDs. Categorized files are derived views, not additional observations.\n")
                            addText("manifest.json", buildJsonObject {
                                put("schemaVersion", 1); put("sessionId", session); put("mode", recording.value.name)
                                put("droppedQueueEvents", dropped.get()); put("writeFailures", writeFailures.get())
                                put("exportTimeMs", System.currentTimeMillis())
                                putJsonArray("files") {
                                    files.forEach { add(JsonPrimitive(it.name)) }
                                    sections.keys.forEach { add(JsonPrimitive(it)) }
                                    listOf("manifest.json", "summary.txt", "device-info.json").forEach { add(JsonPrimitive(it)) }
                                }
                                put("invalidOrUnclassifiedRecords", invalidRecords)
                                putJsonArray("notCaptured") {
                                    listOf("incident-latest.txt", "crash-latest.txt", "process-exits.json", "self-checks.json").filter { name -> files.none { it.name == name } }.forEach { add(JsonPrimitive(it)) }
                                }
                                putJsonArray("unavailable") {
                                    listOf("system-wide logcat", "Perfetto system trace", "raw ANR/native tombstones", "device-wide FPS and GPU metrics where unsupported", "third-party private HTTP clients", "full end-to-end QA", "database tracing beyond download SQLite store", "native VLC decoder identity", "full subtitle rendering geometry", "per-title/filename diagnostic identity", "touch-to-render latency (dispatch measured separately)", "Compose recomposition counters", "system CPU/native sampling (bounded Java wall-clock stacks available)", "historical incident data already rotated").forEach { add(JsonPrimitive(it)) }
                                }
                                put("privacy", "Only structured counters, operation codes and stack frames; no HTTP URLs, headers or bodies.")
                            }.toString())
                            addText("device-info.json", deviceInfo(app).toString())
                            sections.forEach { (name, records) -> addText(name, records.toString()) }
                            files.forEach { f -> zip.putNextEntry(ZipEntry(f.name)); f.inputStream().use { it.copyTo(zip) }; zip.closeEntry() }
                        }
                    } catch (e: Throwable) { output.delete(); throw e }
                    outputDir.listFiles().orEmpty().filter { it.extension == "zip" }.sortedByDescending { it.lastModified() }.drop(3).forEach { it.delete() }
                    output
                }).get(30, TimeUnit.SECONDS)
            }.getOrNull()
        } ?: return false
        return withContext(Dispatchers.Main) {
            runCatching {
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                app.startActivity(Intent.createChooser(intent, "Export Nuvio diagnostics").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
        }
    }
}
