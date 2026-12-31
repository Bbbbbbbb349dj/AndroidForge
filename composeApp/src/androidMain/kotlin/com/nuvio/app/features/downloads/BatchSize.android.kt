package com.nuvio.app.features.downloads

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.hls.playlist.*
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.*
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.TimeUnit

internal actual suspend fun probeBatchSize(stream: StreamItem): SourceSize? = withContext(Dispatchers.IO) {
    val url = stream.url ?: return@withContext null
    if (stream.behaviorHints.audioUrl != null) return@withContext null
    val origin = url.toHttpUrl()
    val client = downloadHttpClient.newBuilder().followRedirects(false).callTimeout(9, TimeUnit.SECONDS).build()
    fun read(target: String, head: Boolean = false): Pair<Long?, ByteArray> {
        val path = target.toHttpUrl()
        val request = Request.Builder().url(path)
        if (path.scheme == origin.scheme && path.host == origin.host && path.port == origin.port) {
            sanitizeRequestHeaders(stream.behaviorHints.proxyHeaders?.request).forEach { (k,v) -> request.header(k,v) }
        }
        if (head) request.head()
        return client.newCall(request.build()).execute().use {
            require(it.code == 200)
            if (head) return@use it.header("Content-Length")?.toLongOrNull() to byteArrayOf()
            val source = requireNotNull(it.body).source()
            require(!source.request(2_097_153))
            null to source.readByteArray()
        }
    }
    val kind = adaptiveDownloadFormat(stream.streamType, url)
    if (kind == null) return@withContext read(url,true).first?.takeIf { it > 0 }?.let { SourceSize(it,false) }
    val hints = stream.behaviorHints
    val item = DownloadItem(id="",contentType="",parentMetaId="",parentMetaType="",videoId="",title="",
        streamTitle="",providerName="",sourceUrl=url,fileName="",status=DownloadStatus.Queued,
        createdAtEpochMs=0,updatedAtEpochMs=0,selectedVideoHeight=hints.selectedVideoHeight,
        selectedVideoRepresentation=hints.selectedVideoRepresentation,selectedAudioLanguage=hints.selectedAudioLanguage,
        sourceRefreshPreference=BatchSourcePreference.from(stream))
    val bytes = read(url).second.inputStream()
    val total = if (kind == "dash") {
        val mpd = DashManifestParser().parse(Uri.parse(url),bytes)
        if (mpd.dynamic) return@withContext null
        (0 until mpd.periodCount).sumOf { i ->
            val sets = mpd.getPeriod(i).adaptationSets
            fun tracks(type: Int) = sets.filter { it.type == type }.flatMap { it.representations }
            val video = item.selectAdaptiveVideo(tracks(C.TRACK_TYPE_VIDEO)) { it.format }
            val audio = item.selectAdaptiveAudio(tracks(C.TRACK_TYPE_AUDIO)) { it.format }
            listOfNotNull(video,audio).sumOf {
                advertisedBytes(mpd.getPeriodDurationUs(i),it.format.bitrate.toLong()) ?: return@withContext null
            }
        }
    } else {
        val master = HlsPlaylistParser().parse(Uri.parse(url),bytes) as? HlsMultivariantPlaylist ?: return@withContext null
        val variant = item.selectAdaptiveVideo(master.variants) { it.format }
        ensureActive()
        val media = HlsPlaylistParser(master,null).parse(variant.url,read(variant.url.toString()).second.inputStream()) as? HlsMediaPlaylist
            ?: return@withContext null
        if (!media.hasEndTag) return@withContext null
        advertisedBytes(media.durationUs,variant.format.bitrate.toLong()) ?: return@withContext null
    }
    total.takeIf { it > 0 }?.let { SourceSize(it,true) }
}

internal actual fun batchStorageBytes(): Long? = runCatching {
    android.os.StatFs(android.os.Environment.getDataDirectory().absolutePath).availableBytes
}.getOrNull()
