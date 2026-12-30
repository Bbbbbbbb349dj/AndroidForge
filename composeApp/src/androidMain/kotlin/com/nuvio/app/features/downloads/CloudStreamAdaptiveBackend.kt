@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.downloads

import com.nuvio.app.core.diagnostics.DownloadEvidence

import android.content.Context
import android.media.MediaExtractor
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.StreamKey
import androidx.media3.common.util.Clock
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.transformer.*
import java.io.File
import java.io.IOException
import kotlinx.coroutines.*

/** CloudStream transfer workers followed by offline-only export. No playback engine changes. */
internal suspend fun transferCloudStreamAdaptive(context: Context, r: DownloadExecution, folder: File,
    cache: SimpleCache, factory: CacheDataSource.Factory, offline: CacheDataSource.Factory,
    journal: Media3DownloadJournal) {
    val manifests = linkedMapOf<String, String>()
    suspend fun manifest(url: String): Pair<Uri, ByteArray> {
        currentCoroutineContext().ensureActive()
        DownloadEvidence.event(r.item, "manifest-request", severity = "DEBUG")
        return r.client.newCall(buildDownloadRequest(url, r.item.sourceHeaders)).execute().use { response ->
            if (!response.isSuccessful) throw DownloadHttpException(response.code)
            val body = response.body ?: throw IOException("Empty manifest")
            val source = body.source()
            source.request(2L * 1024 * 1024 + 1)
            if (source.buffer.size > 2L * 1024 * 1024) throw IOException("Manifest exceeds safety limit")
            val bytes = source.readByteArray()
            DownloadEvidence.event(r.item, "manifest-received", mapOf("bytes" to bytes.size.toLong(), "status" to response.code.toLong()), "DEBUG")
            val normalized = bytes.toString(Charsets.UTF_8).replace(
                Regex("""([?&](?:token|expires|signature|sig|policy|key-pair-id|auth|hdnts|x-amz-[a-z-]+|x-goog-[a-z-]+)=)[^&"\s<>]+""", RegexOption.IGNORE_CASE), "$1<auth>")
            manifests[downloadDigest(canonicalDownloadUri(url))] = downloadDigest(normalized)
            Uri.parse(response.request.url.toString()) to bytes
        }
    }
    r.onPhase("Connecting · identifying exact adaptive tracks")
    val isDash = r.item.streamFormat == "dash" || r.item.sourceUrl.substringBefore('?').endsWith(".mpd", true)
    val isHls = r.item.streamFormat == "hls" || r.item.sourceUrl.substringBefore('?').endsWith(".m3u8", true)
    // Separate progressive tracks also use the persistent Media3 cache, then local muxing.
    if (!isHls && !isDash) throw DownloadResumeException("Separate progressive video/audio migration is not enabled yet; saved files were kept")
    val keys = mutableListOf<StreamKey>()
    val cachedPlan = journal.record.complete && journal.record.adaptiveMime != null
    if (cachedPlan) {
        journal.record.streamKeys.forEach { encoded -> val parts = encoded.split(',').map(String::toInt); keys += StreamKey(parts[0], parts[1], parts[2]) }
    } else {
    val (base, bytes) = manifest(r.item.sourceUrl)
    if (isDash) {
        val mpd = DashManifestParser().parse(base, bytes.inputStream())
        DownloadEvidence.event(r.item, "dash-manifest-parsed", mapOf("periods" to mpd.periodCount.toLong(), "dynamic" to if (mpd.dynamic) 1L else 0L))
        if (mpd.dynamic || mpd.periodCount < 1) throw DownloadResumeException("Live DASH cannot be saved as a complete offline movie")
        for (periodIndex in 0 until mpd.periodCount) {
            val period = mpd.getPeriod(periodIndex)
            for (type in listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO)) {
                val candidates = period.adaptationSets.withIndex().filter { it.value.type == type }.flatMap { set ->
                    set.value.representations.withIndex().map { rep -> Triple(set.index, rep.index, rep.value) }
                }.filter { (_, _, rep) ->
                    if (type == C.TRACK_TYPE_VIDEO) (r.item.selectedVideoRepresentation == null || rep.format.id == r.item.selectedVideoRepresentation) &&
                        (r.item.selectedVideoHeight == null || rep.format.height == r.item.selectedVideoHeight)
                    else r.item.selectedAudioLanguage == null || rep.format.language.equals(r.item.selectedAudioLanguage, true)
                }
                if (candidates.isEmpty() && type == C.TRACK_TYPE_AUDIO) continue
                if (candidates.size != 1) throw DownloadResumeException("Cannot identify the exact selected DASH quality/audio track")
                val (set, rep, representation) = candidates.single()
                if (representation.format.drmInitData != null) throw DownloadResumeException("DRM downloads are not supported")
                keys += StreamKey(periodIndex, set, rep)
                DownloadEvidence.event(r.item, "dash-track-selected", mapOf("height" to representation.format.height.toLong(),
                    "width" to representation.format.width.toLong(), "period" to periodIndex.toLong(), "type" to type.toLong()))
            }
        }
    } else {
        when (val playlist = HlsPlaylistParser().parse(base, bytes.inputStream())) {
            is HlsMultivariantPlaylist -> {
                if (playlist.sessionKeyDrmInitData.isNotEmpty()) throw DownloadResumeException("DRM downloads are not supported")
                val variants = playlist.variants.withIndex().filter { (_, variant) ->
                    (r.item.selectedVideoRepresentation == null || variant.format.id == r.item.selectedVideoRepresentation) &&
                        (r.item.selectedVideoHeight == null || variant.format.height == r.item.selectedVideoHeight)
                }
                if (variants.size != 1) throw DownloadResumeException("Cannot identify the exact selected HLS quality")
                val variant = variants.single()
                DownloadEvidence.event(r.item, "hls-variant-selected", mapOf("availableVariants" to playlist.variants.size.toLong(),
                    "selectedHeight" to variant.value.format.height.toLong(), "selectedWidth" to variant.value.format.width.toLong(),
                    "requestedHeight" to (r.item.selectedVideoHeight ?: -1).toLong()))
                keys += StreamKey(0, variant.index)
                val audios = playlist.audios.withIndex().filter { (_, audio) -> audio.groupId == variant.value.audioGroupId && audio.url != null &&
                    (r.item.selectedAudioLanguage == null || audio.format.language.equals(r.item.selectedAudioLanguage, true)) }
                if (audios.size > 1) throw DownloadResumeException("Cannot identify the exact selected HLS audio track")
                val childUrls = listOf(variant.value.url.toString()) + audios.map { it.value.url.toString() }
                audios.forEach { keys += StreamKey(1, it.index) }
                DownloadEvidence.event(r.item, "hls-audio-selected", mapOf("availableAudio" to playlist.audios.size.toLong(), "selectedAudio" to audios.size.toLong()))
                for (childUrl in childUrls) {
                    val (uri, child) = manifest(childUrl)
                    validateOfflinePlaylist(HlsPlaylistParser().parse(uri, child.inputStream()) as? HlsMediaPlaylist)
                }
            }
            is HlsMediaPlaylist -> validateOfflinePlaylist(playlist)
        }
    }
    val previous = journal.record.manifests
    if (previous.isNotEmpty() && previous != manifests) throw DownloadResumeException(
        "Adaptive playlist changed. Saved segments were kept; a different release was not substituted.")
    // Refresh only manifest resources (which can contain expired signed URLs), never completed media segments.
    manifests.keys.forEach { key -> cache.getCachedSpans(key).toList().forEach(cache::removeSpan) }
    journal.update { it.copy(manifests = manifests, adaptiveMime = if (isDash) MimeTypes.APPLICATION_MPD else MimeTypes.APPLICATION_M3U8,
        streamKeys = keys.map { key -> "${key.periodIndex},${key.groupIndex},${key.streamIndex}" }) }
    }
    val mediaItem = MediaItem.Builder().setUri(r.item.sourceUrl)
        .setMimeType(if (isDash) MimeTypes.APPLICATION_MPD else MimeTypes.APPLICATION_M3U8)
        .setStreamKeys(keys).build()
        DownloadEvidence.event(r.item, "adaptive-plan", mapOf("tracks" to keys.size.toLong(), "cachedPlan" to if (cachedPlan) 1L else 0L), code = if (isDash) "dash" else "hls")
        if (!journal.record.complete) {
            r.onPhase(null)
            downloadCloudStreamAdaptiveResources(r, mediaItem, keys, isDash, factory, cache)
            journal.update { it.copy(complete = true) }
            DownloadEvidence.event(r.item, "adaptive-resources-complete")
        }
        val output = File(folder, "export.mp4")
        r.onPhase("Merging video and audio · preparing offline file")
        if (!output.isFile || journal.record.outputSize <= 0 || output.length() != journal.record.outputSize) {
            exportCachedMedia(context, mediaItem, offline, output)
            currentCoroutineContext().ensureActive()
            verifyOfflineContainer(output, diagnosticItem = r.item)
            DownloadEvidence.event(r.item, "adaptive-remux-complete", mapOf("bytes" to output.length()), subsystem = "file-validation")
            journal.update { it.copy(outputHash = null, outputSize = output.length()) }
        }
        copyManagedDownloadOutput(r, journal, output.length(), "adaptive:${output.length()}:${output.lastModified()}") { offset ->
            output.inputStream().apply { channel.position(offset) }
        }
}

