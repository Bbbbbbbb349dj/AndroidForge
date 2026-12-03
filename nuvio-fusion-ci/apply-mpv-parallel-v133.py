#!/usr/bin/env python3
"""Expose the same validated parallel source reader to libmpv via private loopback."""
from pathlib import Path
A=Path("composeApp/src/androidMain/kotlin/com/nuvio/app/features/player")
def edit(p,a,b):
    s=p.read_text()
    if s.count(a)!=1: raise SystemExit(f"{p}: anchor mismatch: {a[:100]}")
    p.write_text(s.replace(a,b))
def add(p,s):
    if p.exists(): raise SystemExit(f"Refusing overwrite {p}")
    p.write_text(s.lstrip("\n"))
p=A/"FusionParallelDataSource.kt"
edit(p,"internal fun DataSource.Factory.withFusionParallelRanges(urls: Set<String>): DataSource.Factory {","internal fun DataSource.Factory.withFusionParallelRanges(urls: Set<String>, initialValidators: Map<String, String> = emptyMap()): DataSource.Factory {")
edit(p,"val validators = java.util.concurrent.ConcurrentHashMap<String, String>()","val validators = java.util.concurrent.ConcurrentHashMap<String, String>(initialValidators)")
edit(p,"private val validators: MutableMap<String, String>,","private val validators: java.util.concurrent.ConcurrentHashMap<String, String>,")
add(A/"FusionMpvRangeProxy.kt",r'''
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A private, tokenized local byte-range endpoint for libmpv, backed by the same bounded parallel
 * reader as Media3. Never acts as a general URL proxy; a session can serve only one verified URL.
 * Invalid/unknown hosts and unauthenticated manifests stay on the original MPV path.
 */
internal class FusionMpvRangeProxy private constructor(
    private val upstreamUrl: String, private val total: Long,
    private val etag: String, private val contentType: String,
    private val factory: DataSource.Factory,
) {
    private val token = UUID.randomUUID().toString()
    private val server = ServerSocket(0, 6, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 1_000 }
    val playbackUrl = "http://127.0.0.1:${server.localPort}/$token/media"
    private val closed = AtomicBoolean(false)
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val workers = ThreadPoolExecutor(3, 3, 10L, TimeUnit.SECONDS,
        ArrayBlockingQueue<Runnable>(4), ThreadPoolExecutor.AbortPolicy())
    private val thread = Thread({
        try {
            while (!closed.get()) {
                val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
                clients.add(socket)
                try {
                    workers.execute {
                        try { serve(socket) } catch (_: Exception) { }
                        finally { clients.remove(socket); runCatching { socket.close() } }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    clients.remove(socket); socket.close()
                }
            }
        } catch (_: Exception) { } finally { close() }
    }, "fusion-mpv-range").apply { isDaemon = true }

    private fun serve(socket: Socket) {
        socket.soTimeout = 4_000
        val input = BufferedInputStream(socket.getInputStream())
        val out = socket.getOutputStream()
        fun line(): String {
            val bytes = java.io.ByteArrayOutputStream()
            while (bytes.size() < 4096) {
                val b = input.read()
                if (b < 0 || b == 10) return bytes.toString("US-ASCII").trimEnd('\r')
                bytes.write(b)
            }
            throw IOException("Oversized request")
        }
        val request = line().split(" ")
        if (request.size != 3 || request[0] !in setOf("GET", "HEAD") || request[1] != "/$token/media") return
        var range: String? = null
        var complete = false
        for (i in 0 until 32) {
            val h = line()
            if (h.isEmpty()) { complete = true; break }
            if (h.substringBefore(':').equals("Range", true)) {
                if (range != null) return
                range = h.substringAfter(':').trim()
            }
        }
        if (!complete) return
        val match = range?.let { Regex("bytes=([0-9]*)-([0-9]*)", RegexOption.IGNORE_CASE).matchEntire(it) }
        val start: Long
        val end: Long
        if (range == null) { start = 0; end = total - 1 }
        else if (match != null) {
            val a = match.groupValues[1]
            val b = match.groupValues[2]
            if (a.isEmpty()) {
                val suffix = b.toLongOrNull() ?: 0L
                start = if (suffix > 0) (total - suffix).coerceAtLeast(0) else total
                end = total - 1
            } else {
                start = a.toLongOrNull() ?: total
                end = if (b.isEmpty()) total - 1 else minOf(b.toLongOrNull() ?: -1L, total - 1)
            }
        } else {
            out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$total\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        if (start < 0 || start >= total || end < start) {
            out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$total\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        val size = end - start + 1
        val status = if (range == null) "200 OK" else "206 Partial Content"
        val contentRange = if (range == null) "" else "Content-Range: bytes $start-$end/$total\r\n"
        val response = "HTTP/1.1 $status\r\nContent-Type: $contentType\r\nAccept-Ranges: bytes\r\n" +
            "Content-Length: $size\r\n$contentRange" + "ETag: $etag\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        if (request[0] == "HEAD") { out.write(response.toByteArray()); out.flush(); return }
        val source = factory.createDataSource()
        try {
            val spec = DataSpec.Builder().setUri(Uri.parse(upstreamUrl)).setPosition(start).setLength(size).build()
            val length = source.open(spec)
            val actualTag = source.responseHeaders.entries.firstOrNull { it.key.equals("ETag", true) }?.value?.firstOrNull()
            if (actualTag != etag || length != size) throw IOException("Upstream representation changed")
            out.write(response.toByteArray())
            val buffer = ByteArray(64 * 1024)
            var remaining = size
            while (remaining > 0 && !closed.get()) {
                val n = source.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (n <= 0) throw IOException("Short upstream response")
                out.write(buffer, 0, n)
                remaining -= n
            }
            out.flush()
        } finally { source.close() }
    }
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { server.close() }
        clients.forEach { runCatching { it.close() } }
        workers.shutdownNow()
    }

    companion object {
        // Strict TLS. Do not override hostname verification or re-send sensitive headers to a different origin.
        private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .connectTimeout(4, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false).build()

        suspend fun tryStart(url: String, headers: Map<String, String>): FusionMpvRangeProxy? = withContext(Dispatchers.IO) {
            val uri = Uri.parse(url)
            if (uri.scheme !in setOf("http", "https") || uri.host in setOf("localhost", "127.0.0.1", "::1")) return@withContext null
            val path = uri.path.orEmpty().lowercase()
            if (listOf(".mp4", ".mkv", ".webm", ".mov", ".avi", ".m4v", ".m2ts").none { path.endsWith(it) }) return@withContext null
            val filtered = headers.filterKeys { k ->
                listOf("Range", "If-Range", "Accept-Encoding", "Host", "Connection", "Content-Length", "Transfer-Encoding").none { it.equals(k, true) }
            }
            try {
                val builder = Request.Builder().url(url).header("Accept-Encoding", "identity").header("Range", "bytes=0-0")
                filtered.forEach { (name, value) -> builder.header(name, value) }
                client.newCall(builder.build()).execute().use { response ->
                    if (response.code != 206) return@withContext null
                    val tag = response.header("ETag")?.takeIf { it.startsWith('"') && it.endsWith('"') && !it.startsWith("W/") } ?: return@withContext null
                    if (tag.any { it.code < 32 || it.code == 127 }) return@withContext null
                    if (response.header("Content-Encoding")?.equals("identity", true) == false) return@withContext null
                    val match = Regex("bytes 0-0/([0-9]+)", RegexOption.IGNORE_CASE).matchEntire(response.header("Content-Range").orEmpty())
                        ?: return@withContext null
                    val total = match.groupValues[1].toLongOrNull()?.takeIf { it >= 2 * 1024 * 1024 } ?: return@withContext null
                    val type = response.header("Content-Type")?.substringBefore(';')?.trim()?.takeIf {
                        it.startsWith("video/") || it == "application/octet-stream"
                    } ?: return@withContext null
                    if (type.any { it.code < 32 || it.code == 127 }) return@withContext null
                    if (response.body?.byteStream()?.read() == null) return@withContext null
                    val base = OkHttpDataSource.Factory(client).setDefaultRequestProperties(filtered)
                    val factory = base.withFusionParallelRanges(setOf(url), mapOf(url to tag))
                    FusionMpvRangeProxy(url, total, tag, type, factory).also { it.thread.start() }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        }
    }
}
''')
p=A/"PlayerEngine.android.kt"
edit(p,"""            LibmpvPlayerSurface(
                sourceUrl = sourceUrl,
                animeContent = animeContent,""","""            LibmpvPlayerSurface(
                sourceUrl = sourceUrl,
                progressiveRangeEligible = !liveStream && !useYoutubeChunkedPlayback &&
                    sourceAudioUrl.isNullOrBlank() && sourceResponseHeaders.isEmpty() &&
                    externalSubtitles.isEmpty() && PlaybackDrmRegistry.forUrl(sourceUrl) == null &&
                    isProgressivePlaybackSource(sourceUrl, sourceResponseHeaders, streamType),
                animeContent = animeContent,""")
