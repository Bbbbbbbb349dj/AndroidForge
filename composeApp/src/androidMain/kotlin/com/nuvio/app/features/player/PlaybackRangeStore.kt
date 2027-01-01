@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import com.nuvio.app.core.auth.findCause
import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.nuvio.app.core.network.MediaPriority
import com.nuvio.app.core.network.MediaRequestScheduler
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

// Bound seek waste and prefetch bandwidth without buffering the window in RAM.
internal const val VOD_WINDOW_BYTES = 2L * 1024 * 1024
internal data class PlaybackResourceVersion(val finalUri: Uri, val etag: String, val length: Long, val mime: String?) {
    val identity: String get() = "$finalUri\n$etag\n$length"
}

/** Sparse files contain only received bytes. The index is published only after bytes are forced. */
internal class PlaybackRangeStore private constructor(val directory: File, @Volatile private var limit: Long) {
    internal class Entry(val data: File, val metadata: File, val length: Long) {
        val intervals = java.util.TreeMap<Long, Long>() // half-open, non-overlapping ranges
        var users = 0
        private var handle: RandomAccessFile? = null
        private var dirty=false
        private var lastTouch=0L
        private fun file():RandomAccessFile = handle?.takeIf {it.channel.isOpen}
            ?: RandomAccessFile(data,"rw").also {handle=it}
        @Synchronized fun closeHandle() {
            val active=handle
            handle=null
            try { active?.close() } catch (_:IOException) { PlaybackTransferStats.event("cache_close_failed") }
        }
        init {
            try {
                if (data.exists() && metadata.exists()) {
                    val json = JSONObject(metadata.readText())
                    if (json.getLong("length") == length) {
                        val ranges = json.getJSONArray("ranges")
                        for (i in 0 until ranges.length()) {
                            val pair = ranges.getJSONArray(i)
                            val start = pair.getLong(0); val end = pair.getLong(1)
                            if (start >= 0 && end > start && end <= length && end <= data.length()) intervals[start] = end
                        }
                    }
                }
            } catch (_: Exception) { intervals.clear() } // Corrupt indexes are misses, never trusted media.
        }
        @Synchronized fun read(position: Long, buffer: ByteArray, offset: Int, wanted: Int): Int {
            val interval = intervals.floorEntry(position) ?: return 0
            if (interval.value <= position) return 0
            val count = minOf(wanted.toLong(), interval.value - position).toInt()
            try { file().let { it.seek(position); it.readFully(buffer, offset, count) } }
            catch (_: IOException) { intervals.remove(interval.key); PlaybackTransferStats.event("cache_span_invalidated"); return 0 }
            val now=System.currentTimeMillis()
            if(now-lastTouch>=30000L) { metadata.setLastModified(now); lastTouch=now }
            PlaybackTransferStats.cacheHits.incrementAndGet()
            PlaybackTransferStats.cacheBytes.addAndGet(count.toLong())
            return count
        }
        @Synchronized fun write(position: Long, buffer: ByteArray, offset: Int, count: Int) {
            if (count <= 0 || position < 0 || position > length - count) throw IOException("Out-of-resource cache write")
            file().let { it.seek(position); it.write(buffer, offset, count) }
            dirty=true
            var start = position
            var end = position + count
            intervals.floorEntry(start)?.takeIf { it.value >= start }?.let { start = it.key; end = maxOf(end, it.value); intervals.remove(it.key) }
            var next = intervals.ceilingEntry(start)
            while (next != null && next.key <= end) {
                end = maxOf(end, next.value); intervals.remove(next.key); next = intervals.ceilingEntry(start)
            }
            intervals[start] = end
        }
        @Synchronized fun contains(position: Long, end: Long): Boolean = intervals.floorEntry(position)?.value?.let { it >= end } == true
        @Synchronized fun missingAfter(position: Long, maximum: Long): Pair<Long, Long> {
            val start = intervals.floorEntry(position)?.takeIf { it.value > position }?.value ?: position
            val stop = minOf(maximum, start + VOD_WINDOW_BYTES, intervals.ceilingKey(start) ?: maximum)
            return start to stop
        }
        @Synchronized fun storedBytes(): Long = intervals.entries.sumOf { it.value - it.key }
        @Synchronized fun persist() {
            if (!dirty || !data.exists()) return
            file().channel.force(false)
            val ranges = JSONArray()
            intervals.forEach { (start, end) -> ranges.put(JSONArray().put(start).put(end)) }
            val temporary = File(metadata.path + ".tmp")
            val bytes = JSONObject().put("length", length).put("ranges", ranges).toString().toByteArray()
            java.io.FileOutputStream(temporary).use { it.write(bytes); it.fd.sync() }
            if (!temporary.renameTo(metadata)) { temporary.delete(); throw IOException("Cannot publish sparse index") }
            dirty=false
        }
    }
    private val receivedBytes = java.util.concurrent.atomic.AtomicLong()
    private val entries = ConcurrentHashMap<String, Entry>()
    private val inflight = ConcurrentHashMap<String, Future<*>>()
    private val promotions = ConcurrentHashMap<String, () -> Unit>()
    fun acquire(identity: String, version: PlaybackResourceVersion): Entry = synchronized(this) {
        val key = digest(identity + "\n" + version.identity)
        val entry = entries.getOrPut(key) { Entry(File(directory, "$key.bytes"), File(directory, "$key.json"), version.length) }
        synchronized(entry) { entry.users++ }
        entry
    }
    fun release(entry: Entry) {
        val idle=synchronized(entry) {
            entry.users=(entry.users-1).coerceAtLeast(0)
            if(entry.users==0) {
                try {entry.persist()} catch(_:IOException){PlaybackTransferStats.event("cache_index_write_failed")}
                finally {entry.closeHandle()}
            }
            entry.users==0
        }
        if(idle) evict()
    }
    fun awaitFill(entry: Entry, position: Long, cancelled: () -> Boolean) {
        val future = inflight.entries.firstOrNull { (key, _) ->
            val pieces = key.split(':')
            pieces.size == 3 && pieces[0] == entry.data.name &&
                (pieces[1].toLongOrNull() ?: Long.MAX_VALUE) <= position && (pieces[2].toLongOrNull() ?: -1L) > position
        } ?: return
        promotions[future.key]?.invoke()
        while (!future.value.isDone && !entry.contains(position, position + 1)) {
            if (cancelled() || Thread.currentThread().isInterrupted) throw InterruptedIOException("Range wait cancelled")
            try { future.value.get(100, java.util.concurrent.TimeUnit.MILLISECONDS) }
            catch (_: java.util.concurrent.TimeoutException) { continue }
            catch (_: java.util.concurrent.ExecutionException) { break }
            catch (_: java.util.concurrent.CancellationException) { break }
            catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException("Range wait interrupted") }
        }
    }
    @Synchronized fun write(entry: Entry, position: Long, buffer: ByteArray, offset: Int, count: Int): Boolean {
        if (!hasRoom(count.toLong())) {
            evict(count.toLong())
            if (!hasRoom(count.toLong())) return false
        }
        val before = entry.storedBytes()
        return try {
            entry.write(position, buffer, offset, count)
            receivedBytes.addAndGet(entry.storedBytes() - before)
            true
        } catch (_: IOException) { PlaybackTransferStats.event("cache_write_failed"); false }
    }
    fun hasRoom(bytes: Long): Boolean = receivedBytes.get() + bytes <= limit && directory.usableSpace - bytes > 256L * 1024 * 1024
    fun prefetch(key: String, promote: () -> Unit, cancel: () -> Unit, action: () -> Unit): Future<*>? {
        synchronized(inflight) {
            if (inflight.size >= 2 || inflight.keys.any { overlappingFill(it,key) }) return null
            val task = object : java.util.concurrent.FutureTask<Unit>({ try { action() } finally { inflight.remove(key); promotions.remove(key) } }, Unit) {
                override fun done() { if (isCancelled) { cancel(); inflight.remove(key); promotions.remove(key) } }
            }
            promotions[key] = promote
            inflight[key] = task
            prefetchWorkers.execute(task)
            return task
        }
    }
    @Synchronized private fun evict(reserve: Long = 0L) {
        // A process can die before publishing a chunk's index. Those orphan sparse files
        // have no reusable bytes; remove them rather than leaking storage outside the budget.
        directory.listFiles().orEmpty().forEach { file ->
            val key = file.name.removeSuffix(".bytes").removeSuffix(".json.tmp")
            if (file.name.endsWith(".json.tmp") && entries[key] == null) file.delete()
            else if (file.extension == "bytes" && entries[key] == null && !File(directory, "$key.json").exists()) file.delete()
        }
        // Count received ranges, not sparse logical file length (>4GB files can occupy KB).
        val indexed = directory.listFiles { file -> file.extension == "json" }.orEmpty().sortedBy { it.lastModified() }
        fun stored(file: File): Long = try {
            val ranges = JSONObject(file.readText()).getJSONArray("ranges")
            (0 until ranges.length()).sumOf { val r = ranges.getJSONArray(it); r.getLong(1) - r.getLong(0) }
        } catch (_: Exception) { File(file.path.removeSuffix(".json") + ".bytes").length() }
        val persistedKeys = indexed.map { it.nameWithoutExtension }.toSet()
        var total = indexed.sumOf { entries[it.nameWithoutExtension]?.storedBytes() ?: stored(it) } +
            entries.filterKeys { it !in persistedKeys }.values.sumOf { it.storedBytes() }
        var fileCount = indexed.size
        for (index in indexed) {
            if (fileCount <= 2048 && total + reserve <= limit && directory.usableSpace - reserve >= 256L * 1024 * 1024) break
            val key = index.nameWithoutExtension
            val entry = entries[key]
            if (entry != null && synchronized(entry) { entry.users > 0 }) continue
            val bytes = stored(index)
            val data = File(directory, "$key.bytes")
            if (data.delete() || !data.exists()) { index.delete(); entries.remove(key); total -= bytes; fileCount-- }
        }
        receivedBytes.set(total)
        // Entry objects are merely handles; inactive persisted indexes can be reopened lazily.
        if (entries.size > 512) entries.entries.sortedBy { it.value.metadata.lastModified() }.forEach { (key, entry) ->
            if (entries.size > 512 && synchronized(entry) { entry.users == 0 }) entries.remove(key, entry)
        }
    }
    companion object {
        private val stores = ConcurrentHashMap<String, PlaybackRangeStore>()
        private val prefetchWorkers = Executors.newFixedThreadPool(2) { Thread(it, "media-prefetch").apply { isDaemon = true } }
        fun get(context: Context, sizeMb: Int, autoSize: Boolean): PlaybackRangeStore {
            val directory = File(context.filesDir, "media-ranges-v1").apply { mkdirs() }
            val limit = if (autoSize) (directory.usableSpace / 5).coerceIn(2048L * 1024 * 1024, 5120L * 1024 * 1024)
                else sizeMb.coerceIn(2048, 5120).toLong() * 1024 * 1024
            return stores.getOrPut(directory.path) { PlaybackRangeStore(directory, limit).also { it.evict() } }.also { it.limit = limit }
        }
        private fun digest(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}

/** Fresh version negotiation on each open; cache misses always carry If-Match. No weak-validator reuse. */
internal class VersionedRangeDataSource(
    private val upstreamFactory: DataSource.Factory,
    private val store: PlaybackRangeStore,
    private val defaultHeaders: Map<String, String>,
    private val owner: PlaybackCallScope,
    private val allowPrefetch: Boolean,
) : DataSource {
    private var upstream: DataSource? = null
    private var spec: DataSpec? = null
    private var version: PlaybackResourceVersion? = null
    private var entry: PlaybackRangeStore.Entry? = null
    private var position = 0L
    private var end = Long.MAX_VALUE
    private var openedEnd = 0L
    private var sequential = false
    private var networkGeneration = 0L
    private val closed = AtomicBoolean(true)
    private val listeners = mutableListOf<TransferListener>()
    private val workers = mutableListOf<Future<*>>()
    @Volatile private var parallelSlots = 1
    private var successfulFills = 0
    private var lastDemandRate = 0L
    private var prefetchCalls = PlaybackCallScope(MediaPriority.PREFETCH)
    private var cancellation: AutoCloseable? = null
    override fun addTransferListener(transferListener: TransferListener) { listeners.add(transferListener) }
    override fun getUri(): Uri? = version?.finalUri ?: upstream?.uri ?: spec?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = version?.let {
        mapOf("ETag" to listOf(it.etag), "Content-Length" to listOf((end - (spec?.position ?: 0L)).toString()),
            "Content-Range" to listOf("bytes ${spec?.position ?: 0L}-${end - 1}/${it.length}")) +
            (it.mime?.let { type -> mapOf("Content-Type" to listOf(type)) } ?: emptyMap())
    } ?: upstream?.responseHeaders.orEmpty()

    override fun open(dataSpec: DataSpec): Long {
        closed.set(false)
        sequential = false
        networkGeneration = MediaRequestScheduler.networkGeneration
        prefetchCalls = PlaybackCallScope(MediaPriority.PREFETCH)
        spec = dataSpec
        position = dataSpec.position
        cancellation = owner.onCancel { closed.set(true); prefetchCalls.close(); synchronized(workers) { workers.forEach { it.cancel(true) } } }
        version = negotiate(dataSpec)
        val current = version
        if (current == null) {
            sequential = true
            return openUpstream(dataSpec)
        }
        if (position > current.length) throw EOFException("Range begins after resource end")
        end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) current.length else position + minOf(dataSpec.length, current.length - position)
        entry = store.acquire(playbackCacheIdentity(dataSpec, defaultHeaders), current)
        return end - position
    }
    private fun negotiate(dataSpec: DataSpec): PlaybackResourceVersion? {
        if (dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET || dataSpec.uri.scheme !in setOf("http", "https")) return null
        val builder = Request.Builder().url(dataSpec.uri.toString()).head().header("Accept-Encoding", "identity")
        (defaultHeaders + dataSpec.httpRequestHeaders).forEach { (key, value) -> if (!key.equals("Range", true)) builder.header(key, value) }
        val call = owner.factory(PlayerPlaybackNetworking.playbackHttpClient, if (owner.priority.ordinal <= 1) MediaPriority.INITIALIZATION else owner.priority).newCall(builder.build())
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) return null
                val etag = response.header("ETag")?.takeIf { it.startsWith('"') && it.endsWith('"') } ?: return null
                val length = response.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 } ?: return null
                if (response.header("Content-Encoding")?.let { !it.equals("identity", true) } == true) return null
                return PlaybackResourceVersion(Uri.parse(response.request.url.toString()), etag, length, response.header("Content-Type"))
            }
        } catch (e: IOException) {
            if (closed.get() || call.isCanceled()) throw InterruptedIOException("Media version negotiation cancelled")
            return null // Servers without HEAD/validators retain original sequential streaming.
        } finally { owner.finished(call) }
    }
    private fun openUpstream(request: DataSpec): Long {
        val source = upstreamFactory.createDataSource()
        listeners.forEach(source::addTransferListener)
        upstream = source
        return source.open(request)
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (closed.get() || Thread.currentThread().isInterrupted) throw InterruptedIOException("Media range read cancelled")
        if (sequential) return requireNotNull(upstream).read(buffer, offset, length)
        if (position >= end) return C.RESULT_END_OF_INPUT
        val cached = requireNotNull(entry)
        val wanted = minOf(length.toLong(), end - position).toInt()
        if (upstream == null) {
            store.awaitFill(cached, position) { closed.get() }
            val hit = cached.read(position, buffer, offset, wanted)
            if (hit > 0) {
                listeners.forEach { it.onTransferInitializing(this, requireNotNull(spec), false); it.onTransferStart(this, requireNotNull(spec), false) }
                listeners.forEach { it.onBytesTransferred(this, requireNotNull(spec), false, hit); it.onTransferEnd(this, requireNotNull(spec), false) }
                position += hit; prefetch(); return hit
            }
            val count = minOf(VOD_WINDOW_BYTES, end - position)
            val current = requireNotNull(version)
            val request = requireNotNull(spec).buildUpon().setPosition(position).setLength(count)
                .setHttpRequestHeaders(requireNotNull(spec).httpRequestHeaders + mapOf("If-Match" to current.etag, "Accept-Encoding" to "identity")).build()
            try {
                openUpstream(request)
                validateVersion(requireNotNull(upstream), current)
                openedEnd = position + count
                prefetch()
            } catch (error: IOException) {
                upstream?.close(); upstream = null
                // A server ignoring Range may be sequentially usable, but never splice its bytes
                // with previously cached spans. Reset only before any bytes have been returned.
                if (position == requireNotNull(spec).position && spec?.length == C.LENGTH_UNSET.toLong() &&
                    error.findCause<MediaResponseException>()?.failure == MediaResponseFailure.INVALID_RANGE) {
                    sequential = true
                    openUpstream(requireNotNull(spec))
                    return requireNotNull(upstream).read(buffer, offset, length)
                }
                throw error
            }
        }
        val read = requireNotNull(upstream).read(buffer, offset, minOf(wanted.toLong(), openedEnd - position).toInt())
        if (read < 0) throw EOFException("Range body ended before its declared boundary")
        if (read > 0) {
            store.write(cached, position, buffer, offset, read)
            position += read
            if (position >= openedEnd) { upstream?.close(); upstream = null;
                try { cached.persist() } catch (_: IOException) { PlaybackTransferStats.event("cache_index_write_failed") }
                prefetch() }
        }
        return read
    }
    private fun validateVersion(source: DataSource, current: PlaybackResourceVersion) {
        val headers = source.responseHeaders
        val etag = headers.entries.firstOrNull { it.key.equals("ETag", true) }?.value?.firstOrNull()
        val range = headers.entries.firstOrNull { it.key.equals("Content-Range", true) }?.value?.firstOrNull()
        val total = MediaResponseValidation.parseContentRange(range)?.total
        if (etag != current.etag || source.uri != current.finalUri || total != current.length) throw IOException("Media resource changed during ranged streaming")
    }
    private fun prefetch() {
        if (!allowPrefetch || closed.get() || networkGeneration != MediaRequestScheduler.networkGeneration || !MediaRequestScheduler.canPrefetch(owner.owner) || PlaybackTransferStats.thermalStatus >= 3 || PlaybackTransferStats.rangeLatencyMs > 1500) return
        val current = version ?: return
        val cached = entry ?: return
        synchronized(workers) {
            workers.removeAll {it.isDone}
            if(workers.size>=parallelSlots) return
        }
        var nextPosition = maxOf(position, openedEnd)
        repeat(parallelSlots) {
        val (start, stop) = cached.missingAfter(nextPosition, end)
        if (stop <= start || cached.contains(start, stop) || !store.hasRoom(stop - start)) return
        nextPosition = stop
        val key = "${cached.data.name}:$start:$stop"
        val fillScope = PlaybackCallScope(MediaPriority.PREFETCH)
        val cancelFill = prefetchCalls.onCancel { fillScope.close() }
        val requestSpec = spec ?: run { cancelFill.close(); fillScope.close(); return }
        val fillState = java.util.concurrent.atomic.AtomicInteger(0) // pending/running/released
        synchronized(cached) { cached.users++ }
        fun releasePending() {
            if (fillState.compareAndSet(0, 2)) { cancelFill.close(); fillScope.close(); store.release(cached) }
        }
        val future = store.prefetch(key, { MediaRequestScheduler.demand(fillScope.owner) }, { fillScope.close(); releasePending() }) fill@{
            if (!fillState.compareAndSet(0, 1)) return@fill
            val began = android.os.SystemClock.elapsedRealtime()
            val request = requestSpec.buildUpon().setPosition(start).setLength(stop - start)
                .setHttpRequestHeaders(requestSpec.httpRequestHeaders + mapOf("If-Match" to current.etag, "Accept-Encoding" to "identity")).build()
            val source = PlayerPlaybackNetworking.createHttpDataSourceFactory(defaultHeaders, callScope = fillScope).createDataSource()
            try {
                source.open(request); validateVersion(source, current)
                val bytes = ByteArray(32 * 1024)
                var cursor = start
                while (cursor < stop && !closed.get() && networkGeneration == MediaRequestScheduler.networkGeneration && !Thread.currentThread().isInterrupted) {
                    val read = source.read(bytes, 0, minOf(bytes.size.toLong(), stop - cursor).toInt())
                    if (read < 0) throw EOFException("Prefetch was truncated")
                    if (read > 0) {
                        if (!store.write(cached, cursor, bytes, 0, read)) throw IOException("Prefetch storage budget exhausted")
                        cursor += read
                    }
                }
                cached.persist()
                if (cursor == stop) {
                    val duration = (android.os.SystemClock.elapsedRealtime() - began).coerceAtLeast(1)
                    val rate = (stop - start) * 1000 / duration
                    synchronized(this@VersionedRangeDataSource) {
                        successfulFills++
                        // Increase only after successful useful fills; latency/thermal gates still win.
                        if (successfulFills >= 3 && duration < 1500 && (lastDemandRate == 0L || rate >= lastDemandRate * 8 / 10)) parallelSlots = 2
                        if (duration > 3000 || (lastDemandRate > 0 && rate < lastDemandRate / 2)) parallelSlots = 1
                        lastDemandRate = rate
                    }
                }
            } catch (_: IOException) {
                // Speculation is optional. The demanded read will retry through its normal policy.
                parallelSlots = 1; successfulFills = 0
                PlaybackTransferStats.prefetchFailures.incrementAndGet()
            } finally { try { source.close() } finally { cancelFill.close(); fillScope.close(); if (fillState.compareAndSet(1, 2)) store.release(cached) } }
        }
        if (future != null) synchronized(workers) { workers.removeAll { it.isDone }; workers.add(future) }
        else releasePending()
        }
    }
    override fun close() {
        closed.set(true)
        cancellation?.close(); cancellation = null
        prefetchCalls.close()
        synchronized(workers) { workers.forEach { it.cancel(true) }; workers.clear() }
        try { upstream?.close() } finally {
            upstream = null
            entry?.let(store::release); entry = null
            version = null; spec = null
        }
    }

}

// A partial cache write advances the next missing offset while its original fill is still active.
internal fun overlappingFill(first:String,second:String):Boolean {
    val a=first.split(':')
    val b=second.split(':')
    if(a.size!=3 || b.size!=3 || a[0]!=b[0]) return false
    return a[1].toLong()<b[2].toLong() && b[1].toLong()<a[2].toLong()
}