private fun validateOfflinePlaylist(playlist: HlsMediaPlaylist?) {
    if (playlist == null || !playlist.hasEndTag || playlist.segments.isEmpty()) throw DownloadResumeException("Live or incomplete HLS cannot be marked complete")
    if (playlist.protectionSchemes != null) throw DownloadResumeException("DRM downloads are not supported")
    if (playlist.segments.any { it.hasGapTag }) throw DownloadResumeException("HLS contains a declared missing segment; choose a complete release")
}

private suspend fun exportCachedMedia(context: Context, item: MediaItem, offline: CacheDataSource.Factory,
    output: File) = withContext(Dispatchers.Main.immediate) {
    // This is disposable export staging, never the user's saved file or committed segments.
    output.delete()
    val done = CompletableDeferred<Unit>()
    val factory = ExoPlayerAssetLoader.Factory(context, DefaultDecoderFactory.Builder(context).build(), Clock.DEFAULT,
        DefaultMediaSourceFactory(offline))
    val transformer = Transformer.Builder(context).setAssetLoaderFactory(factory)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) { done.complete(Unit) }
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                done.completeExceptionally(IOException("Offline export failed; downloaded segments were kept", exportException))
            }
        }).build()
    try {
        val composition = Composition.Builder(EditedMediaItemSequence(EditedMediaItem.Builder(item).build()))
            .setTransmuxVideo(true).setTransmuxAudio(true).build()
        transformer.start(composition, output.path)
        var lastSize = 0L; var lastProgress = -1; var changedAt = android.os.SystemClock.elapsedRealtime()
        while (!done.isCompleted) {
            delay(1_000)
            val progress = ProgressHolder(); transformer.getProgress(progress)
            val size = output.length(); val now = android.os.SystemClock.elapsedRealtime()
            if (size != lastSize || progress.progress != lastProgress) { changedAt = now; lastSize = size; lastProgress = progress.progress }
            if (now - changedAt > 120_000L) throw IOException("Offline merge stopped making progress; cached segments were kept")
        }
        done.await()
    } finally { transformer.cancel() }
}