edit(p,"""private fun LibmpvPlayerSurface(
    sourceUrl: String,
    animeContent: Boolean,""","""private fun LibmpvPlayerSurface(
    sourceUrl: String,
    progressiveRangeEligible: Boolean,
    animeContent: Boolean,""")
edit(p,"""        view.loadSource(
            sourceUrl = sourceUrl,
            sourceAudioUrl = sourceAudioUrl,
            requestHeaders = sanitizedSourceHeaders,
            externalSubtitles = externalSubtitles,
            playWhenReady = latestPlayWhenReady.value,
        )
    }

    LaunchedEffect(playerViewRef, playWhenReady)""","""        var proxy: FusionMpvRangeProxy? = null
        try {
            if (progressiveRangeEligible) proxy = FusionMpvRangeProxy.tryStart(sourceUrl, sanitizedSourceHeaders)
            view.loadSource(
                sourceUrl = proxy?.playbackUrl ?: sourceUrl,
                sourceAudioUrl = sourceAudioUrl,
                requestHeaders = if (proxy == null) sanitizedSourceHeaders else emptyMap(),
                externalSubtitles = externalSubtitles,
                playWhenReady = latestPlayWhenReady.value,
            )
            if (proxy != null) kotlinx.coroutines.awaitCancellation()
        } finally {
            proxy?.close()
        }
    }

    LaunchedEffect(playerViewRef, playWhenReady)""")
print("Fusion MPV parallel range proxy applied")
