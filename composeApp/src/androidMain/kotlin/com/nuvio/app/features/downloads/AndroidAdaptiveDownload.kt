@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.downloads

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.dash.manifest.Representation
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import com.nuvio.app.core.storage.PlaybackPrivateStorage
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

/** Offline media bytes + local mux, not a saved manifest. No DRM or dynamic MPD support. */
internal suspend fun transferAdaptiveDownload(item: DownloadItem, sink: DownloadSink, client: OkHttpClient,
    activeCall: AtomicReference<Call?>, onHeaders: (Long?, String?) -> Unit, onProgress: (Long, Long?) -> Unit) {
    val root = File(PlaybackPrivateStorage.context.noBackupFilesDir, "adaptive-downloads/${item.id}").apply { mkdirs() }
    var networkBytes = 0L
    suspend fun text(url: String): Pair<String, ByteArray> {
        val call = client.newCall(Request.Builder().url(url).apply { item.sourceHeaders.forEach { (k,v) -> header(k,v) } }.build())
        activeCall.set(call)
        return call.execute().use {
            if (!it.isSuccessful) throw DownloadHttpException(it.code)
            val body = it.body ?: throw IOException("Empty adaptive manifest")
            val output = java.io.ByteArrayOutputStream()
            body.byteStream().use { input -> val buffer = ByteArray(8192); while (true) {
                currentCoroutineContext().ensureActive(); val n = input.read(buffer); if (n < 0) break
                require(output.size() + n <= 2 * 1024 * 1024) { "Adaptive manifest is too large" }; output.write(buffer, 0, n)
            } }
            val bytes = output.toByteArray()
            it.request.url.toString() to bytes
        }
    }
    suspend fun progressive(url: String, name: String): File {
        val file = File(root, name)
        if (file.isFile && File(root, "$name.done").isFile) return file
        transferAndroidDownload(item.copy(sourceUrl = url, sourceAudioUrl = null, streamFormat = "direct", fileName = "$name.mp4", downloadedBytes = 0), FileDownloadSink(file), null, client,
            onHeaders = { _, _ -> }, onProgress = { b, _ -> onProgress(networkBytes + b, null) })
        networkBytes += file.length(); File(root, "$name.done").writeText("complete"); return file
    }
    suspend fun hlsMedia(url: String, name: String): File {
        val file = File(root, name)
        transferHlsPlaylistDownload(item.copy(sourceUrl = url, sourceAudioUrl = null, fileName = name, downloadedBytes = 0),
            FileDownloadSink(file), client, activeCall, { _, _ -> }, { b, _ -> onProgress(networkBytes + b, null) })
        networkBytes += file.length(); return file
    }
    val parts = mutableListOf<File>()
    if (item.streamFormat == "dash" || item.sourceUrl.substringBefore('?').endsWith(".mpd", true)) {
        val (url, body) = text(item.sourceUrl)
        val manifest = DashManifestParser().parse(Uri.parse(url), body.inputStream())
        require(!manifest.dynamic && manifest.periodCount == 1) { "Only finite, single-period DASH downloads are supported" }
        val period = manifest.getPeriod(0)
        val duration = manifest.getPeriodDurationUs(0)
        suspend fun representation(rep: Representation, name: String): File {
            require(rep.format.drmInitData == null) { "DRM-protected media cannot be downloaded by this transfer" }
            val base = rep.baseUrls.firstOrNull()?.url ?: throw IOException("DASH base URL unavailable")
            val index = rep.index ?: run {
                require(rep.indexUri == null && rep is Representation.SingleSegmentRepresentation) { "DASH SegmentBase index is not supported by offline mux" }
                return progressive(rep.uri.toString(), name)
            }
            val count = index.getSegmentCount(duration)
            require(count in 1..100_000) { "DASH segment index is incomplete or unsupported" }
            val file = File(root, name)
            val uris = listOfNotNull(rep.initializationUri) + (0 until count).map { index.getSegmentUrl(index.firstSegmentNum + it) }
            FileDownloadSink(file).open(false).use { output ->
                uris.forEach { uri ->
                    currentCoroutineContext().ensureActive()
                    require(root.usableSpace > 64L * 1024 * 1024) { "Insufficient storage for adaptive download" }
                    val request = Request.Builder().url(uri.resolveUriString(base)).apply {
                        item.sourceHeaders.forEach { (k,v) -> header(k,v) }
                        if (uri.length >= 0) header("Range", "bytes=${uri.start}-${uri.start + uri.length - 1}")
                    }.build()
                    val call = client.newCall(request); activeCall.set(call)
                    call.execute().use { response ->
                        if (!response.isSuccessful) throw DownloadHttpException(response.code)
                        if (uri.length >= 0) require(response.code == 206 && response.header("Content-Range")?.startsWith("bytes ${uri.start}-") == true) { "DASH server ignored segment byte range" }
                        val body = response.body ?: throw IOException("Empty DASH segment")
                        var read = 0L
                        body.byteStream().use { input -> val buffer = ByteArray(65536); while (true) {
                            currentCoroutineContext().ensureActive(); val n = input.read(buffer); if (n < 0) break
                            output.write(buffer,0,n); read += n; networkBytes += n; onProgress(networkBytes, null)
                        } }
                        require(uri.length < 0 || read == uri.length) { "Truncated DASH segment" }
                    }
                }
            }
            return file
        }
        val video = period.adaptationSets.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { it.representations }
        val selectedVideo = video.filter { (item.selectedVideoRepresentation == null || it.format.id == item.selectedVideoRepresentation) && (item.selectedVideoHeight == null || it.format.height == item.selectedVideoHeight) }
        require(selectedVideo.size == 1) { "Cannot identify the exact playing DASH video representation; select an unambiguous quality first" }
        parts += representation(selectedVideo.single(), "video.fmp4")
        val audio = period.adaptationSets.filter { it.type == C.TRACK_TYPE_AUDIO }.flatMap { it.representations }
        if (audio.isNotEmpty()) {
            val selectedAudio = audio.filter { item.selectedAudioLanguage == null || it.format.language.equals(item.selectedAudioLanguage, true) }
            require(selectedAudio.size == 1) { "Cannot identify the exact playing DASH audio representation" }
            parts += representation(selectedAudio.single(), "audio.fmp4")
        }
    } else if (item.streamFormat == "hls" || item.sourceUrl.substringBefore('?').endsWith(".m3u8", true)) {
        val (url, body) = text(item.sourceUrl)
        val playlist = HlsPlaylistParser().parse(Uri.parse(url), body.inputStream())
        if (playlist is HlsMultivariantPlaylist) {
            require(playlist.sessionKeyDrmInitData.isEmpty()) { "DRM HLS download is not supported" }
            val candidates = playlist.variants.filter { item.selectedVideoHeight == null || it.format.height == item.selectedVideoHeight }
            require(candidates.size == 1) { "Cannot identify the exact playing HLS representation; choose an unambiguous quality first" }
            val variant = candidates.single()
            parts += hlsMedia(variant.url.toString(), "video.ts")
            val audio = playlist.audios.filter { it.groupId == variant.audioGroupId && it.url != null &&
                (item.selectedAudioLanguage == null || it.format.language.equals(item.selectedAudioLanguage, true)) }
            require(audio.size <= 1) { "Cannot identify the exact playing HLS audio rendition" }
            audio.singleOrNull()?.url?.let { parts += hlsMedia(it.toString(), "audio.ts") }
        } else parts += hlsMedia(url, "video.ts")
    } else parts += progressive(item.sourceUrl, "video.mp4")
    item.sourceAudioUrl?.let { parts += progressive(it, "separate-audio.mp4") }
    val output = File(root, "complete.mp4")
    muxDownloadTracks(parts, output)
    currentCoroutineContext().ensureActive()
    val size = output.length(); require(size > 0)
    onHeaders(size, null)
    sink.open(false).use { target -> output.inputStream().use { input ->
        val buffer = ByteArray(65536); var copied = 0L
        while (true) { currentCoroutineContext().ensureActive(); val n = input.read(buffer); if (n < 0) break; target.write(buffer,0,n); copied += n; onProgress(copied,size) }
    } }
    require(sink.length() == size) { "Incomplete muxed output" }
    root.deleteRecursively()
}

