@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.downloads

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.StreamKey
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.exoplayer.dash.DashUtil
import androidx.media3.exoplayer.dash.DashWrappingSegmentIndex
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import com.nuvio.app.thirdparty.cloudstream.CloudStreamTransfer
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Manifest/track parsing and cache storage are Media3 utilities, NOT Media3 transfer engines.
 * Every media-resource request is executed by the CloudStream fork's parallel index workers.
 * DASH is an explicit adapter extension; upstream CloudStream does not download DASH.
 */
internal suspend fun downloadCloudStreamAdaptiveResources(
    execution: DownloadExecution,
    item: MediaItem,
    keys: List<StreamKey>,
    dash: Boolean,
    factory: CacheDataSource.Factory,
    cache: SimpleCache,
    manifestFactory: CacheDataSource.Factory = factory,
) {
    // Deduplicate while planning, rather than retaining both a large list and a copy.
    val resources = LinkedHashMap<List<Any?>, DataSpec>()
    val tracks = mutableListOf<SampledTrack>()
    val samples = java.util.IdentityHashMap<DataSpec, Pair<SampledTrack, Long>>()
    var aggregate: Long? = null
    fun report() {
        val estimate = synchronized(tracks) {
            val sizes = tracks.mapNotNull { it.estimate() }
            if (sizes.size == tracks.size && sizes.isNotEmpty()) sizes.sum() else aggregate
        }
        execution.onEstimate(estimate)
        execution.onProgress(cache.cacheSpace, null)
    }
    fun addResource(resource: DataSpec, track: SampledTrack? = null, us: Long = 0) {
        val cacheKey = requireNotNull(factory.cacheKeyFactory).buildCacheKey(resource)
        val identity = listOf(cacheKey, resource.position, resource.length)
        if (identity !in resources && resources.size >= 100_000) {
            throw DownloadResumeException("Adaptive resource plan exceeds safety limit")
        }
        if (resources.putIfAbsent(identity, resource) == null && track != null && us > 0) samples[resource] = track to us
    }
    fun spec(uri: Uri, position: Long = 0, length: Long = C.LENGTH_UNSET.toLong()) =
        DataSpec.Builder().setUri(uri).setPosition(position).setLength(length)
            .setFlags(DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build()
    suspend fun manifest(uri: Uri) = cachedAdaptiveManifest(uri, manifestFactory)
    val mainUri = requireNotNull(item.localConfiguration).uri
    val (base, bytes) = manifest(mainUri)
    if (dash) {
        val parsed = DashManifestParser().parse(base, bytes.inputStream())
        val mpd = if (keys.isEmpty()) parsed else parsed.copy(keys)
        if (mpd.dynamic || mpd.periodCount < 1) throw DownloadResumeException("Live DASH cannot be downloaded")
        for (periodIndex in 0 until mpd.periodCount) {
            val duration = mpd.getPeriodDurationUs(periodIndex)
            for (set in mpd.getPeriod(periodIndex).adaptationSets) for (rep in set.representations) {
                currentCoroutineContext().ensureActive()
                if (rep.format.drmInitData != null) throw DownloadResumeException("DRM downloads are not supported")
                val origin = rep.baseUrls.firstOrNull()?.url ?: throw IOException("Missing DASH base URL")
                val track = SampledTrack(duration, advertisedBytes(duration, rep.format.bitrate.toLong()))
                tracks.add(track)
                fun add(range: androidx.media3.exoplayer.dash.manifest.RangedUri, us: Long = 0) {
                    addResource(spec(range.resolveUri(origin), range.start, range.length).buildUpon()
                        .setKey(DashUtil.resolveCacheKey(rep, range)).build(), track, us)
                }
                rep.initializationUri?.let(::add)
                rep.indexUri?.let(::add)
                val index = rep.index ?: factory.createDataSource().let { source ->
                    try { DashUtil.loadChunkIndex(source, set.type, rep)?.let { DashWrappingSegmentIndex(it, rep.presentationTimeOffsetUs) } }
                    finally { source.close() }
                } ?: throw DownloadResumeException("DASH segment index is unavailable; saved data retained")
                val count = index.getSegmentCount(duration)
                if (count !in 1..100_000L) throw DownloadResumeException("Unbounded or oversized DASH segment index")
                for (number in index.firstSegmentNum until index.firstSegmentNum + count) add(index.getSegmentUrl(number), index.getDurationUs(number, duration))
            }
        }
    } else {
        val parsed = HlsPlaylistParser().parse(base, bytes.inputStream())
        val playlist = if (keys.isEmpty()) parsed else parsed.copy(keys)
        val urls = if (playlist is HlsMultivariantPlaylist) playlist.mediaPlaylistUrls else listOf(base)
        for (url in urls) {
            val (childBase, childBytes) = if (url == base) base to bytes else manifest(url)
            val media = (if (parsed is HlsMultivariantPlaylist) HlsPlaylistParser(parsed, null) else HlsPlaylistParser())
                .parse(childBase, childBytes.inputStream()) as? HlsMediaPlaylist
                ?: throw DownloadResumeException("Expected a finite HLS media playlist")
            if (!media.hasEndTag || media.segments.isEmpty() || media.segments.any { it.hasGapTag } || media.protectionSchemes != null) {
                throw DownloadResumeException("Incomplete, live or DRM HLS cannot be saved")
            }
            if (media.segments.size > 100_000) throw DownloadResumeException("HLS playlist exceeds safety limit")
            // HLS BANDWIDTH includes the associated audio rendition.
            val variant = (playlist as? HlsMultivariantPlaylist)?.variants?.firstOrNull { it.url == url }
            if (variant != null) aggregate = advertisedBytes(media.durationUs, variant.format.bitrate.toLong())
            val track = SampledTrack(media.durationUs, if (urls.size == 1) aggregate else null)
            tracks.add(track)
            fun add(segment: HlsMediaPlaylist.Segment) {
                segment.fullSegmentEncryptionKeyUri?.let { addResource(spec(UriUtil.resolveToUri(media.baseUri, it))) }
                addResource(spec(UriUtil.resolveToUri(media.baseUri, segment.url), segment.byteRangeOffset, segment.byteRangeLength), track, segment.durationUs)
            }
            media.segments.forEach { segment -> segment.initializationSegment?.let(::add); add(segment) }
        }
    }
    val unique = resources.values.toList().also { resources.clear() }
    val lastReport = AtomicLong()
    val cap = execution.item.recoveryFilters.maximumSizeMb?.times(1_000_000L)
    val consumed = AtomicLong(cache.cacheSpace)
    report()
    val lanes = DownloadResourceBudget.transferLanes()
    // One reusable read buffer per concurrent segment, including after a failed request.
    val buffers = java.util.concurrent.ArrayBlockingQueue<ByteArray>(lanes).apply {
        repeat(minOf(lanes, unique.size)) { add(ByteArray(64 * 1024)) }
    }
    CloudStreamTransfer.downloadSegments(unique.size, parallelConnections = lanes) { index ->
        val resource = unique[index]
        val key = requireNotNull(factory.cacheKeyFactory).buildCacheKey(resource)
        val knownEnd = if (resource.length >= 0) resource.position + resource.length
            else ContentMetadata.getContentLength(cache.getContentMetadata(key)).takeIf { it >= 0 }
        if (knownEnd != null && knownEnd <= resource.position) throw IOException("Empty adaptive resource")
        var retries = 0
        var position = resource.position
        while (knownEnd == null || position < knownEnd) {
            currentCoroutineContext().ensureActive()
            val remaining = knownEnd?.minus(position) ?: Long.MAX_VALUE
            val cached = cache.getCachedLength(key, position, remaining)
            if (cached == 0L) throw IOException("Adaptive cache made no progress")
            if (cached > 0) {
                // Metadata-only skip: never reread completed media segments as a verification step.
                position += cached
                continue
            }
            val length = if (knownEnd == null && cached == -Long.MAX_VALUE) C.LENGTH_UNSET.toLong() else -cached
            val hole = resource.buildUpon().setPosition(position).setLength(length).build()
            val buffer = buffers.remove()
            try {
                DataSourceInputStream(factory.createDataSource(), hole).use { input ->
                    var read = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) throw IOException("Adaptive resource stalled")
                        read += count
                        if (cap != null && consumed.addAndGet(count.toLong()) > cap) {
                            throw DownloadPreferenceException("Download exceeds selected size limit")
                        }
                        val now = android.os.SystemClock.elapsedRealtime()
                        val previous = lastReport.get()
                        if (now - previous >= 300 && lastReport.compareAndSet(previous, now)) report()
                    }
                    if (read == 0L || length >= 0 && read != length) throw IOException("Truncated adaptive segment; saved data retained")
                    position += read
                }
            } catch (failure: IOException) {
                currentCoroutineContext().ensureActive()
                val causes = generateSequence<Throwable>(failure) { it.cause }.toList()
                val http = causes.filterIsInstance<DownloadHttpException>().firstOrNull()
                if (failure.isLocalDownloadFailure() || causes.any { it is DownloadResumeException || it is DownloadPreferenceException } ||
                    http != null && (http.statusCode !in setOf(408, 500, 502, 503, 504) || http.retryAfterMs != null) ||
                    retries >= 2) throw failure
                retries++
                com.nuvio.app.core.diagnostics.DownloadEvidence.event(execution.item, "segment-retry",
                    mapOf("index" to index.toLong(), "attempt" to retries.toLong(),
                        "status" to (http?.statusCode ?: -1).toLong(), "offset" to position),
                    code = if (dash) "dash" else "hls", subsystem = "download-recovery")
                kotlinx.coroutines.delay(500L * retries)
                // Re-query the cache for this hole. Completed siblings stay untouched.
                continue
            } finally {
                buffers.add(buffer)
            }
            if (length == C.LENGTH_UNSET.toLong()) break
        }
        val bytes = position - resource.position
        if (bytes <= 0 || !cache.isCached(key, resource.position, bytes)) {
            throw IOException("Adaptive resource was not fully saved")
        }
        samples[resource]?.let { (track, us) -> synchronized(tracks) { track.add(us, bytes) } }
    }
    report()
}

/**
 * Fetch a fresh bounded manifest once per plan, including the final redirected base.
 * The segment planner and the offline exporter subsequently read that exact snapshot.
 */
internal suspend fun cachedAdaptiveManifest(
    uri: Uri,
    factory: CacheDataSource.Factory,
    refresh: SimpleCache? = null,
): Pair<Uri, ByteArray> {
    currentCoroutineContext().ensureActive()
    val spec = DataSpec.Builder().setUri(uri).build()
    if (refresh != null) {
        val key = requireNotNull(factory.cacheKeyFactory).buildCacheKey(spec)
        refresh.removeResource(key)
        refresh.applyContentMetadataMutations(key, ContentMetadataMutations()
            .remove(ContentMetadata.KEY_CONTENT_LENGTH).remove(ContentMetadata.KEY_REDIRECTED_URI))
    }
    val source = factory.createDataSource()
    return DataSourceInputStream(source, spec).use { input ->
        input.open()
        val base = source.uri ?: uri
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > 2 * 1024 * 1024) throw DownloadResumeException("Adaptive manifest exceeds safety limit")
            output.write(buffer, 0, count)
        }
        if (output.size() == 0) throw IOException("Empty adaptive manifest")
        base to output.toByteArray()
    }
}