internal fun verifyOfflineContainer(file: File, requireVideo: Boolean = false, requireAudio: Boolean = false, diagnosticItem: DownloadItem? = null) =
    inspectOfflineContainer(requireVideo, requireAudio, diagnosticItem) { it.setDataSource(file.path) }
internal fun verifyOfflineContainer(context: Context, uri: Uri, diagnosticItem: DownloadItem? = null) = inspectOfflineContainer(requireVideo = true, diagnosticItem = diagnosticItem) { it.setDataSource(context, uri, emptyMap()) }
private fun inspectOfflineContainer(requireVideo: Boolean = false, requireAudio: Boolean = false, diagnosticItem: DownloadItem? = null, open: (MediaExtractor) -> Unit): OfflineMediaFacts {
    val extractor = MediaExtractor()
    try {
        open(extractor)
        if (extractor.trackCount == 0) throw IOException("Offline file contains no playable tracks")
        // Inspect the extractor's first sample size without allocating a 16 MiB Java buffer.
        // This establishes demux readability, not codec decoding or full playback.
        var sampleBuffer: java.nio.ByteBuffer? = null
        var readable = false
        var video = false
        var audio = false
        var videoCount = 0; var audioCount = 0; var subtitleCount = 0
        var width: Int? = null; var height: Int? = null
        var videoMime: String? = null; var audioMime: String? = null
        var durationMs: Long? = null
        val audioLanguages = linkedSetOf<String>()
        for (index in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
            fun number(key: String): Long = runCatching { format.getInteger(key).toLong() }.getOrDefault(-1L)
            val kind = when {
                mime.startsWith("video/") -> "video".also { videoCount++ }
                mime.startsWith("audio/") -> "audio".also { audioCount++ }
                mime.startsWith("text/") || mime.contains("subtitle") || mime.contains("subrip") -> "subtitle".also { subtitleCount++ }
                else -> "other"
            }
            if (kind == "video" && width == null) {
                width = number(android.media.MediaFormat.KEY_WIDTH).toInt().takeIf { it > 0 }
                height = number(android.media.MediaFormat.KEY_HEIGHT).toInt().takeIf { it > 0 }
                videoMime = mime
                durationMs = runCatching { format.getLong(android.media.MediaFormat.KEY_DURATION) / 1000 }.getOrNull()?.takeIf { it > 0 }
            }
            if (kind == "audio") {
                if (audioMime == null) audioMime = mime
                runCatching { format.getString(android.media.MediaFormat.KEY_LANGUAGE) }.getOrNull()
                    ?.let { com.nuvio.app.features.player.normalizeLanguageCode(it) }?.let(audioLanguages::add)
            }
            diagnosticItem?.let { item -> DownloadEvidence.event(item, "container-track", mapOf("index" to index.toLong(),
                "width" to number(android.media.MediaFormat.KEY_WIDTH), "height" to number(android.media.MediaFormat.KEY_HEIGHT),
                "channels" to number(android.media.MediaFormat.KEY_CHANNEL_COUNT), "sampleRate" to number(android.media.MediaFormat.KEY_SAMPLE_RATE)),
                code = kind, subsystem = "media-assets") }
            if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                extractor.selectTrack(index)
                val sampleSize = if (android.os.Build.VERSION.SDK_INT >= 28) extractor.sampleSize else 16L * 1024 * 1024
                if (sampleSize !in 1L..16L * 1024 * 1024) throw IOException("Offline first sample is empty or exceeds inspection limit")
                val buffer = sampleBuffer?.takeIf { it.capacity() >= sampleSize } ?:
                    java.nio.ByteBuffer.allocateDirect(sampleSize.toInt()).also { sampleBuffer = it }
                buffer.clear()
                val read = extractor.readSampleData(buffer, 0)
                if (read <= 0 || (android.os.Build.VERSION.SDK_INT >= 28 && read != sampleSize.toInt())) {
                    throw IOException("Offline file has an unreadable audio/video sample")
                }
                readable = true
                if (mime.startsWith("video/")) video = true
                if (mime.startsWith("audio/")) audio = true
                extractor.unselectTrack(index)
            }
        }
        if (!readable || requireVideo && !video || requireAudio && !audio) throw IOException("Offline file is missing a required readable audio/video track")
        diagnosticItem?.let { item -> DownloadEvidence.event(item, "container-validation-passed", mapOf(
            "videoTracks" to videoCount.toLong(), "audioTracks" to audioCount.toLong(), "subtitleTracks" to subtitleCount.toLong()),
            subsystem = "file-validation") }
        return OfflineMediaFacts(width, height, videoMime, audioMime, audioLanguages.toList(), durationMs, subtitleCount)
    } catch (error: Exception) {
        diagnosticItem?.let { DownloadEvidence.event(it, "container-validation-failed", severity = "WARN", code = error.javaClass.simpleName, subsystem = "file-validation") }
        throw error
    } finally { extractor.release() }
}