internal suspend fun muxDownloadTracks(parts: List<File>, output: File, separateAudio: Boolean = false) {
    data class Track(val extractor: MediaExtractor, val input: Int, val output: Int)
    val extractors = mutableListOf<MediaExtractor>(); val tracks = mutableListOf<Track>()
    val muxer = MediaMuxer(output.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    var started = false
    try {
        parts.forEachIndexed { partIndex, part ->
            val probe = MediaExtractor(); extractors += probe; probe.setDataSource(part.path)
            for (index in 0 until probe.trackCount) {
                val format = probe.getTrackFormat(index); val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                if (separateAudio && ((partIndex == 0 && !mime.startsWith("video/")) || (partIndex > 0 && !mime.startsWith("audio/")))) continue
                require(!format.containsKey("crypto-key")) { "Encrypted media cannot be muxed" }
                val extractor = MediaExtractor(); extractors += extractor; extractor.setDataSource(part.path); extractor.selectTrack(index)
                tracks += Track(extractor, index, muxer.addTrack(format))
            }
        }
        require(tracks.isNotEmpty()) { "No compatible audio/video tracks for offline mux" }
        if (separateAudio) {
            require(tracks.any { it.extractor.getTrackFormat(it.input).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }) { "Separate video track is missing" }
            require(tracks.any { it.extractor.getTrackFormat(it.input).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }) { "Separate audio track is missing" }
        }
        // AAC edit-list preroll can have negative PTS. It is NOT end-of-stream: filtering
        // sampleTime >= 0 silently omitted the audio and produced an empty MP4 sample table.
        val timestampOrigin = minOf(0L, tracks.filter { it.extractor.sampleTrackIndex >= 0 }.minOfOrNull { it.extractor.sampleTime } ?: 0L)
        muxer.start(); started = true
        var buffer = ByteBuffer.allocateDirect(if (android.os.Build.VERSION.SDK_INT >= 28) 256 * 1024 else 16 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        val context = currentCoroutineContext()
        while (true) {
            context.ensureActive()
            var next: Track? = null
            var earliest = Long.MAX_VALUE
            for (index in tracks.indices) {
                val candidate = tracks[index]
                if (candidate.extractor.sampleTrackIndex < 0) continue
                val time = candidate.extractor.sampleTime
                if (time < earliest) { next = candidate; earliest = time }
            }
            val track = next ?: break
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                val needed = track.extractor.sampleSize
                require(needed in 0L..16L * 1024 * 1024) { "Unsupported adaptive sample size" }
                if (needed > buffer.capacity()) {
                    var capacity = buffer.capacity()
                    while (capacity < needed) capacity *= 2
                    buffer = ByteBuffer.allocateDirect(capacity)
                }
            }
            buffer.clear()
            val size = track.extractor.readSampleData(buffer, 0)
            require(size in 0..buffer.capacity()) { "Unsupported adaptive sample size" }
            info.set(0,size,(track.extractor.sampleTime - timestampOrigin).coerceAtLeast(0L), if (track.extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            muxer.writeSampleData(track.output,buffer,info); track.extractor.advance()
        }
        muxer.stop(); started = false
    } finally {
        if (started) runCatching { muxer.stop() }
        muxer.release(); extractors.forEach { it.release() }
    }
}
