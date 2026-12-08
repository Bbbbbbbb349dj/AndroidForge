@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.downloads

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient

private const val PROGRESSIVE_KEY = "progressive"
private const val RANGE_BLOCK = 8L * 1024 * 1024
private val downloadConnections = Semaphore(4)

internal class DetectedAdaptive(val format: String) : IOException("Adaptive source detected")

internal class DownloadRangeFallback : IOException("Server ignored bounded byte ranges; using a single connection")

/** Media3 owns persistent spans and transfer execution. Nuvio owns release verification and final files. */
internal class Media3DownloadBackend(
    context: Context,
    private val root: File = File(context.noBackupFilesDir, "download-engine-v2"),
) : DownloadBackend {
    private val context = context.applicationContext
    companion object {
        fun cleanup(context: Context, fileName: String) {
            File(context.noBackupFilesDir, "download-engine-v2/${downloadDigest(fileName)}").deleteRecursively()
        }
        fun stagingBytes(context: Context, fileName: String): Long = File(context.noBackupFilesDir, "download-engine-v2/${downloadDigest(fileName)}")
            .walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    override suspend fun transfer(request: DownloadExecution): Unit = coroutineScope {
        val calls = ConcurrentHashMap.newKeySet<Call>()
        val client = request.client.newBuilder().eventListenerFactory {
            object : EventListener() {
                override fun callStart(call: Call) { calls.add(call) }
                override fun callEnd(call: Call) { calls.remove(call) }
                override fun callFailed(call: Call, ioe: IOException) { calls.remove(call) }
            }
        }.build()
        val job = async(Dispatchers.IO) {
            try { execute(request.copy(client = client)) }
            catch (error: Exception) {
                // Closing a blocking socket during pause must remain cancellation, not fail its owner.
                currentCoroutineContext().ensureActive()
                val causes = generateSequence<Throwable>(error) { it.cause }.toList()
                causes.filterIsInstance<DownloadResumeException>().firstOrNull()?.let { throw it }
                causes.filterIsInstance<DownloadHttpException>().firstOrNull()?.let { throw it }
                causes.filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
                    .firstOrNull()?.let { throw DownloadHttpException(it.responseCode) }
                throw error
            }
        }
        try { job.await() } finally { calls.forEach(Call::cancel) }
    }

    private suspend fun execute(r: DownloadExecution) {
        val folder = File(root, downloadDigest(r.item.fileName)).apply { mkdirs() }
        val identity = downloadDigest(listOf(r.item.id, r.item.videoId, r.item.providerName,
            r.item.streamTitle, r.item.selectedVideoRepresentation, r.item.selectedVideoHeight,
            r.item.selectedAudioLanguage, r.item.audioVariant, r.item.providerAddonId,
            r.item.sourceProfileId, r.item.sourceAccountId).joinToString("\u0000"))
        val journal = Media3DownloadJournal(folder, identity)
        // Keys are opaque hashes. The cache is app-private and non-evicting, separate from playback.
        val cache = SimpleCache(File(folder, "spans"), NoOpCacheEvictor())
        try {
            r.onPhase("Verifying saved data · checking committed ranges")
            journal.verify(cache)
            val watched = mutableSetOf<String>()
            fun watch(key: String) = synchronized(watched) {
                if (watched.add(key)) cache.addListener(key, journal)
                key
            }
            cache.keys.forEach(::watch)
            watch(PROGRESSIVE_KEY)
            val factory = CacheDataSource.Factory().setCache(cache)
                .setCacheKeyFactory { spec -> watch(spec.key ?: downloadDigest(canonicalDownloadUri(spec.uri.toString()))) }
                .setCacheWriteDataSinkFactory(CacheDataSink.Factory().setCache(cache).setFragmentSize(2L * 1024 * 1024))
                // Do not block on a shared cache lock. Each execution has its own cache and disjoint ranges.
                .setFlags(0)
            val offline = CacheDataSource.Factory().setCache(cache)
                .setCacheKeyFactory { spec -> spec.key ?: downloadDigest(canonicalDownloadUri(spec.uri.toString())) }
                .setUpstreamDataSourceFactory(null).setCacheWriteDataSinkFactory(null)
            val adaptive = r.item.sourceAudioUrl != null || r.item.streamFormat in setOf("hls", "dash") ||
                r.item.sourceUrl.substringBefore('?').endsWith(".m3u8", true) || r.item.sourceUrl.substringBefore('?').endsWith(".mpd", true)
            if (r.item.sourceAudioUrl != null) {
                transferPaired(r, folder, journal)
            } else if (adaptive) {
                factory.setUpstreamDataSourceFactory(OkHttpDataSource.Factory(r.client).setDefaultRequestProperties(sourceHeaders(r)))
                transferMedia3Adaptive(context, r, folder, cache, factory, offline, journal)
            } else {
                try { progressive(r, cache, factory, offline, journal) }
                catch (detected: DetectedAdaptive) {
                    factory.setUpstreamDataSourceFactory(OkHttpDataSource.Factory(r.client).setDefaultRequestProperties(sourceHeaders(r)))
                    transferMedia3Adaptive(context, r.copy(item = r.item.copy(streamFormat = detected.format)), folder, cache, factory, offline, journal)
                }
            }
        } finally { cache.release() }
    }

    private fun sourceHeaders(r: DownloadExecution) = r.item.sourceHeaders.filterKeys {
        !it.equals("Range", true) && !it.equals("If-Range", true) && !it.equals("Accept-Encoding", true)
    } + ("Accept-Encoding" to "identity")

    private suspend fun progressive(r: DownloadExecution, cache: SimpleCache, factory: CacheDataSource.Factory,
        offline: CacheDataSource.Factory, journal: Media3DownloadJournal) = coroutineScope {
        val url = r.item.sourceUrl
        val uri = Uri.parse(url)
        val sourceIdentity = downloadDigest(url)
        var total = journal.record.total
        var validator = journal.record.validator
        var supportsRanges = false
        val alreadyComplete = journal.record.complete && total != null && cache.isCached(PROGRESSIVE_KEY, 0, total!!)
        if (!alreadyComplete) {
            r.onPhase("Connecting · checking source and range support")
            val probe = buildDownloadRequest(url, sourceHeaders(r), byteRange = 0L to 0L)
            r.client.newCall(probe).execute().use { response ->
                if (!response.isSuccessful) throw DownloadHttpException(response.code)
                val type = response.header("Content-Type").orEmpty().lowercase()
                if (type.contains("mpegurl") || type.contains("dash+xml")) {
                    throw DetectedAdaptive(if (type.contains("dash")) "dash" else "hls")
                }
                if (type.contains("text/html") || type.contains("application/json")) throw IOException("Source returned a page, not media")
                val first = response.peekBody(32).string().trimStart()
                if (first.startsWith("#") || first.startsWith("<") && !type.contains("html")) {
                    r.client.newCall(buildDownloadRequest(url, sourceHeaders(r), byteRange = 0L to 4095L)).execute().use { sniff ->
                        val prefix = sniff.peekBody(4096).string().trimStart()
                        if (prefix.startsWith("#EXTM3U")) throw DetectedAdaptive("hls")
                        if (prefix.contains("<MPD") || prefix.contains(":MPD")) throw DetectedAdaptive("dash")
                    }
                }

                val range = Regex("bytes 0-0/(\\d+)").matchEntire(response.header("Content-Range").orEmpty())
                supportsRanges = response.code == 206 && range != null
                if (response.code == 206 && range == null) throw IOException("Invalid range probe response")
                val probedTotal = if (supportsRanges) range!!.groupValues[1].toLong() else response.body?.contentLength()?.takeIf { it >= 0 }
                if (total != null && probedTotal != null && total != probedTotal) throw DownloadResumeException("Source size changed; saved ranges were kept, not mixed with another release")
                total = probedTotal ?: total
                val currentValidator = response.header("ETag")?.takeUnless { it.startsWith("W/") }
                if (cache.getCachedSpans(PROGRESSIVE_KEY).isNotEmpty() &&
                    (validator == null || currentValidator != validator || journal.record.sourceIdentity != sourceIdentity)) {
                    verifyRemoteRanges(r, cache)
                }
                validator = currentValidator
            }
            journal.update { it.copy(sourceIdentity = sourceIdentity, total = total, validator = validator) }
        }
        val expectedTotal = total
        r.onHeaders(expectedTotal, validator)
        val requireRange = AtomicBoolean(false)
        val transferClient = r.client.newBuilder().addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            try {
                if (!response.isSuccessful) throw DownloadHttpException(response.code)
                if (validator != null && response.header("ETag") != validator) throw DownloadResumeException("Source validator changed during transfer")
                val requested = chain.request().header("Range")?.let { Regex("bytes=(\\d+)-(\\d*)").matchEntire(it) }
                if (requested != null && response.code == 206) {
                    val range = Regex("bytes (\\d+)-(\\d+)/(\\d+)").matchEntire(response.header("Content-Range").orEmpty())
                        ?: throw IOException("Invalid Content-Range")
                    val start = range.groupValues[1].toLong(); val end = range.groupValues[2].toLong(); val length = range.groupValues[3].toLong()
                    if (start != requested.groupValues[1].toLong() || end < start || end >= length ||
                        (requested.groupValues[2].isNotEmpty() && end != requested.groupValues[2].toLong()) ||
                        (expectedTotal != null && length != expectedTotal)) throw IOException("Source returned overlapping, missing or changed byte ranges")
                } else if (requested != null && requireRange.get()) throw DownloadRangeFallback()
                response
            } catch (error: Exception) { response.close(); throw error }
        }.build()
        factory.setUpstreamDataSourceFactory(OkHttpDataSource.Factory(transferClient).setDefaultRequestProperties(
            sourceHeaders(r) + (validator?.let { mapOf("If-Match" to it) } ?: emptyMap())))
        val spec = DataSpec.Builder().setUri(uri).setKey(PROGRESSIVE_KEY)
            .setFlags(DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build()
        val saved = r.sink.length()
        if (saved < r.item.downloadedBytes && cache.getCachedSpans(PROGRESSIVE_KEY).isEmpty()) throw DownloadResumeException(
            "Recorded partial bytes are missing. Restore the download location or explicitly restart; progress was not reset.")
        if (saved > 0 && !cache.isCached(PROGRESSIVE_KEY, 0, saved)) importLegacy(r, cache, spec, saved)
        val inFlight = ConcurrentHashMap<Long, Long>()
        suspend fun block(position: Long, length: Long): Unit = coroutineScope { downloadConnections.withPermit {
            currentCoroutineContext().ensureActive()
            val writer = CacheWriter(factory.createDataSource(), spec.buildUpon().setPosition(position).setLength(length).build(), null) { _, blockCached, _ ->
                inFlight[position] = blockCached
                val committed = cache.getCachedBytes(PROGRESSIVE_KEY, 0, expectedTotal ?: C.LENGTH_UNSET.toLong())
                val outstanding = inFlight.entries.sumOf { (start, bytes) ->
                    (bytes - cache.getCachedBytes(PROGRESSIVE_KEY, start, if (length > 0) length else C.LENGTH_UNSET.toLong())).coerceAtLeast(0)
                }
                r.onProgress((committed + outstanding).let { if (expectedTotal != null) it.coerceAtMost(expectedTotal) else it }, expectedTotal)
            }
            val work = async(Dispatchers.IO) { writer.cache() }
            try { work.await() } finally { writer.cancel(); inFlight.remove(position) }
        } }
        r.onPhase(null)
        if (!alreadyComplete) {
            // Only parallelize large sources with demonstrated 206 support and a strong representation validator.
            val parallel = supportsRanges && validator != null && expectedTotal != null && expectedTotal >= 4 * RANGE_BLOCK
            if (parallel) {
                requireRange.set(true)
                try {
                    val started = System.nanoTime()
                    block(0, RANGE_BLOCK)
                    var position = RANGE_BLOCK
                    // Start conservatively. Slow servers and active playback remain single-connection.
                    val fast = System.nanoTime() - started < 20_000_000_000L
                    while (position < expectedTotal!!) {
                        val width = if (fast && !downloadPlaybackBusy()) 2 else 1
                        val batch = (0 until width).mapNotNull {
                            if (position >= expectedTotal) null else (position to minOf(RANGE_BLOCK, expectedTotal - position)).also { position += it.second }
                        }
                        coroutineScope { batch.map { (start, length) -> async { block(start, length) } }.awaitAll() }
                    }
                } catch (error: IOException) {
                    if (generateSequence<Throwable>(error) { it.cause }.none { it is DownloadRangeFallback }) throw error
                    currentCoroutineContext().ensureActive()
                    requireRange.set(false)
                    r.onPhase("Server declined parallel ranges · continuing with one connection")
                    block(0, C.LENGTH_UNSET.toLong())
                }
            } else block(0, C.LENGTH_UNSET.toLong())
        }
        val finalTotal = expectedTotal ?: androidx.media3.datasource.cache.ContentMetadata.getContentLength(cache.getContentMetadata(PROGRESSIVE_KEY))
        if (finalTotal <= 0 || !cache.isCached(PROGRESSIVE_KEY, 0, finalTotal)) throw IOException("Media3 did not commit every byte; saved ranges were kept")
        journal.update { it.copy(total = finalTotal, complete = true) }
        r.onHeaders(finalTotal, validator)
        r.onPhase("Finalizing · writing verified offline file")
        DataSourceInputStream(offline.createDataSource(), spec.buildUpon().setLength(finalTotal).build()).use { input ->
            VerifiedDownloadAppender(r.sink, verifyPrefix = true).use { output ->
                val buffer = ByteArray(128 * 1024)
                while (true) { currentCoroutineContext().ensureActive(); val n = input.read(buffer); if (n < 0) break; output.write(buffer.copyOf(n)) }
                output.finish(); output.sync()
            }
        }
        if (r.sink.length() != finalTotal) throw IOException("Final file length mismatch; cached media was kept for finalization retry")
        r.onProgress(finalTotal, finalTotal)
    }

    private suspend fun verifyRemoteRanges(r: DownloadExecution, cache: SimpleCache) {
        val spans = cache.getCachedSpans(PROGRESSIVE_KEY).toList()
        if (spans.isEmpty()) return
        r.onPhase("Verifying saved data · comparing source bytes")
        r.client.newCall(buildDownloadRequest(r.item.sourceUrl, sourceHeaders(r))).execute().use { response ->
            if (response.code != 200) throw IOException("Cannot safely verify saved ranges against refreshed source")
            val input = response.body?.byteStream() ?: throw IOException("Empty verification response")
            var position = 0L
            val remote = ByteArray(128 * 1024); val local = ByteArray(remote.size)
            for (span in spans) {
                while (position < span.position) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(remote, 0, minOf(remote.size.toLong(), span.position - position).toInt())
                    if (n < 0) throw DownloadResumeException("Source ended before saved ranges")
                    position += n
                }
                span.file!!.inputStream().use { saved ->
                    var checked = 0L
                    while (checked < span.length) {
                        currentCoroutineContext().ensureActive()
                        val count = minOf(local.size.toLong(), span.length - checked).toInt()
                        readExactly(input, remote, count); readExactly(saved, local, count)
                        if (!(0 until count).all { remote[it] == local[it] }) throw DownloadResumeException("Refreshed source bytes differ; saved release was not overwritten")
                        checked += count; position += count
                        r.onPhase("Verifying saved data · ${formatBytes(position)} checked")
                    }
                }
            }
        }
    }

    private suspend fun importLegacy(r: DownloadExecution, cache: SimpleCache, spec: DataSpec, saved: Long) {
        r.onPhase("Verifying saved data · migrating existing partial")
        val hole = cache.startReadWrite(PROGRESSIVE_KEY, 0, saved)
        if (hole.isCached) return
        try {
            r.client.newCall(buildDownloadRequest(r.item.sourceUrl, sourceHeaders(r))).execute().use { response ->
                if (response.code != 200) throw IOException("Cannot verify legacy partial")
                val remote = response.body?.byteStream() ?: throw IOException("Empty source")
                val sink = CacheDataSink(cache, 2L * 1024 * 1024)
                sink.open(spec.buildUpon().setLength(saved).build())
                try {
                    r.sink.input().use { local ->
                        val a = ByteArray(128 * 1024); val b = ByteArray(a.size); var copied = 0L
                        while (copied < saved) {
                            currentCoroutineContext().ensureActive()
                            val count = minOf(a.size.toLong(), saved - copied).toInt()
                            readExactly(remote, a, count); readExactly(local, b, count)
                            if (!(0 until count).all { a[it] == b[it] }) throw DownloadResumeException("Existing partial belongs to different source bytes; it was kept")
                            sink.write(a, 0, count); copied += count
                            r.onPhase("Verifying saved data · ${formatBytes(copied)} / ${formatBytes(saved)}")
                        }
                    }
                } finally { sink.close() }
            }
        } finally { cache.releaseHoleSpan(hole) }
    }

    private suspend fun transferPaired(r: DownloadExecution, folder: File, journal: Media3DownloadJournal) {
        val tracks = listOf(r.item.sourceUrl to "video", requireNotNull(r.item.sourceAudioUrl) to "audio")
        val files = mutableListOf<File>()
        for ((url, role) in tracks) {
            val file = File(folder, "$role.track")
            val child = r.item.copy(id = r.item.id + ":" + role, fileName = r.item.fileName + "." + role,
                sourceUrl = url, sourceAudioUrl = null, streamFormat = null, downloadedBytes = 0, totalBytes = null)
            r.onPhase("Downloading separate $role track")
            Media3DownloadBackend(context, File(folder, "tracks")).transfer(r.copy(item = child,
                sink = FileDownloadSink(file), validator = null,
                onHeaders = { _, _ -> r.onHeaders(null, null) }, onProgress = { bytes, _ ->
                    r.onProgress(files.sumOf { it.length() } + bytes, null)
                }))
            files += file
        }
        val output = File(folder, "export.mp4")
        if (journal.record.outputHash == null || !output.isFile || downloadFileDigest(output) != journal.record.outputHash) {
            r.onPhase("Merging video and audio · offline mux")
            muxDownloadTracks(files, output, separateAudio = true)
            verifyOfflineContainer(output, requireVideo = true, requireAudio = true)
            journal.update { it.copy(outputHash = downloadFileDigest(output), outputSize = output.length(), complete = true) }
        }
        r.onHeaders(output.length(), null)
        r.onPhase("Finalizing · saving offline video")
        output.inputStream().use { input -> VerifiedDownloadAppender(r.sink, true).use { sink ->
            val buffer = ByteArray(128 * 1024)
            while (true) { currentCoroutineContext().ensureActive(); val n = input.read(buffer); if (n < 0) break; sink.write(buffer.copyOf(n)) }
            sink.finish()
        } }
        r.onProgress(output.length(), output.length())
    }

    private fun readExactly(input: java.io.InputStream, bytes: ByteArray, count: Int) {
        var offset = 0
        while (offset < count) { val n = input.read(bytes, offset, count - offset); if (n < 0) throw DownloadResumeException("Source ended during saved-byte verification"); offset += n }
    }
}
