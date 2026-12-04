package com.nuvio.app.features.player

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import com.nuvio.app.features.streams.SmartStreamDeviceContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

/** Strictly lossless A/V remux for supported local, unencrypted SDR AVC/AAC inputs.
 *  Reject other formats and extra tracks rather than silently dropping information.
 *  The original is never altered; temporary output is private cache data.
 */
internal actual suspend fun remuxLocalContainerForRecovery(source: String): String? = withContext(Dispatchers.IO) {
    val context = SmartStreamDeviceContext.context?.applicationContext ?: return@withContext null
    if (Build.VERSION.SDK_INT < 28) return@withContext null
    val uri = Uri.parse(source)
    if (uri.scheme != "file" && uri.scheme != "content") return@withContext null
    val directory = File(context.cacheDir, "fusion_remux").apply { mkdirs() }
    if (uri.scheme == "file" && uri.path?.startsWith(directory.absolutePath + "/") == true) return@withContext null
    val size = try {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    } catch (_: Exception) { -1L }
    if (size <= 0L || size > 2L * 1024 * 1024 * 1024 || directory.usableSpace < size + 128L * 1024 * 1024) return@withContext null
    if (directory.listFiles().orEmpty().sumOf { it.length() } + size > 3L * 1024 * 1024 * 1024) return@withContext null
    val extractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    var output: File? = null
    var complete = false
    try {
        extractor.setDataSource(context, uri, null)
        if (extractor.trackCount !in 1..2) return@withContext null
        val formats = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
        val types = formats.map { it.getString(MediaFormat.KEY_MIME) }
        if (types.count { it == "video/avc" } != 1 || types.count { it == "audio/mp4a-latm" } > 1 ||
            types.any { it != "video/avc" && it != "audio/mp4a-latm" }) return@withContext null
        val video = formats[types.indexOf("video/avc")]
        if (video.containsKey(MediaFormat.KEY_COLOR_TRANSFER) &&
            video.getInteger(MediaFormat.KEY_COLOR_TRANSFER) != MediaFormat.COLOR_TRANSFER_SDR_VIDEO) return@withContext null
        if (formats.any { it.containsKey("crypto-mode") || it.containsKey("is-encrypted") }) return@withContext null
        val target = File.createTempFile("remux-", ".mp4", directory)
        output = target
        val writer = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer = writer
        if (video.containsKey(MediaFormat.KEY_ROTATION)) writer.setOrientationHint(video.getInteger(MediaFormat.KEY_ROTATION))
        val tracks = formats.map { writer.addTrack(it) }
        formats.indices.forEach { extractor.selectTrack(it) }
        writer.start()
        val buffer = ByteBuffer.allocateDirect(16 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        var written = 0L
        var videoSamples = 0
        while (extractor.sampleTrackIndex >= 0) {
            currentCoroutineContext().ensureActive()
            val track = extractor.sampleTrackIndex
            val sampleSize = extractor.sampleSize
            val flags = extractor.sampleFlags
            if (sampleSize <= 0L || sampleSize > buffer.capacity() ||
                flags and (MediaExtractor.SAMPLE_FLAG_ENCRYPTED or MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) return@withContext null
            buffer.clear()
            val read = extractor.readSampleData(buffer, 0)
            if (read.toLong() != sampleSize || extractor.sampleTime < 0L) return@withContext null
            info.set(0, read, extractor.sampleTime, if (flags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            writer.writeSampleData(tracks[track], buffer, info)
            written += read
            if (types[track] == "video/avc") videoSamples++
            if (written > size + 16L * 1024 * 1024) return@withContext null
            extractor.advance()
        }
        if (videoSamples == 0) return@withContext null
        writer.stop()
        writer.release()
        muxer = null
        if (target.length() <= 0L) return@withContext null
        complete = true
        Uri.fromFile(target).toString()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    } finally {
        runCatching { muxer?.release() }
        runCatching { extractor.release() }
        if (!complete) output?.delete()
    }
}
