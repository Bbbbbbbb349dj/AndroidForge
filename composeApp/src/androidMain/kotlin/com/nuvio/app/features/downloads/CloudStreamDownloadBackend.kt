@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.downloads

import com.nuvio.app.core.diagnostics.DownloadEvidence
import com.nuvio.app.core.diagnostics.DiagnosticNetworkListener

import com.nuvio.app.thirdparty.cloudstream.CloudStreamTransfer
import android.content.Context
import androidx.media3.common.C
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import okhttp3.Call
import okhttp3.OkHttpClient

private const val PROGRESSIVE_KEY = "progressive"



/** CloudStream fork owns transfer workers; the existing app supplies storage, queue and Android jobs. */
internal class CloudStreamDownloadBackend(
    context: Context,
    private val root: File = File(context.noBackupFilesDir, "download-engine-v2"),
) : DownloadBackend {
    private val context = context.applicationContext
    companion object {
        fun cleanup(context: Context, fileName: String): Boolean =
            File(context.noBackupFilesDir, "download-engine-v2/${downloadDigest(fileName)}").deleteRecursively()
        fun stagingBytes(context: Context, fileName: String): Long = File(context.noBackupFilesDir, "download-engine-v2/${downloadDigest(fileName)}")
            .walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    override suspend fun transfer(request: DownloadExecution): Unit = coroutineScope {
        val calls = ConcurrentHashMap.newKeySet<Call>()
        val taskId = DownloadEvidence.task(request.item.id)
        DownloadEvidence.event(request.item, "backend-start", mapOf("resumeBytes" to request.item.downloadedBytes))
        val client = request.client.newBuilder()
            .cookieJar(DownloadHttpSession(request.item.sourceUrl, request.item.sourceHeaders, request.client.cookieJar))
            .addInterceptor { chain ->
                // CookieJar supplies scoped cookies on every redirect; a raw Cookie header can leak cross-origin.
                chain.proceed(chain.request().newBuilder().removeHeader("Cookie").build())
            }
            .addNetworkInterceptor(downloadHttpDiagnostics(taskId))
            .addNetworkInterceptor(downloadOrigins)
            .addNetworkInterceptor(cloudStreamHttpSafety()).eventListenerFactory {
            object : DiagnosticNetworkListener("downloads", taskId) {
                override fun callStart(call: Call) { calls.add(call); super.callStart(call) }
                override fun callEnd(call: Call) { calls.remove(call); super.callEnd(call) }
                override fun callFailed(call: Call, ioe: IOException) { calls.remove(call); super.callFailed(call, ioe) }
            }
        }.dispatcher(okhttp3.Dispatcher().apply { maxRequests = 4; maxRequestsPerHost = 4 }).build()
        val job = async(Dispatchers.IO) {
            try { execute(request.copy(client = client)) }
            catch (error: Exception) {
                // Closing a blocking socket during pause must remain cancellation, not fail its owner.
                currentCoroutineContext().ensureActive()
                val causes = generateSequence<Throwable>(error) { it.cause }.toList()
                causes.filterIsInstance<DownloadResumeException>().firstOrNull()?.let { throw it }
                causes.filterIsInstance<DownloadIdleException>().firstOrNull()?.let { throw it }
                causes.filterIsInstance<DownloadHttpException>().firstOrNull()?.let { throw it }
                causes.filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
                    .firstOrNull()?.let { throw DownloadHttpException(it.responseCode) }
                throw error
            }
        }
        try {
            job.await()
            DownloadEvidence.event(request.item, "backend-transfer-complete")
        } catch (error: Exception) {
            DownloadEvidence.event(request.item, "backend-transfer-ended", severity = if (error is CancellationException) "INFO" else "WARN", code = error.javaClass.simpleName)
            throw error
        } finally { calls.forEach(Call::cancel) }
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
            // Retain cache indexes, but retire the previous per-span digest ledger in one metadata write.
            if (journal.record.spans.isNotEmpty()) journal.update { it.copy(spans = emptyMap()) }
            r.onPhase("Connecting to CloudStream downloader…")
            val cacheKeys = DownloadCacheKeys(cache)
            val factory = CacheDataSource.Factory().setCache(cache)
                .setCacheKeyFactory(cacheKeys)
                .setCacheWriteDataSinkFactory(CacheDataSink.Factory().setCache(cache).setFragmentSize(2L * 1024 * 1024))
                // Do not block on a shared cache lock. Each execution has its own cache and disjoint ranges.
                .setFlags(0)
            val offline = CacheDataSource.Factory().setCache(cache)
                .setCacheKeyFactory(cacheKeys)
                .setUpstreamDataSourceFactory(null).setCacheWriteDataSinkFactory(null)
            val persistedFormat = journal.record.adaptiveMime?.let { if (it.contains("dash")) "dash" else "hls" }
            val execution = if (persistedFormat != null) r.copy(item = r.item.copy(streamFormat = persistedFormat)) else r
            val adaptive = adaptiveDownloadFormat(execution.item.streamFormat, execution.item.sourceUrl) != null
            if (r.item.sourceAudioUrl != null) {
                transferPaired(r, folder, journal)
            } else if (adaptive) {
                factory.setUpstreamDataSourceFactory(OkHttpDataSource.Factory(r.client).setDefaultRequestProperties(sourceHeaders(r)))
                transferCloudStreamAdaptive(context, execution, folder, cache, factory, offline, journal)
            } else {
                try { progressive(r, cache, factory, offline, journal) }
                catch (detected: DetectedAdaptive) {
                    factory.setUpstreamDataSourceFactory(OkHttpDataSource.Factory(r.client).setDefaultRequestProperties(sourceHeaders(r)))
                    transferCloudStreamAdaptive(context, r.copy(item = r.item.copy(streamFormat = detected.format)), folder, cache, factory, offline, journal)
                }
            }
        } finally { cache.release() }
    }

    private fun sourceHeaders(r: DownloadExecution) = r.item.sourceHeaders.filterKeys {
        !it.equals("Range", true) && !it.equals("If-Range", true) && !it.equals("Accept-Encoding", true)
    } + ("Accept-Encoding" to "identity")

    private suspend fun progressive(r: DownloadExecution, cache: SimpleCache, factory: CacheDataSource.Factory,
        offline: CacheDataSource.Factory, journal: Media3DownloadJournal) {
        val total = journal.record.total
        val destinationLength = r.sink.length()
        if (total != null && total > 0 && destinationLength == total &&
            journal.record.copyIdentity == "progressive:$total" && journal.record.copiedBytes == total) {
            // The body was synced before a stop during validation, rename or export.
            r.onHeaders(total, journal.record.validator)
            r.onProgress(total, total)
            return
        }
        if (total != null && cache.isCached(PROGRESSIVE_KEY, 0, total)) {
            if (!journal.record.complete) journal.update { it.copy(complete = true) }
            saveProgressive(r, offline, total, journal)
            return
        }
        r.onPhase("Connecting…")
        var expected: Long? = null
        var validator: String? = null
        var supportsRanges = false
        // Servers frequently reject a Range header even though a plain GET works.
        // A failed capability probe must never veto that ordinary browser path.
        val sameCheckpointUrl = journal.record.sourceIdentity == downloadDigest(r.item.sourceUrl)
        var plainOnly = sameCheckpointUrl && journal.record.progressiveStrategy == "plain-get"
        val previousValidator = journal.record.validator ?: r.validator
        val canResume = destinationLength > 0 && total != null && destinationLength < total &&
            (previousValidator != null || sameCheckpointUrl)
        // A one-byte probe can expire or be refused while the real continuation is
        // still accepted. Try that exact offset before switching to a plain body.
        val probe = try {
            r.client.newCall(buildDownloadRequest(r.item.sourceUrl, sourceHeaders(r),
                byteRange = if (plainOnly) null else 0L to 0L)).execute()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            val http = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<DownloadHttpException>().firstOrNull()
            if (plainOnly || http?.statusCode !in setOf(400, 403, 405, 416, 501)) throw error
            val continuation = if (canResume) {
                DownloadEvidence.event(r.item, "probe-rejected-trying-continuation", mapOf("offset" to destinationLength))
                try {
                    r.client.newCall(buildDownloadRequest(r.item.sourceUrl, sourceHeaders(r), offset = destinationLength,
                        validator = previousValidator?.removePrefix("last-modified:"))).execute()
                } catch (failure: DownloadHttpException) {
                    if (failure.statusCode !in setOf(400, 403, 405, 416, 501)) throw failure
                    null
                } catch (_: DownloadRangeException) { null }
            } else null
            continuation ?: run {
                currentCoroutineContext().ensureActive()
                plainOnly = true
                r.onPhase("Trying a single connection…")
                r.client.newCall(buildDownloadRequest(r.item.sourceUrl, sourceHeaders(r))).execute()
            }
        }
        probe.use { response ->
            if (!response.isSuccessful) throw DownloadHttpException(response.code, downloadRetryAfter(response))
            val type = response.header("Content-Type").orEmpty().lowercase()
            val reported = type.substringBefore(';').trim().takeIf {
                it in setOf("application/zip","application/x-rar-compressed","application/x-7z-compressed",
                    "video/x-matroska","video/mp4","video/webm","application/octet-stream","text/html")
            } ?: "other"
            DownloadEvidence.event(r.item,"response-format",mapOf(
                "dispositionPresent" to if(response.header("Content-Disposition")!=null) 1L else 0L,
                "advertisedMkv" to if(r.item.fileName.endsWith(".mkv",true)) 1L else 0L
            ),code=reported,subsystem="file-validation")
            if (type.contains("mpegurl") || type.contains("dash+xml")) throw DetectedAdaptive(if (type.contains("dash")) "dash" else "hls")
            if (type.contains("text/html") || type.contains("application/json")) throw IOException("Source returned a page instead of media")
            val responseValidator = response.header("ETag")?.takeUnless { it.startsWith("W/") }
                ?: response.header("Last-Modified")?.let { "last-modified:$it" }
            if (response.code == 206 && canResume && response.request.header("Range") == "bytes=$destinationLength-") {
                val continuationSize = requireNotNull(total)
                if (response.header("Content-Range") != "bytes $destinationLength-${continuationSize - 1}/$continuationSize" ||
                    previousValidator != responseValidator) throw DownloadResumeException("Continuation did not match the saved file")
                val input = response.body?.byteStream() ?: throw IOException("Missing continuation")
                r.onHeaders(continuationSize, responseValidator)
                r.onPhase(null)
                appendContinuation(r, journal, input, destinationLength, continuationSize, responseValidator)
                return
            }
            val range = Regex("""bytes 0-0/(\d+)""").matchEntire(response.header("Content-Range").orEmpty())
            if (response.code == 206 && range == null) throw IOException("Source returned an invalid byte range")
            supportsRanges = !plainOnly && response.code == 206 && range != null
            if (!supportsRanges) plainOnly = true
            expected = range?.groupValues?.get(1)?.toLong() ?: response.body?.contentLength()?.takeIf { it > 0 }
            validator = responseValidator
            val prefix = response.peekBody(if (supportsRanges) 1L else 4096L).string().trimStart()
            // A range-capable, extensionless playlist can report application/octet-stream.
            // The capability response contains just one byte, never the full magic string.
            val sample = if (supportsRanges && (prefix == "#" || prefix == "<")) {
                response.close()
                currentCoroutineContext().ensureActive()
                r.client.newCall(buildDownloadRequest(r.item.sourceUrl, sourceHeaders(r), byteRange = 0L to 4095L))
                    .execute().use { it.peekBody(4096L).string().trimStart() }
            } else prefix
            if (sample.startsWith("#EXTM3U")) throw DetectedAdaptive("hls")
            if (sample.contains("<MPD") || sample.contains(":MPD")) throw DetectedAdaptive("dash")
            if (sample.startsWith("<html", true) || sample.startsWith("<!doctype html", true))
                throw DownloadResumeException("Source returned an access page instead of media")
            if (response.code == 200 && destinationLength > 0L && previousValidator == validator &&
                (previousValidator != null || (plainOnly && sameCheckpointUrl && journal.record.progressiveStrategy == "plain-get")) &&
                (total == null || expected == total) && (expected == null || destinationLength <= requireNotNull(expected))) {
                // Some hosts start refusing Range mid-download. Only accept a full response
                // after comparing every saved byte in order, without modifying the partial.
                val input = response.body?.byteStream() ?: throw IOException("Missing media response")
                DownloadEvidence.event(r.item, "no-range-prefix-check", mapOf("retained" to destinationLength))
                r.sink.input().use { saved ->
                    compareDownloadPrefix(saved, input, destinationLength) { verified ->
                        r.onPhase("Checking saved data · ${formatBytes(verified)} / ${formatBytes(destinationLength)}")
                    }
                }
                r.onHeaders(expected, validator)
                r.onPhase(null)
                appendContinuation(r, journal, input, destinationLength, expected, validator)
                return
            }
            if (response.code == 200 && destinationLength == 0L && r.item.downloadedBytes == 0L &&
                cache.getCachedBytes(PROGRESSIVE_KEY, 0, C.LENGTH_UNSET.toLong()) == 0L) {
                // A server ignoring Range has already returned the entire body. Keep this
                // socket, including for chunked downloads with no Content-Length.
                val body = response.body ?: throw IOException("Empty media response")
                journal.update { it.copy(sourceIdentity = downloadDigest(r.item.sourceUrl), total = expected,
                    validator = validator, progressiveStrategy = "plain-get", complete = false) }
                r.onHeaders(expected, validator)
                r.onPhase(null)
                val bytes = r.sink.open(append = false).use { output ->
                    try {
                        copyDownloadStream(body.byteStream(), output, 0, expected) { r.onProgress(it, expected) }
                    } finally { output.fd.sync() }
                }
                if (bytes == 0L || r.sink.length() != bytes) throw IOException("Empty or incomplete media response")
                journal.update { it.copy(total = bytes, complete = true, copyIdentity = "progressive:$bytes", copiedBytes = bytes) }
                r.onHeaders(bytes, validator)
                r.onProgress(bytes, bytes)
                return
            }
        }
        val saved = cache.getCachedBytes(PROGRESSIVE_KEY, 0, C.LENGTH_UNSET.toLong())
        val legacyBytes = destinationLength
        if (saved == 0L && legacyBytes < r.item.downloadedBytes && legacyBytes == 0L) throw DownloadResumeException(
            "Recorded partial data is unavailable. Restore the download location or explicitly restart; progress was not reset.")
        val oldValidator = previousValidator
        val sourceIdentity = downloadDigest(r.item.sourceUrl)
        val hasPartial = saved > 0 || legacyBytes > 0
        DownloadEvidence.event(r.item, "partial-identity-check", mapOf("cachedBytes" to saved, "legacyBytes" to legacyBytes,
            "expectedBytes" to (expected ?: -1L), "previousBytes" to (total ?: -1L),
            "supportsRange" to if (supportsRanges) 1L else 0L, "previousValidator" to if (oldValidator != null) 1L else 0L,
            "currentValidator" to if (validator != null) 1L else 0L,
            "sameUrl" to if (journal.record.sourceIdentity == sourceIdentity) 1L else 0L), subsystem = "download-recovery")
        // Many direct-media servers implement exact ranges without ETag/Last-Modified.
        // Resume their *same checkpointed URL* by range and known length, without replaying
        // or hashing saved bytes. This is best effort: a same-size replacement at the same
        // URL cannot be detected without a server validator or the forbidden prefix reread.
        val sameUrlRangeResume = oldValidator == null && validator == null && supportsRanges &&
            total != null && expected == total && journal.record.sourceIdentity == sourceIdentity
        if (hasPartial && (total != null && expected != null && total != expected ||
                oldValidator != null && oldValidator != validator)) {
            throw DownloadResumeException("The selected file changed. Saved data was retained; choose a matching release or explicitly restart.")
        }
        if (hasPartial && oldValidator == null && !sameUrlRangeResume) {
            throw DownloadResumeException(
                "Cannot resume this partial safely: its original URL, known file size and byte-range support must match when the server has no ETag/Last-Modified. Saved data was kept; no full-file reread was performed.")
        }
        if (saved > 0 && journal.record.sourceIdentity.isNotEmpty() && journal.record.sourceIdentity != sourceIdentity &&
            (oldValidator == null || oldValidator != validator)) {
            throw DownloadResumeException("The source URL changed without a matching file validator. Saved data was kept; automatic unsafe resume was refused.")
        }
        val managedPrefix = total != null && journal.record.copyIdentity == "progressive:$total" &&
            journal.record.copiedBytes in 1..legacyBytes && legacyBytes <= total
        if (journal.record.copiedBytes > legacyBytes && journal.record.copyIdentity == "progressive:$total" &&
            !cache.isCached(PROGRESSIVE_KEY, legacyBytes, journal.record.copiedBytes - legacyBytes)) {
            throw DownloadResumeException("The saved destination was shortened. Restore it before resuming.")
        }
        if (legacyBytes > 0 && !managedPrefix && !cache.isCached(PROGRESSIVE_KEY, 0, legacyBytes)) {
            if ((!sameUrlRangeResume && (oldValidator == null || oldValidator != validator)) || expected != null && legacyBytes > expected!!) {
                throw DownloadResumeException("Cannot establish the identity of this older partial file without rereading it from origin. It was retained; choose the matching source or explicitly restart.")
            }
            // Import old small checkpoints only. Large, already validated destinations
            // are the authoritative prefix and do not need a second full local copy.
            if (legacyBytes < CloudStreamTransfer.CHUNK_SIZE * 2) importLocalPartial(r, cache, legacyBytes)
            if (expected != null) journal.update { it.copy(copyIdentity = "progressive:${expected}", copiedBytes = legacyBytes) }
        }
        DownloadEvidence.event(r.item, "partial-identity-accepted", mapOf("hasPartial" to if (hasPartial) 1L else 0L,
            "validatorPresent" to if (validator != null) 1L else 0L), subsystem = "download-recovery")
        journal.update { it.copy(sourceIdentity = sourceIdentity, total = expected, validator = validator,
            progressiveStrategy = if (plainOnly) "plain-get" else if (sameCheckpointUrl) it.progressiveStrategy else null) }
        r.onHeaders(expected, validator)
        var singleConnection = true
        val client = r.client.newBuilder().addInterceptor { chain ->
            val original = chain.request()
            // The cache can bound an upstream request at its next saved span even when
            // DataSpec is unbounded. Single mode uses open-ended HTTP ranges, closes the
            // response at the gap boundary and reads the next span locally. No replay of
            // the committed prefix, deletion of ahead spans or simultaneous sockets.
            val range = original.header("Range")?.let { Regex("bytes=(\\d+)-\\d*").matchEntire(it) }
            if (singleConnection && range != null) {
                val start = range.groupValues[1].toLong()
                val builder = original.newBuilder().removeHeader("Range").removeHeader("If-Range")
                if (start > 0L || !plainOnly) builder.header("Range", "bytes=$start-")
                chain.proceed(builder.build())
            } else chain.proceed(original)
        }.addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (response.isRedirect) return@addNetworkInterceptor response
            try {
                if (!response.isSuccessful) throw DownloadHttpException(response.code, downloadRetryAfter(response))
                val responseValidator = response.header("ETag")?.takeUnless { it.startsWith("W/") }
                    ?: response.header("Last-Modified")?.let { "last-modified:$it" }
                if (validator != null && responseValidator != validator) throw DownloadResumeException("The source file changed during download")
                val requested = chain.request().header("Range")?.let { Regex("""bytes=(\d+)-(\d*)""").matchEntire(it) }
                if (requested != null && requested.groupValues[1].toLong() > 0 && response.code != 206) {
                    throw DownloadRangeException("This source ignored the resume range. Saved data was kept; no whole-prefix network replay was attempted.")
                }
                if (requested != null && response.code == 206) {
                    val actual = Regex("""bytes (\d+)-(\d+)/(\d+)""").matchEntire(response.header("Content-Range").orEmpty())
                        ?: throw IOException("Invalid Content-Range")
                    if (actual.groupValues[1] != requested.groupValues[1] ||
                        actual.groupValues[2].toLong() < actual.groupValues[1].toLong() ||
                        actual.groupValues[2].toLong() >= actual.groupValues[3].toLong() ||
                        requested.groupValues[2].toLongOrNull()?.let { actual.groupValues[2].toLong() != minOf(it, actual.groupValues[3].toLong() - 1) } == true ||
                        expected != null && actual.groupValues[3].toLong() != expected) throw IOException("Source returned a different byte range")
                }
                response
            } catch (error: Exception) { response.close(); throw error }
        }.build()
        factory.setUpstreamDataSourceFactory(OkHttpDataSource.Factory(client).setDefaultRequestProperties(
            sourceHeaders(r) + (validator?.let {
                if (it.startsWith("last-modified:")) mapOf("If-Unmodified-Since" to it.removePrefix("last-modified:")) else mapOf("If-Match" to it)
            } ?: emptyMap())))
        r.onPhase(null)
        val retained = r.sink.length()
        if (retained > 0 && !supportsRanges && !cache.isCached(PROGRESSIVE_KEY, retained, (expected ?: retained) - retained)) {
            throw DownloadResumeException("This server does not support resume. Saved data was kept; no saved-prefix network replay was attempted.")
        }
        val size = expected
        val chunk = CloudStreamTransfer.CHUNK_SIZE
        val lanes = DownloadResourceBudget.runtimeLanes()
        val rolling = size != null && size >= chunk * 2
        val parallel = lanes > 1 && supportsRanges && rolling && size != null && size - retained > chunk &&
            journal.record.progressiveStrategy !in setOf("single-range", "plain-get")
        suspend fun runTransfer(startAt: Long, useRanges: Boolean): Long {
            singleConnection = !useRanges
            fun stream(start: Long, length: Long, local: Boolean = false): DataSourceInputStream {
                val spec = DataSpec.Builder().setUri(r.item.sourceUrl).setKey(PROGRESSIVE_KEY).setPosition(start)
                    .setLength(length).setFlags(DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build()
                return DataSourceInputStream((if (local) offline else factory).createDataSource(), spec)
            }
            if (size == startAt) return startAt
            return r.sink.open(append = startAt > 0).use { output ->
                var durable = startAt
                fun checkpoint(position: Long) {
                    if (!rolling || position - durable < chunk && position != size) return
                    // Never evict a byte until the contiguous destination AND journal are durable.
                    output.fd.sync()
                    journal.update { it.copy(copyIdentity = "progressive:$size", copiedBytes = position) }
                    durable = position
                    for (span in cache.getCachedSpans(PROGRESSIVE_KEY)) {
                        if (span.position + span.length > durable) break
                        cache.removeSpan(span)
                    }
                }
                val writer = ByteArray(128 * 1024)
                try {
                    if (useRanges) {
                        val end = requireNotNull(size)
                        DownloadEvidence.event(r.item, "range-window", mapOf("lanes" to lanes.toLong(),
                            "windowBytes" to chunk * lanes, "offset" to startAt))
                        val readers = java.util.concurrent.ArrayBlockingQueue<ByteArray>(lanes).apply {
                            repeat(lanes - 1) { add(ByteArray(128 * 1024)) }
                        }
                        transferRangeWindow(startAt, end, chunk, lanes,
                            load = { start, count ->
                                if (!cache.isCached(PROGRESSIVE_KEY, start, count)) {
                                    val reader = readers.remove()
                                    try {
                                        stream(start, count).use { copyDownloadStream(it, null, start, count, reader) }
                                    } finally { readers.add(reader) }
                                }
                                if (!cache.isCached(PROGRESSIVE_KEY, start, count)) throw IOException("Incomplete range in staging")
                            },
                            drain = { start, count, local ->
                                stream(start, count, local).use { input ->
                                    copyDownloadStream(input, output, start, count, writer) { r.onProgress(it, size) }
                                }
                                checkpoint(start + count)
                            })
                        end
                    } else {
                        // An unbounded DataSpec permits open-ended HTTP ranges on restricted servers.
                        stream(startAt, C.LENGTH_UNSET.toLong()).use { input ->
                            copyDownloadStream(input, output, startAt, size?.minus(startAt), writer) { written ->
                                r.onProgress(written, size)
                                checkpoint(written)
                            }
                        }
                    }
                } finally { output.fd.sync() }
            }
        }
        downloadDiagnostic("strategy", "mode=${if (parallel) "parallel" else if (plainOnly) "plain-get" else "single-range"} offset=$retained total=$expected")
        val bytes = try { runTransfer(retained, parallel) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            val causes = generateSequence<Throwable>(error) { it.cause }.toList()
            // Never turn identity changes or disk/permission failures into a redownload.
            if (error.isLocalDownloadFailure() || error is DownloadPreferenceException) throw error
            if (causes.any { it is DownloadResumeException && it !is DownloadRangeException }) throw error
            val http = causes.filterIsInstance<DownloadHttpException>().firstOrNull()
            if (http != null && http.statusCode !in setOf(403, 408, 416, 429, 500, 502, 503, 504)) throw error
            if (error is java.io.FileNotFoundException) throw error
            val committed = r.sink.length()
            val noSavedBytes = committed == 0L && cache.getCachedBytes(PROGRESSIVE_KEY, 0, C.LENGTH_UNSET.toLong()) == 0L
            val rangeRejected = http?.statusCode in setOf(403, 416) || causes.any { it is DownloadRangeException }
            if (!parallel && (plainOnly || !noSavedBytes || !rangeRejected)) throw error
            downloadDiagnostic("fallback", "from=${if (parallel) "parallel" else "single-range"} to=single offset=$committed status=${http?.statusCode} kind=${error.javaClass.simpleName}")
            r.onPhase("Server limited parallel connections · continuing with one connection…")
            // All sibling workers have been cancelled/joined by coroutineScope before this point.
            // The cache retains out-of-order spans; the sink is only the contiguous committed prefix.
            // No deletion, prefix reread, or per-file/global admission lock is introduced.
            if (http?.statusCode == 429 || http?.statusCode == 503) {
                val wait = http.retryAfterMs ?: 2000L
                if (wait > 60_000L) throw error // outer Android retry owns long server cooldowns
                delay(wait)
            }
            if (noSavedBytes && rangeRejected) plainOnly = true
            journal.update { it.copy(progressiveStrategy = if (plainOnly) "plain-get" else "single-range") }
            runTransfer(committed, false)
        }
        if (bytes <= 0L || expected != null && bytes != expected || r.sink.length() != bytes) throw IOException("CloudStream transfer length mismatch; saved data retained")
        journal.update { it.copy(total = bytes, complete = true, copyIdentity = "progressive:$bytes", copiedBytes = bytes) }
        r.onHeaders(bytes, validator)
        r.onProgress(bytes, bytes)
    }

    private suspend fun appendContinuation(
        r: DownloadExecution, journal: Media3DownloadJournal, input: InputStream,
        offset: Long, total: Long?, validator: String?,
    ) {
        currentCoroutineContext().ensureActive()
        if (r.sink.length() != offset) throw DownloadResumeException("The saved file changed during resume")
        val bytes = r.sink.open(append = true).use { output ->
            try {
                copyDownloadStream(input, output, offset, total?.minus(offset)) { r.onProgress(it, total) }
            } finally { output.fd.sync() }
        }
        if (bytes <= 0L || r.sink.length() != bytes) throw IOException("Incomplete continuation")
        journal.update { it.copy(total = bytes, validator = validator, sourceIdentity = downloadDigest(r.item.sourceUrl),
            complete = true, copyIdentity = "progressive:$bytes", copiedBytes = bytes) }
        r.onHeaders(bytes, validator)
        r.onProgress(bytes, bytes)
        DownloadEvidence.event(r.item, "continuation-complete", mapOf("savedBytes" to offset, "total" to bytes))
    }

    private suspend fun saveProgressive(r: DownloadExecution, offline: CacheDataSource.Factory, size: Long, journal: Media3DownloadJournal) {
        copyManagedDownloadOutput(r, journal, size, "progressive:$size") { offset ->
            DataSourceInputStream(offline.createDataSource(), DataSpec.Builder().setUri(r.item.sourceUrl)
                .setKey(PROGRESSIVE_KEY).setPosition(offset).setLength(size - offset).build())
        }
    }

    /** One-time local migration only, protected by the original queue validator. No remote replay. */
    private suspend fun importLocalPartial(r: DownloadExecution, cache: SimpleCache, size: Long) {
        r.onPhase("Importing existing local partial…")
        r.sink.input().use { input ->
            val buffer = ByteArray(128 * 1024)
            var position = 0L
            while (position < size) {
                currentCoroutineContext().ensureActive()
                val cached = cache.getCachedLength(PROGRESSIVE_KEY, position, size - position)
                if (cached > 0) {
                    var remaining = cached
                    while (remaining > 0) {
                        val skipped = input.skip(remaining)
                        if (skipped <= 0) throw IOException("Existing local partial is shorter than recorded")
                        remaining -= skipped
                    }
                    position += cached
                } else {
                    val length = -cached
                    val hole = cache.startReadWriteNonBlocking(PROGRESSIVE_KEY, position, length)
                        ?: throw IOException("Local partial cache is busy")
                    try {
                        val target = CacheDataSink(cache, 2L * 1024 * 1024)
                        target.open(DataSpec.Builder().setUri(r.item.sourceUrl).setKey(PROGRESSIVE_KEY)
                            .setPosition(position).setLength(length).setFlags(DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build())
                        try {
                            var remaining = length
                            while (remaining > 0) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                                if (count <= 0) throw IOException("Existing local partial is shorter than recorded")
                                target.write(buffer, 0, count); remaining -= count; position += count
                                r.onPhase("Importing existing local partial · ${formatBytes(position)} / ${formatBytes(size)}")
                            }
                        } finally { target.close() }
                    } finally { cache.releaseHoleSpan(hole) }
                }
            }
        }
    }

    private suspend fun transferPaired(r: DownloadExecution, folder: File, journal: Media3DownloadJournal) {
        val tracks = listOf(r.item.sourceUrl to "video", requireNotNull(r.item.sourceAudioUrl) to "audio")
        val files = mutableListOf<File>()
        for ((url, role) in tracks) {
            val file = File(folder, "$role.track")
            val child = r.item.copy(id = r.item.id + ":" + role, fileName = r.item.fileName + "." + role,
                sourceUrl = url, sourceAudioUrl = null, streamFormat = null, downloadedBytes = 0, totalBytes = null)
            r.onPhase("Downloading separate $role track")
            // The parent owns call cancellation, cookies, diagnostics and host budgets.
            // Decorating a child twice could deadlock a pair of three-range transfers.
            CloudStreamDownloadBackend(context, File(folder, "tracks")).execute(r.copy(item = child,
                sink = FileDownloadSink(file), validator = null,
                onHeaders = { _, _ -> r.onHeaders(null, null) }, onProgress = { bytes, _ ->
                    r.onProgress(files.sumOf { it.length() } + bytes, null)
                }))
            files += file
        }
        val output = File(folder, "export.mp4")
        if (journal.record.outputSize == 0L || !output.isFile || output.length() != journal.record.outputSize) {
            r.onPhase("Merging video and audio · offline mux")
            muxDownloadTracks(files, output, separateAudio = true)
            verifyOfflineContainer(output, requireVideo = true, requireAudio = true, diagnosticItem = r.item)
            journal.update { it.copy(outputHash = null, outputSize = output.length(), complete = true) }
        }
        copyManagedDownloadOutput(r, journal, output.length(), "paired:${output.length()}:${output.lastModified()}") { offset ->
            output.inputStream().apply { channel.position(offset) }
        }
    }
}
