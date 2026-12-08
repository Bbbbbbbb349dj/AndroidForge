@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.downloads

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
import androidx.media3.exoplayer.dash.offline.DashDownloader
import androidx.media3.exoplayer.hls.offline.HlsDownloader
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.transformer.*
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.*

/** Actual Media3 segment downloaders, followed by offline-only Media3 export. No network in finalization. */
internal suspend fun transferMedia3Adaptive(context: Context, r: DownloadExecution, folder: File,
    cache: SimpleCache, factory: CacheDataSource.Factory, offline: CacheDataSource.Factory,
    journal: Media3DownloadJournal) {
    val manifests = linkedMapOf<String, String>()
    suspend fun manifest(url: String): Pair<Uri, ByteArray> {
        currentCoroutineContext().ensureActive()
        return r.client.newCall(buildDownloadRequest(url, r.item.sourceHeaders)).execute().use { response ->
            if (!response.isSuccessful) throw DownloadHttpException(response.code)
            val body = response.body ?: throw IOException("Empty manifest")
            val source = body.source()
            source.request(2L * 1024 * 1024 + 1)
            if (source.buffer.size > 2L * 1024 * 1024) throw IOException("Manifest exceeds safety limit")
            val bytes = source.readByteArray()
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
                keys += StreamKey(0, variant.index)
                val audios = playlist.audios.withIndex().filter { (_, audio) -> audio.groupId == variant.value.audioGroupId && audio.url != null &&
                    (r.item.selectedAudioLanguage == null || audio.format.language.equals(r.item.selectedAudioLanguage, true)) }
                if (audios.size > 1) throw DownloadResumeException("Cannot identify the exact selected HLS audio track")
                val childUrls = listOf(variant.value.url.toString()) + audios.map { it.value.url.toString() }
                audios.forEach { keys += StreamKey(1, it.index) }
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
    val executor = Executors.newFixedThreadPool(if (downloadPlaybackBusy()) 1 else 2) { task ->
        Thread(task, "media3-download-segment").apply { isDaemon = true }
    }
    try {
        if (!journal.record.complete) {
            val downloader: Downloader = if (isDash) DashDownloader.Factory(factory).setExecutor(executor).create(mediaItem)
                else HlsDownloader.Factory(factory).setExecutor(executor).create(mediaItem)
            r.onPhase(null)
            // Media3 reports total only when known. Never turn segment count into an invented byte total.
            coroutineScope {
                val work = async(Dispatchers.IO) { downloader.download { total, downloaded, _ ->
                    r.onHeaders(total.takeIf { it >= 0 }, null)
                    r.onProgress(downloaded, total.takeIf { it >= 0 })
                } }
                try { work.await() } finally { downloader.cancel() }
            }
            journal.update { it.copy(complete = true) }
        }
        val output = File(folder, "export.mp4")
        r.onPhase("Merging video and audio · preparing offline file")
        if (!output.isFile || journal.record.outputHash == null || downloadFileDigest(output) != journal.record.outputHash) {
            exportCachedMedia(context, mediaItem, offline, output)
            currentCoroutineContext().ensureActive()
            verifyOfflineContainer(output)
            journal.update { it.copy(outputHash = downloadFileDigest(output), outputSize = output.length()) }
        }
        val size = output.length()
        r.onHeaders(size, null)
        r.onPhase("Finalizing · saving verified offline video")
        output.inputStream().use { input ->
            VerifiedDownloadAppender(r.sink, verifyPrefix = true).use { target ->
                val buffer = ByteArray(128 * 1024)
                while (true) { currentCoroutineContext().ensureActive(); val count = input.read(buffer); if (count < 0) break; target.write(buffer.copyOf(count)) }
                target.finish()
            }
        }
        if (r.sink.length() != size) throw IOException("Finalized adaptive file size mismatch; cached segments were kept")
        r.onProgress(size, size)
    } finally { executor.shutdownNow() }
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

internal fun verifyOfflineContainer(file: File, requireVideo: Boolean = false, requireAudio: Boolean = false) =
    inspectOfflineContainer(requireVideo, requireAudio) { it.setDataSource(file.path) }
internal fun verifyOfflineContainer(context: Context, uri: Uri) = inspectOfflineContainer { it.setDataSource(context, uri, emptyMap()) }
private fun inspectOfflineContainer(requireVideo: Boolean = false, requireAudio: Boolean = false, open: (MediaExtractor) -> Unit) {
    val extractor = MediaExtractor()
    try {
        open(extractor)
        if (extractor.trackCount == 0) throw IOException("Offline file contains no playable tracks")
        val buffer = java.nio.ByteBuffer.allocate(16 * 1024 * 1024)
        var readable = false
        var video = false
        var audio = false
        for (index in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(index).getString(android.media.MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                extractor.selectTrack(index)
                if (extractor.readSampleData(buffer, 0) <= 0) throw IOException("Offline file has an empty audio/video track")
                readable = true
                if (mime.startsWith("video/")) video = true
                if (mime.startsWith("audio/")) audio = true
                extractor.unselectTrack(index)
            }
        }
        if (!readable || requireVideo && !video || requireAudio && !audio) throw IOException("Offline file is missing a required readable audio/video track")
    } finally { extractor.release() }
}
