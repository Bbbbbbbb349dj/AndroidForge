@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package androidx.media3.decoder.ffmpeg

import android.content.Context
import android.media.MediaCodec
import android.media.metrics.LogSessionId
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.SimpleDecoderOutputBuffer
import androidx.media3.transformer.Codec
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.ExportException
import java.nio.ByteBuffer

/** Adapts the existing bundled FFmpeg audio decoder, without an additional native distribution. */
internal class OfflineAudioDecoderFactory(context: Context) : Codec.DecoderFactory {
    private val platform = DefaultDecoderFactory.Builder(context).setEnableDecoderFallback(true).build()
    override fun createForAudioDecoding(format: Format, logSessionId: LogSessionId?): Codec {
        val mime = format.sampleMimeType
        return if (format.drmInitData == null && mime != null && FfmpegLibrary.isAvailable() && FfmpegLibrary.supportsFormat(mime)) {
            try { OfflineFfmpegAudioCodec(format) }
            catch (error: Exception) {
                throw ExportException.createForCodec(error, ExportException.ERROR_CODE_DECODER_INIT_FAILED,
                    ExportException.CodecInfo(format.toString(), false, true, "bundled FFmpeg"))
            }
        } else platform.createForAudioDecoding(format, logSessionId)
    }
    override fun createForVideoDecoding(format: Format, outputSurface: Surface, requestSdrToneMapping: Boolean, logSessionId: LogSessionId?): Codec =
        platform.createForVideoDecoding(format, outputSurface, requestSdrToneMapping, logSessionId)
}

/** Same-package access is deliberate: the bundled decoder is a package-private Java class. */
private class OfflineFfmpegAudioCodec(private val configuration: Format) : Codec {
    private val decoder = FfmpegAudioDecoder(configuration, 8, 8,
        configuration.maxInputSize.coerceIn(64 * 1024, 2 * 1024 * 1024), 2, "stereo", C.ENCODING_PCM_16BIT)
    private var input: DecoderInputBuffer? = null
    private var output: SimpleDecoderOutputBuffer? = null
    private var outputFormat: Format? = null
    private var inputEnded = false
    private var outputEnded = false
    private var released = false
    private val info = MediaCodec.BufferInfo()
    private inline fun <T> decoding(action: () -> T): T = try { action() } catch (error: Exception) {
        throw ExportException.createForCodec(error, ExportException.ERROR_CODE_DECODING_FAILED,
            ExportException.CodecInfo(configuration.toString(), false, true, decoder.name))
    }
    override fun getConfigurationFormat(): Format = configuration
    override fun getInputFormat(): Format = configuration
    override fun getName(): String = decoder.name
    override fun getInputSurface(): Surface = error("Audio decoders accept compressed buffers, not surfaces")
    override fun maybeDequeueInputBuffer(target: DecoderInputBuffer): Boolean = decoding {
        if (released || inputEnded) return@decoding false
        if (input == null) {
            input = decoder.dequeueInputBuffer() ?: return@decoding false
            target.data = input!!.data
            target.clear()
        }
        true
    }
    override fun queueInputBuffer(buffer: DecoderInputBuffer) = decoding {
        val owned = checkNotNull(input) { "No dequeued input buffer" }
        check(!inputEnded && !released)
        check(!buffer.isEncrypted) { "Protected audio cannot be converted" }
        owned.data = buffer.data
        owned.timeUs = buffer.timeUs
        if (buffer.isEndOfStream) { owned.addFlag(C.BUFFER_FLAG_END_OF_STREAM); inputEnded = true }
        decoder.queueInputBuffer(owned)
        input = null
        buffer.data = null
    }
    override fun signalEndOfInputStream(): Unit = error("Audio EOS must be queued as an input buffer flag")
    private fun dequeueOutput(): SimpleDecoderOutputBuffer? = decoding {
        if (released || outputEnded) return@decoding null
        if (output == null) output = decoder.dequeueOutputBuffer()
        val available = output ?: return@decoding null
        if (available.isEndOfStream) {
            outputEnded = true
            available.release(); output = null
            return@decoding null
        }
        available
    }
    override fun getOutputFormat(): Format? {
        if (dequeueOutput() == null) return outputFormat
        return Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setSampleRate(decoder.sampleRate)
            .setChannelCount(decoder.channelCount).setPcmEncoding(decoder.encoding).build().also { outputFormat = it }
    }
    override fun getOutputBuffer(): ByteBuffer? = dequeueOutput()?.data
    override fun getOutputBufferInfo(): MediaCodec.BufferInfo? {
        val available = dequeueOutput() ?: return null
        val bytes = available.data ?: return null
        info.set(bytes.position(), bytes.remaining(), available.timeUs, 0)
        return info
    }
    override fun releaseOutputBuffer(render: Boolean) {
        check(!render) { "Audio PCM output cannot be rendered to a video surface" }
        output?.release(); output = null
    }
    override fun releaseOutputBuffer(renderPresentationTimeUs: Long): Unit = error("Timed surface release is video-only")
    override fun isEnded(): Boolean = outputEnded && output == null
    override fun release() {
        if (released) return
        released = true
        output?.release(); output = null; input = null
        decoder.release()
    }
}
