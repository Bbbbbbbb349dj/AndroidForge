package com.nuvio.app.core.network

import android.os.SystemClock
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import java.io.IOException
import java.io.InterruptedIOException
import java.security.MessageDigest
import java.util.LinkedHashMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Shared bounded in-memory context cache. URL/query and every effective header isolate credentials. */
internal class ContextResponseCacheInterceptor : Interceptor {
    private data class Cached(val finalUrl: okhttp3.HttpUrl, val code: Int, val message: String, val protocol: Protocol, val headers: Headers,
        val bytes: ByteArray, val mime: String?, val expires: Long)
    private val cache = LinkedHashMap<String, Cached>(32, .75f, true)
    private data class Flight(val value: CompletableFuture<Cached?>, val owner: Long?)
    private val pending = ConcurrentHashMap<String, Flight>()
    private var size = 0L
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val context = request.tag(MediaRequestContext::class.java)
        val playlistPath = request.url.encodedPath.let { it.endsWith(".m3u8", true) || it.endsWith(".mpd", true) }
        if (request.method != "GET" || request.header("Range") != null || (!playlistPath && context?.priority in setOf(MediaPriority.MEDIA, MediaPriority.PREFETCH, MediaPriority.INITIALIZATION))) {
            if (request.method !in setOf("GET", "HEAD")) synchronized(cache) { cache.clear(); size = 0 }
            return chain.proceed(request)
        }
        if (request.cacheControl.noStore || request.cacheControl.noCache || pending.size >= 128) return chain.proceed(request)
        val heapPressure = Runtime.getRuntime().let { (it.totalMemory() - it.freeMemory()) >= it.maxMemory() * 3 / 4 }
        if (heapPressure) {
            synchronized(cache) { cache.clear(); size = 0 }
            // Keep single-flight while under pressure, but do not retain additional response bytes.
        }
        val key = identity(request)
        synchronized(cache) {
            cache[key]?.let {
                if (it.expires > SystemClock.elapsedRealtime()) return response(request, it)
                cache.remove(key); size -= it.bytes.size
            }
        }
        val own = CompletableFuture<Cached?>()
        val flight = Flight(own, context?.owner)
        val existing = pending.putIfAbsent(key, flight)
        if (existing != null) {
            if (context != null && context.priority.ordinal <= MediaPriority.INITIALIZATION.ordinal) existing.owner?.let(MediaRequestScheduler::demand)
            val current = existing.value
            while (!current.isDone) {
                if (chain.call().isCanceled()) throw InterruptedIOException("Shared request consumer cancelled")
                try { current.get(100, TimeUnit.MILLISECONDS) }
                catch (_: java.util.concurrent.TimeoutException) { continue }
                catch (_: java.util.concurrent.ExecutionException) { break }
                catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException("Shared request interrupted") }
            }
            val value = try { current.getNow(null) } catch (_: Exception) { null }
            if (value != null) return response(request, value)
            // The original consumer can cancel without permanently poisoning another consumer.
            return chain.proceed(request)
        }
        try {
            val result = chain.proceed(request)
            val body = result.body
            val mime = body?.contentType()?.toString()
            val text = mime?.let { it.contains("json", true) || it.contains("text", true) || it.contains("mpegurl", true) || it.contains("xml", true) } == true
            if (!result.isSuccessful || body == null || !text || result.cacheControl.noStore || result.header("Vary") == "*" || result.header("Set-Cookie") != null ||
                result.request.header("Cookie") != request.header("Cookie") || result.request.header("Authorization") != request.header("Authorization")) {
                own.complete(null); return result
            }
            val bytes = result.peekBody(MAX_OBJECT + 1L).bytes()
            if (bytes.size > MAX_OBJECT) { own.complete(null); return result }
            val path = request.url.encodedPath.lowercase()
            val playlist = mime?.contains("mpegurl", true) == true || path.endsWith(".m3u8")
            val ttl = if (playlist) {
                val content = bytes.toString(Charsets.UTF_8)
                when {
                    !content.trimStart().startsWith("#EXTM3U") -> 0L
                    content.contains("#EXT-X-ENDLIST") || content.contains("#EXT-X-STREAM-INF") -> 60_000L
                    else -> Regex("#EXT-X-TARGETDURATION:(\\d+)").find(content)?.groupValues?.get(1)?.toLongOrNull()?.times(500L)?.coerceIn(500L, 5_000L) ?: 1_000L
                }
            } else when {
                path.contains("/stream/") -> 5_000L
                path.contains("/subtitles/") || path.endsWith(".srt") || path.endsWith(".ass") || path.endsWith(".vtt") -> 15 * 60_000L
                path.contains("manifest") -> 5 * 60_000L
                else -> 60_000L
            }
            val serverMax = result.cacheControl.maxAgeSeconds.takeIf { it >= 0 }?.times(1000L)
            val age = result.header("Age")?.toLongOrNull()?.times(1000L) ?: 0L
            val lifetime = if (result.cacheControl.noCache) 0L else minOf(ttl, serverMax?.minus(age)?.coerceAtLeast(0) ?: ttl)
            val value = Cached(result.request.url, result.code, result.message, result.protocol, result.headers, bytes, mime, SystemClock.elapsedRealtime() + lifetime)
            if (lifetime > 0 && !heapPressure) synchronized(cache) {
                cache.put(key, value)?.let { size -= it.bytes.size }
                size += bytes.size
                while (size > MAX_TOTAL || cache.size > 128) {
                    val first = cache.entries.iterator(); val entry = first.next(); size -= entry.value.bytes.size; first.remove()
                }
            }
            own.complete(value)
            result.close()
            return response(request, value)
        } catch (error: Exception) { own.completeExceptionally(error); throw error }
        finally { pending.remove(key, flight) }
    }
    private fun response(request: Request, value: Cached): Response = Response.Builder()
        .request(request.newBuilder().url(value.finalUrl).build()).protocol(value.protocol).code(value.code).message(value.message).headers(value.headers)
        .body(value.bytes.toResponseBody(value.mime?.toMediaTypeOrNull())).build()
    private fun identity(request: Request): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun field(text: String) { val bytes = text.toByteArray(); digest.update("${bytes.size}:".toByteArray()); digest.update(bytes) }
        field(request.url.toString())
        request.headers.names().sortedBy { it.lowercase() }.forEach { name -> field(name.lowercase()); request.headers.values(name).forEach(::field) }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    private companion object { const val MAX_OBJECT = 1024 * 1024; const val MAX_TOTAL = 16L * 1024 * 1024 }
}
