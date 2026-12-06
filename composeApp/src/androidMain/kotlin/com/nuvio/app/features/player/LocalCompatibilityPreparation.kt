@file:OptIn(androidx.media3.common.util.UnstableApi::class, kotlinx.coroutines.InternalCoroutinesApi::class)
package com.nuvio.app.features.player

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.VideoEncoderSettings
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Real on-device offline export. Never advertised as sustainable real-time transcoding. */
internal object LocalCompatibilityPreparation {
    suspend fun prepare(context: Context, url: String, headers: Map<String, String>, mode: CompatibilityPreparationMode,
        report: (String) -> Unit): Uri = coroutineScope {
        require(PlaybackDrmRegistry.forUrl(url) == null) { "Protected media is not eligible for local conversion" }
        val directory = File(context.cacheDir, "compatible-media").apply { mkdirs() }
        val input = File.createTempFile("input-", ".media", directory)
        val output = File.createTempFile("output-", ".mp4", directory).apply { delete() }
        var successful = false
        var retainedInput = false
        try {
            val source = if (Uri.parse(url).scheme in setOf("file", "content")) Uri.parse(url) else {
                withContext(Dispatchers.IO) {
                    val calls = PlaybackCallScope(com.nuvio.app.core.network.MediaPriority.MEDIA)
                    val stream = PlayerPlaybackNetworking.createDataSourceFactory(context, headers, callScope = calls).createDataSource()
                    val handle = currentCoroutineContext()[Job]?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause -> if (cause != null) calls.close() }
                    try {
                        val expected = stream.open(DataSpec(Uri.parse(url)))
                        if (expected > 0 && expected > (directory.usableSpace - RESERVE) / 2) throw IOException("Not enough free space for local preparation")
                        report("Offline preparation: downloading source")
                        input.outputStream().use { destination ->
                            val bytes = ByteArray(128 * 1024)
                            var copied = 0L
                            var lastReport = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                if (directory.usableSpace < RESERVE) throw IOException("Offline preparation ran out of free storage")
                                val count = stream.read(bytes, 0, bytes.size)
                                if (count < 0) break
                                if (count > 0) { destination.write(bytes, 0, count); copied += count }
                                val now = android.os.SystemClock.elapsedRealtime()
                                if (now - lastReport > 500) {
                                    report("Offline preparation: downloaded $copied${if (expected > 0) "/$expected" else ""} bytes")
                                    lastReport = now
                                }
                            }
                            if (expected > 0 && copied != expected) throw IOException("Downloaded source is truncated")
                        }
                    } finally { handle?.dispose(); calls.close(); stream.close() }
                }
                Uri.fromFile(input)
            }
            val videoHeight = withContext(Dispatchers.IO) {
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(context, source, null)
                    val formats = (0 until extractor.trackCount).map(extractor::getTrackFormat)
                    if (mode in setOf(CompatibilityPreparationMode.REMUX, CompatibilityPreparationMode.AUDIO) && formats.any { format ->
                        val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                        (mime.startsWith("video/") && mime !in setOf("video/avc", "video/hevc")) ||
                            (mode == CompatibilityPreparationMode.REMUX && mime.startsWith("audio/") && mime != "audio/mp4a-latm")
                    }) throw IOException("Container-only MP4 preparation requires AVC/HEVC and AAC; select audio/video conversion instead")
                    formats.firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                        ?.let { if (it.containsKey(MediaFormat.KEY_HEIGHT)) it.getInteger(MediaFormat.KEY_HEIGHT) else null }
                } finally { extractor.release() }
            }
            if (mode == CompatibilityPreparationMode.REMUX) {
                withContext(Dispatchers.IO) { remux(context, source, output, report) }
            } else withContext(Dispatchers.Main.immediate) {
                val mixer = ChannelMixingAudioProcessor().apply {
                    for (channels in 1..8) {
                        // Explicit normalized multichannel→stereo matrix also handles 7.1 input.
                        val matrix = if (channels <= 6) ChannelMixingMatrix.createForConstantPower(channels, 2) else {
                            val coefficients = FloatArray(channels * 2)
                            for (channel in 0 until channels) {
                                when (channel) {
                                    0 -> coefficients[channel * 2] = .5f
                                    1 -> coefficients[channel * 2 + 1] = .5f
                                    else -> { coefficients[channel * 2] = .0833333f; coefficients[channel * 2 + 1] = .0833333f }
                                }
                            }
                            ChannelMixingMatrix(channels, 2, coefficients)
                        }
                        putChannelMixingMatrix(matrix)
                    }
                }
                val audioEffects = if (mode == CompatibilityPreparationMode.REMUX) emptyList() else listOf(mixer)
                val videoEffects = if (mode == CompatibilityPreparationMode.VIDEO && videoHeight != null)
                    listOf(Presentation.createForHeight(minOf(videoHeight, 1080).coerceAtLeast(2))) else emptyList()
                val item = EditedMediaItem.Builder(MediaItem.fromUri(source)).setEffects(Effects(audioEffects, videoEffects)).build()
                val compositionBuilder = Composition.Builder(EditedMediaItemSequence.Builder(item).build())
                if (mode == CompatibilityPreparationMode.VIDEO) compositionBuilder.setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                val composition = compositionBuilder.build()
                val encoder = DefaultEncoderFactory.Builder(context)
                    .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setProfile(MediaCodecInfo.CodecProfileLevel.AACObjectLC).setBitrate(192_000).build())
                    .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(8_000_000)
                        .setEncodingProfileLevel(MediaCodecInfo.CodecProfileLevel.AVCProfileHigh, MediaCodecInfo.CodecProfileLevel.AVCLevel41).build())
                    .setEnableFallback(true).build()
                val assetLoader = androidx.media3.transformer.DefaultAssetLoaderFactory(
                    context, androidx.media3.decoder.ffmpeg.OfflineAudioDecoderFactory(context), androidx.media3.common.util.Clock.DEFAULT, null)
                val builder = Transformer.Builder(context).setEncoderFactory(encoder).setAssetLoaderFactory(assetLoader)
                if (mode != CompatibilityPreparationMode.REMUX) builder.setAudioMimeType(MimeTypes.AUDIO_AAC)
                if (mode == CompatibilityPreparationMode.VIDEO) builder.setVideoMimeType(MimeTypes.VIDEO_H264)
                report("Offline preparation: ${mode.name.lowercase()}; decoding/encoding on this device")
                val transformer = builder.build()
                val progress = launch {
                    val holder = ProgressHolder()
                    while (isActive) {
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) report("Offline preparation: ${mode.name.lowercase()} ${holder.progress}%")
                        if (directory.usableSpace < RESERVE) { transformer.cancel(); throw IOException("Insufficient conversion output storage") }
                        delay(500)
                    }
                }
                try {
                    suspendCancellableCoroutine<Unit> { continuation ->
                        transformer.addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                if (!continuation.isActive) return
                                if (mode == CompatibilityPreparationMode.AUDIO && exportResult.videoConversionProcess !in setOf(
                                        ExportResult.CONVERSION_PROCESS_NA, ExportResult.CONVERSION_PROCESS_TRANSMUXED)) {
                                    continuation.resumeWithException(IOException("Audio-only preparation refused an unexpected video transcode"))
                                } else continuation.resume(Unit)
                            }
                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                if (continuation.isActive) continuation.resumeWithException(exportException)
                            }
                        })
                        continuation.invokeOnCancellation { Handler(Looper.getMainLooper()).post { transformer.cancel() } }
                        try { transformer.start(composition, output.path) }
                        catch (error: Exception) { if (continuation.isActive) continuation.resumeWithException(error) }
                    }
                } finally { progress.cancel(); transformer.cancel() }
            }
            withContext(Dispatchers.IO) { validate(context, output, mode) }
            val preparedUri = Uri.fromFile(output).toString()
            retainedInput = source == Uri.fromFile(input)
            PreparedPlaybackSources.register(preparedUri, source.toString(), input.takeIf { retainedInput })
            successful = true
            report("Offline preparation complete; local A/V with original embedded subtitles and chapters")
            Uri.fromFile(output)
        } finally { if (!retainedInput || !successful) input.delete(); if (!successful) output.delete() }
    }
    /** MediaMuxer copies compressed A/V samples and timestamps; no decoder/encoder can run here. */
    private suspend fun remux(context: Context, source: Uri, output: File, report: (String) -> Unit) {
        val extractor = MediaExtractor()
        var muxer: android.media.MediaMuxer? = null
        var started = false
        try {
            extractor.setDataSource(context, source, null)
            val writer = android.media.MediaMuxer(output.path, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = writer
            val tracks = mutableMapOf<Int, Int>()
            var duration = 0L
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (!mime.startsWith("audio/") && !mime.startsWith("video/")) continue
                if (format.containsKey(MediaFormat.KEY_DURATION)) duration = maxOf(duration, format.getLong(MediaFormat.KEY_DURATION))
                tracks[index] = writer.addTrack(format)
                extractor.selectTrack(index)
            }
            if (tracks.isEmpty()) throw IOException("No remuxable audio/video tracks")
            val metadata = android.media.MediaMetadataRetriever()
            try {
                metadata.setDataSource(context, source)
                metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()?.let(writer::setOrientationHint)
            } finally { metadata.release() }
            writer.start(); started = true
            var buffer = java.nio.ByteBuffer.allocateDirect(2 * 1024 * 1024)
            val info = android.media.MediaCodec.BufferInfo()
            var lastReport = 0L
            while (extractor.sampleTrackIndex >= 0) {
                currentCoroutineContext().ensureActive()
                if (output.parentFile!!.usableSpace < RESERVE) throw IOException("Insufficient remux storage")
                val sampleSize = extractor.sampleSize
                if (sampleSize > 32 * 1024 * 1024) throw IOException("Remux sample exceeds memory safety bound")
                if (sampleSize > buffer.capacity()) buffer = java.nio.ByteBuffer.allocateDirect(sampleSize.toInt())
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) throw IOException("Encrypted samples cannot be remuxed")
                val flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, size, extractor.sampleTime.coerceAtLeast(0), flags)
                writer.writeSampleData(requireNotNull(tracks[extractor.sampleTrackIndex]), buffer, info)
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastReport >= 500) {
                    report("Offline preparation: container-only copy ${if (duration > 0) "${(info.presentationTimeUs * 100 / duration).coerceIn(0, 100)}%" else "${output.length()} bytes"}; A/V tracks preserved; embedded subtitles remain in original")
                    lastReport = now
                }
                extractor.advance()
            }
            writer.stop(); started = false
        } finally {
            if (started) runCatching { muxer?.stop() }
            muxer?.release(); extractor.release()
        }
    }
    fun deletePrepared(context: Context, uri: String?) {
        if (uri == null) return
        val parsed = Uri.parse(uri)
        if (parsed.scheme != "file") return
        val file = File(parsed.path ?: return)
        if (file.parentFile?.canonicalFile == File(context.cacheDir, "compatible-media").canonicalFile && file.name.startsWith("output-")) {
            PreparedPlaybackSources.remove(uri)?.ownedInput?.let { input ->
                if (input.parentFile?.canonicalFile == file.parentFile?.canonicalFile && input.name.startsWith("input-")) input.delete()
            }
            file.delete()
        }
    }
    private fun validate(context: Context, output: File, mode: CompatibilityPreparationMode) {
        if (!output.isFile || output.length() <= 0) throw IOException("Conversion produced no output")
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(output.path)
            if (extractor.trackCount == 0) throw IOException("Conversion output has no media tracks")
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mode != CompatibilityPreparationMode.REMUX && mime.startsWith("audio/")) {
                    if (mime != MediaFormat.MIMETYPE_AUDIO_AAC || format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) > 2) throw IOException("Audio conversion did not produce AAC stereo")
                }
                if (mode == CompatibilityPreparationMode.VIDEO && mime.startsWith("video/")) {
                    if (mime != MediaFormat.MIMETYPE_VIDEO_AVC || format.getInteger(MediaFormat.KEY_HEIGHT) > 1080) throw IOException("Video conversion did not produce compatible AVC")
                }
                extractor.selectTrack(index)
            }
            if (extractor.sampleTime < 0) throw IOException("Conversion output contains no playable samples")
        } finally { extractor.release() }
    }
    private const val RESERVE = 256L * 1024 * 1024
}
