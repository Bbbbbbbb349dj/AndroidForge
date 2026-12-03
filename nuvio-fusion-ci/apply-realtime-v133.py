#!/usr/bin/env python3
"""Benchmarked on-device HLS transcoding for unprotected local video files."""
from pathlib import Path
C=Path("composeApp/src/commonMain/kotlin/com/nuvio/app/features/player")
A=Path("composeApp/src/androidMain/kotlin/com/nuvio/app/features/player")
I=Path("composeApp/src/iosMain/kotlin/com/nuvio/app/features/player")
def edit(p,a,b,n=1):
    s=p.read_text()
    if s.count(a)!=n: raise SystemExit(f"{p}: expected {n} anchor, found {s.count(a)}: {a[:120]}")
    p.write_text(s.replace(a,b))
def add(p,s):
    if p.exists(): raise SystemExit(f"Refusing overwrite {p}")
    p.write_text(s.lstrip("\n"))

add(C/"FusionRealtime.kt",'''
package com.nuvio.app.features.player

internal expect suspend fun startRealtimeLocalRecovery(source: String, resumeMs: Long): String?
internal expect fun releaseRealtimeLocalRecovery(url: String)
''')
add(I/"FusionRealtime.ios.kt",'''
package com.nuvio.app.features.player
internal actual suspend fun startRealtimeLocalRecovery(source: String, resumeMs: Long): String? = null
internal actual fun releaseRealtimeLocalRecovery(url: String) = Unit
''')
add(A/"FusionRealtime.android.kt",r'''
package com.nuvio.app.features.player

import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.nuvio.app.features.streams.SmartStreamDeviceContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private val realtimeMutex = Mutex()
private const val REAL_MIB = 1024L * 1024L
private const val REAL_LIMIT = 1536L * REAL_MIB
private const val FORMATS = "matroska,webm,mov,mp4,m4a,3gp,3g2,mj2,avi,mpegts,mpeg,flv,asf"

/**
 * A native FFmpeg executable produces two-second HLS segments while a loopback-only
 * HTTP endpoint serves already finalized segments. No upload, cloud or companion.
 * Only a verified unencrypted SDR file with one video and at most one audio track
 * is eligible. Mid-file recovery is left to the offline path (no timeline falsification).
 */
internal actual suspend fun startRealtimeLocalRecovery(source: String, resumeMs: Long): String? = withContext(Dispatchers.IO) {
    realtimeMutex.withLock {
        if (resumeMs > 2_000L || Build.VERSION.SDK_INT < 26) return@withLock null
        val context = SmartStreamDeviceContext.context?.applicationContext ?: return@withLock null
        val uri = Uri.parse(source)
        if (uri.scheme != "file") return@withLock null
        val input = uri.path?.let(::File)?.takeIf { it.isFile && it.canRead() } ?: return@withLock null
        val native = File(context.applicationInfo.nativeLibraryDir)
        val ffmpeg = File(native, "libfusion_ffmpeg.so")
        val ffprobe = File(native, "libfusion_ffprobe.so")
        if (!ffmpeg.canExecute() || !ffprobe.canExecute()) return@withLock null
        val power = context.getSystemService(PowerManager::class.java)
        if (Build.VERSION.SDK_INT >= 29 && (power?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE) return@withLock null
        val root = File(context.cacheDir, "fusion_realtime").apply { mkdirs() }
        if (root.usableSpace < REAL_LIMIT + 512 * REAL_MIB) return@withLock null
        // Keep one active conversion; delete abandoned private cache entries on next use.
        if (FusionRealtimeSessions.sessions.isNotEmpty()) return@withLock null
        root.listFiles().orEmpty().forEach { it.deleteRecursively() }
        val work = File(root, UUID.randomUUID().toString()).apply { if (!mkdir()) return@withLock null }
        val probe = File(work, "probe.json")
        val log = File(work, "native.log")
        var session: RealtimeSession? = null
        var retained = false
        try {
            val probeArgs = listOf(ffprobe.absolutePath, "-v", "error", "-protocol_whitelist", "file",
                "-format_whitelist", FORMATS, "-show_streams", "-show_format", "-of", "json", input.absolutePath)
            if (!boundedProcess(probeArgs, probe, log, 30_000, 2 * REAL_MIB)) return@withLock null
            val info = JSONObject(probe.readText())
            val duration = info.optJSONObject("format")?.optString("duration")?.toDoubleOrNull() ?: return@withLock null
            // Reserve space for the full event playlist and all seekable converted segments.
            if (!duration.isFinite() || duration < 6.0 || duration > 9_000.0) return@withLock null
            val streams = info.getJSONArray("streams")
            val tracks = (0 until streams.length()).map { streams.getJSONObject(it) }
            val video = tracks.singleOrNull { it.optString("codec_type") == "video" } ?: return@withLock null
            if (tracks.any { it.optString("codec_type") !in setOf("video", "audio") } ||
                tracks.count { it.optString("codec_type") == "audio" } > 1) return@withLock null
            if (video.optString("color_transfer") in setOf("smpte2084", "arib-std-b67") ||
                video.optJSONArray("side_data_list")?.toString()?.contains("DOVI", true) == true ||
                tracks.any { it.optString("codec_tag_string") in setOf("dvh1", "dvhe", "encv", "enca") }) return@withLock null

            fun encode(height: Int): List<String> {
                val width = if (height == 1080) 1920 else 1280
                val bitrate = minOf(if (height == 1080) 3000 else 1800,
                    ((REAL_LIMIT.toDouble() * 8 / duration / 1000) * .72).toInt()).coerceAtLeast(500)
                return listOf("-map", "0:v:0", "-map", "0:a:0?", "-map_metadata", "-1", "-map_chapters", "-1",
                    "-vf", "scale=w='min($width,iw)':h='min($height,ih)':force_original_aspect_ratio=decrease:force_divisible_by=2",
                    "-c:v", "libx264", "-preset", "ultrafast", "-threads", "3",
                    "-pix_fmt", "yuv420p", "-crf", "23", "-maxrate", "${bitrate}k", "-bufsize", "${bitrate * 2}k",
                    "-force_key_frames", "expr:gte(t,n_forced*2)", "-sc_threshold", "0",
                    "-c:a", "aac", "-ac", "2", "-b:a", "160k")
            }
            val base = listOf(ffmpeg.absolutePath, "-nostdin", "-v", "error", "-protocol_whitelist", "file",
                "-format_whitelist", FORMATS, "-threads", "3")
            // Measure the real encoder path; choose 1080p if sustainable, else 720p.
            var chosenHeight = 0
            for (height in listOf(1080, 720)) {
                val start = SystemClock.elapsedRealtime()
                val success = boundedProcess(base + listOf("-i", input.absolutePath, "-t", "6") +
                    encode(height) + listOf("-f", "null", "-"), File(work, "bench.out"), log, 9_000, REAL_MIB)
                if (success && SystemClock.elapsedRealtime() - start <= 4_800) {
                    chosenHeight = height
                    break
                }
            }
            if (chosenHeight == 0) return@withLock null
            if (Build.VERSION.SDK_INT >= 29 && (power?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE) return@withLock null
            val args = base + listOf("-readrate", "1.5", "-i", input.absolutePath) +
                encode(chosenHeight) + listOf("-f", "hls", "-hls_time", "2", "-hls_playlist_type", "event",
                    "-hls_flags", "independent_segments+temp_file",
                    "-hls_segment_filename", File(work, "segment-%08d.ts").absolutePath,
                    "-y", File(work, "index.m3u8").absolutePath)
            val process = ProcessBuilder(args).redirectOutput(File(work, "stdout.log")).redirectError(log).start()
            val made = try { RealtimeSession(work, process, power) } catch (e: Exception) {
                process.destroyForcibly()
                throw e
            }
            session = made
            made.start()
            val deadline = SystemClock.elapsedRealtime() + 20_000L
            while (SystemClock.elapsedRealtime() < deadline) {
                currentCoroutineContext().ensureActive()
                val index = File(work, "index.m3u8")
                // At least two complete segments before we hand off to the player.
                if (index.isFile && index.readText().lineSequence().count { it.startsWith("#EXTINF:") } >= 2 &&
                    !made.closed.get()) {
                    FusionRealtimeSessions.sessions[made.url] = made
                    retained = true
                    return@withLock made.url
                }
                if (!process.isAlive || made.closed.get()) break
                delay(150)
            }
            null
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
        finally {
            if (!retained) {
                session?.close()
                work.deleteRecursively()
            }
        }
    }
}

private suspend fun boundedProcess(args: List<String>, out: File, err: File, maxMs: Long, maxBytes: Long): Boolean {
    val p = ProcessBuilder(args).redirectOutput(out).redirectError(err).start()
    val start = SystemClock.elapsedRealtime()
    try {
        while (!p.waitFor(100, TimeUnit.MILLISECONDS)) {
            currentCoroutineContext().ensureActive()
            if (SystemClock.elapsedRealtime() - start > maxMs || out.length() > maxBytes || err.length() > 2 * REAL_MIB) return false
            delay(10)
        }
        return p.exitValue() == 0 && out.length() <= maxBytes && err.length() <= 2 * REAL_MIB
    } finally {
        if (p.isAlive) { p.destroyForcibly(); p.waitFor(1, TimeUnit.SECONDS) }
    }
}

private object FusionRealtimeSessions {
    val sessions = ConcurrentHashMap<String, RealtimeSession>()
}

internal actual fun releaseRealtimeLocalRecovery(url: String) {
    val session = FusionRealtimeSessions.sessions.remove(url) ?: return
    // Never perform process shutdown or directory deletion on the Compose main thread.
    Thread({ session.close() }, "fusion-realtime-release").apply { isDaemon = true; start() }
}

private class RealtimeSession(
    private val dir: File, private val process: Process, private val power: PowerManager?,
) {
    private val token = UUID.randomUUID().toString()
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 1000 }
    val url = "http://127.0.0.1:${server.localPort}/$token/index.m3u8"
    val closed = AtomicBoolean(false)
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val pool = ThreadPoolExecutor(3, 3, 10, TimeUnit.SECONDS,
        ArrayBlockingQueue<Runnable>(4), ThreadPoolExecutor.AbortPolicy())
    @Volatile private var lastRequest = SystemClock.elapsedRealtime()
    private val started = SystemClock.elapsedRealtime()

    fun start() {
        Thread({
            try {
                while (!closed.get()) {
                    val now = SystemClock.elapsedRealtime()
                    val thermal = Build.VERSION.SDK_INT >= 29 &&
                        (power?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE
                    val diskLimit = dir.listFiles().orEmpty().sumOf { it.length() } > REAL_LIMIT ||
                        dir.usableSpace < 256 * REAL_MIB
                    val failed = !process.isAlive && process.exitValue() != 0
                    if (thermal || diskLimit || failed || now - lastRequest > 300_000L || now - started > 10_800_000L) break
                    val socket = try { server.accept() } catch (_: java.net.SocketTimeoutException) { continue }
                    clients.add(socket)
                    try {
                        pool.execute {
                            try { serve(socket) } catch (_: Exception) { }
                            finally { clients.remove(socket); runCatching { socket.close() } }
                        }
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                        clients.remove(socket); socket.close()
                    }
                }
            } catch (_: Exception) { }
            finally { close() }
        }, "fusion-realtime-server").apply { isDaemon = true; start() }
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = 4_000
        val input = BufferedInputStream(socket.getInputStream())
        fun line(): String {
            val bytes = java.io.ByteArrayOutputStream()
            while (bytes.size() < 4096) {
                val b = input.read()
                if (b == -1 || b == 10) return bytes.toString("US-ASCII").trimEnd('\r')
                bytes.write(b)
            }
            throw java.io.IOException("Oversized HTTP line")
        }
        val first = line().split(" ")
        if (first.size != 3 || first[0] !in setOf("GET", "HEAD")) return
        var headersEnded = false
        for (i in 0 until 32) { if (line().isEmpty()) { headersEnded = true; break } }
        if (!headersEnded) return
        val prefix = "/$token/"
        val path = first[1]
        if (!path.startsWith(prefix)) return
        val name = path.removePrefix(prefix)
        if (name != "index.m3u8" && !Regex("segment-[0-9]{8}\\.ts").matches(name)) return
        lastRequest = SystemClock.elapsedRealtime()
        val file = File(dir, name)
        val out = socket.getOutputStream()
        if (!file.isFile) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        if (name == "index.m3u8") {
            val data = file.readBytes()
            if (data.size > 1024 * 1024) return
            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nCache-Control: no-store\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n".toByteArray())
            if (first[0] == "GET") out.write(data)
        } else {
            val size = file.length()
            out.write("HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\nContent-Length: $size\r\nConnection: close\r\n\r\n".toByteArray())
            if (first[0] == "GET") file.inputStream().use { it.copyTo(out) }
        }
        out.flush()
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        FusionRealtimeSessions.sessions.remove(url, this)
        runCatching { server.close() }
        clients.forEach { runCatching { it.close() } }
        pool.shutdownNow()
        if (process.isAlive) { process.destroyForcibly(); runCatching { process.waitFor(2, TimeUnit.SECONDS) } }
        dir.deleteRecursively()
    }
}
''')
# The active source owns the local process; release on back, source switch or screen disposal.
p=C/"PlayerScreenRuntimeUi.kt"
edit(p,"    LaunchedEffect(activeSourceUrl, activeSourceAudioUrl, activeSourceHeaders, activeTorrentInfoHash) {","""    DisposableEffect(activeSourceUrl) {
        val ownedUrl = activeSourceUrl
        onDispose { releaseRealtimeLocalRecovery(ownedUrl) }
    }
    LaunchedEffect(activeSourceUrl, activeSourceAudioUrl, activeSourceHeaders, activeTorrentInfoHash) {""")
