@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.Future
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

private const val CHUNK = 1024L * 1024L
private val rangePool = ThreadPoolExecutor(4, 4, 30L, TimeUnit.SECONDS,
    ArrayBlockingQueue<Runnable>(8), ThreadPoolExecutor.AbortPolicy()).apply { allowCoreThreadTimeOut(true) }

internal fun DataSource.Factory.withFusionParallelRanges(urls: Set<String>, initialValidators: Map<String, String> = emptyMap()): DataSource.Factory {
    if (urls.isEmpty()) return this
    val upstream = this
    val disabled = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    val validators = java.util.concurrent.ConcurrentHashMap<String, String>(initialValidators)
    return DataSource.Factory { FusionParallelDataSource(upstream, urls, disabled, validators) }
}

private class FusionParallelDataSource(
    private val factory: DataSource.Factory, private val urls: Set<String>, private val disabled: MutableSet<String>, private val validators: java.util.concurrent.ConcurrentHashMap<String, String>,
) : BaseDataSource(true) {
    private data class Part(val start: Long, val data: ByteArray, val total: Long,
        val etag: String, val headers: Map<String, List<String>>, val uri: Uri?)
    private var original: DataSpec? = null
    private var sequential: DataSource? = null
    private var opened = false
    private var position = 0L
    private var end = 0L
    private var total = 0L
    private var next = 0L
    private var validator = ""
    private var part: Part? = null
    private var headers: Map<String, List<String>> = emptyMap()
    private var resolvedUri: Uri? = null
    private val pending = linkedMapOf<Long, Future<Part>>()
    private fun Map<String, List<String>>.firstHeader(name: String) =
        entries.firstOrNull { it.key.equals(name, true) }?.value?.firstOrNull()

    private fun fetch(spec: DataSpec, offset: Long, size: Long, tag: String?): Part {
        val source = factory.createDataSource()
        try {
            val extra = spec.httpRequestHeaders.filterKeys {
                !it.equals("Range", true) && !it.equals("If-Range", true) && !it.equals("Accept-Encoding", true)
            } + mapOf("Accept-Encoding" to "identity") + (tag?.let { mapOf("If-Range" to it) } ?: emptyMap())
            val request = spec.subrange(offset, size).buildUpon().setHttpRequestHeaders(extra).build()
            source.open(request)
            val h = source.responseHeaders
            val etag = h.firstHeader("ETag") ?: throw IOException("No strong validator")
            if (!etag.startsWith('"') || !etag.endsWith('"') || etag.startsWith("W/")) throw IOException("Weak validator")
            if (tag != null && tag != etag) throw IOException("Representation changed")
            if (h.firstHeader("Content-Encoding")?.equals("identity", true) == false) throw IOException("Compressed range")
            val cr = h.firstHeader("Content-Range") ?: throw IOException("Range not honored")
            val match = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)", RegexOption.IGNORE_CASE).matchEntire(cr)
                ?: throw IOException("Invalid range")
            val first = match.groupValues[1].toLong()
            val last = match.groupValues[2].toLong()
            val full = match.groupValues[3].toLong()
            val absolute = spec.position + offset
            if (first != absolute || full <= first || last != minOf(full - 1, absolute + size - 1)) throw IOException("Mismatched range")
            val bytes = ByteArray((last - first + 1).toInt())
            var done = 0
            while (done < bytes.size) {
                if (Thread.currentThread().isInterrupted) throw IOException("Range cancelled")
                val n = source.read(bytes, done, bytes.size - done)
                if (n <= 0) throw EOFException("Short range")
                done += n
            }
            return Part(first, bytes, full, etag, h, source.uri)
        } finally { source.close() }
    }

    override fun open(dataSpec: DataSpec): Long {
        original = dataSpec
        transferInitializing(dataSpec)
        position = dataSpec.position
        val useRanges = dataSpec.uri.toString() in urls && dataSpec.uri.toString() !in disabled &&
            dataSpec.uri.scheme in setOf("http", "https") &&
            dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET &&
            dataSpec.httpBody == null &&
            (dataSpec.length == C.LENGTH_UNSET.toLong() || dataSpec.length >= CHUNK * 2)
        val length = if (useRanges) {
            val first = try { fetch(dataSpec, 0L, CHUNK / 4, validators[dataSpec.uri.toString()]) } catch (_: Exception) { null }
            if (first == null) { disabled.add(dataSpec.uri.toString()); openSequential(dataSpec) } else {
                part = first
                headers = first.headers
                resolvedUri = first.uri
                total = first.total
                validator = first.etag
                val previous = validators.putIfAbsent(dataSpec.uri.toString(), validator)
                if (previous != null && previous != validator) throw IOException("Representation changed")
                end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) total
                    else minOf(total, position + dataSpec.length)
                next = position + first.data.size
                schedule()
                end - position
            }
        } else openSequential(dataSpec)
        opened = true
        transferStarted(dataSpec)
        return length
    }

    private fun openSequential(spec: DataSpec, requireExactRange: Boolean = false): Long {
        val source = factory.createDataSource()
        val tag = validators[spec.uri.toString()]
        val request = if (tag == null) spec else spec.buildUpon().setHttpRequestHeaders(
            spec.httpRequestHeaders.filterKeys {
                !it.equals("If-Range", true) && !it.equals("Range", true) && !it.equals("Accept-Encoding", true)
            } + mapOf("If-Range" to tag, "Accept-Encoding" to "identity")
        ).build()
        try {
            val length = source.open(request)
            val response = source.responseHeaders
            if (tag != null && response.firstHeader("ETag") != tag) {
                throw IOException("Source changed; a fresh playback session is required")
            }
            if (requireExactRange) {
                val expected = "bytes ${spec.position}-${end - 1}/$total"
                if (!expected.equals(response.firstHeader("Content-Range"), ignoreCase = true) ||
                    response.firstHeader("Content-Encoding")?.equals("identity", true) == false ||
                    length != spec.length || source.uri != resolvedUri) {
                    throw IOException("Sequential recovery did not return the remaining byte range")
                }
            }
            headers = response
            resolvedUri = source.uri
            sequential = source
            return length
        } catch (failure: Exception) {
            runCatching { source.close() }
            throw failure
        }
    }

    private fun schedule() {
        val spec = original ?: return
        while (pending.size < 2 && next < end) {
            val start = next
            val count = minOf(CHUNK, end - start)
            val tag = validator
            val f = try { rangePool.submit(Callable { fetch(spec, start - spec.position, count, tag) }) }
                catch (_: java.util.concurrent.RejectedExecutionException) { return }
            pending[start] = f
            next += count
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        sequential?.let {
            val n = it.read(buffer, offset, length)
            if (n > 0) bytesTransferred(n)
            return n
        }
        if (position >= end) return C.RESULT_END_OF_INPUT
        var current = part
        if (current == null || position >= current.start + current.data.size) {
            val spec = checkNotNull(original)
            current = try {
                val result = pending.remove(position)?.get(50, TimeUnit.SECONDS)
                    ?: fetch(spec, position - spec.position, minOf(CHUNK, end - position), validator)
                if (result.start != position || result.total != total || result.etag != validator ||
                    result.uri != resolvedUri) throw IOException("Range representation changed")
                result
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                throw java.io.InterruptedIOException("Playback range read interrupted").apply { initCause(interrupted) }
            } catch (e: Exception) {
                pending.values.forEach { it.cancel(true) }
                pending.clear()
                disabled.add(spec.uri.toString())
                val remainder = spec.subrange(position - spec.position, end - position)
                try {
                    openSequential(remainder, requireExactRange = true)
                } catch (failure: IOException) {
                    failure.addSuppressed(e)
                    throw failure
                }
                part = null
                return read(buffer, offset, length)
            }
            part = current
            next = maxOf(next, position + current.data.size)
            schedule()
        }
        val selected = checkNotNull(current)
        val from = (position - selected.start).toInt()
        val count = minOf(length, selected.data.size - from, (end - position).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        selected.data.copyInto(buffer, offset, from, from + count)
        position += count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = resolvedUri
    override fun getResponseHeaders(): Map<String, List<String>> = headers
    override fun close() {
        pending.values.forEach { it.cancel(true) }
        pending.clear()
        try { sequential?.close() } finally {
            sequential = null; original = null; part = null; headers = emptyMap(); resolvedUri = null
            if (opened) { opened = false; transferEnded() }
        }
    }
}