edit(p,"""                                val replacement = remuxed ?: convertLocalMediaForRecovery(failedSource)
                                if (replacement == null && activeSourceUrl == failedSource && active.value) errorMessage = message
                                if (replacement != null && activeSourceUrl == failedSource && active.value) {""","""                                val realtime = if (remuxed == null) {
                                    errorMessage = "Measuring on-device transcoding performance…"
                                    startRealtimeLocalRecovery(failedSource, resumePosition)
                                } else null
                                if (activeSourceUrl != failedSource || !active.value) {
                                    realtime?.let(::releaseRealtimeLocalRecovery)
                                    return@launch
                                }
                                if (realtime == null && remuxed == null) errorMessage = "Real-time conversion unavailable; trying offline compatibility recovery."
                                val replacement = remuxed ?: realtime ?: convertLocalMediaForRecovery(failedSource)
                                if (replacement == null && activeSourceUrl == failedSource && active.value) errorMessage = message
                                if (replacement != null && activeSourceUrl == failedSource && active.value) {
                                    if (realtime != null) {
                                        activeStreamType = "hls"
                                        activeSourceHeaders = emptyMap()
                                        activeSourceResponseHeaders = emptyMap()
                                    }""")
# Track position on the original timeline because conversion begins from zero.
edit(p,"                                    activeInitialPositionMs = resumePosition","                                    activeInitialPositionMs = if (realtime != null) 0L else resumePosition")
print("Fusion realtime conversion overlay applied")
