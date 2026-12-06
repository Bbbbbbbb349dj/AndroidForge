@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import androidx.media3.common.Format
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import org.json.JSONArray
import org.json.JSONObject

/** Android's reported capabilities plus observed initialization outcomes; no SoC-name assumptions. */
internal class PlaybackCodecRegistry private constructor(context: Context) {
    private val preferences = context.getSharedPreferences("playback_codec_outcomes_v1", Context.MODE_PRIVATE)
    private val formatSupport = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val codecs by lazy { MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.filterNot { it.isEncoder } }
    init {
        val generation = "${Build.FINGERPRINT}:${Build.VERSION.SDK_INT}"
        if (preferences.getString("generation", null) != generation) preferences.edit().clear().putString("generation", generation).apply()
    }
    fun supports(format: Format, secure: Boolean = false): Boolean {
        val mime = format.sampleMimeType ?: return false
        val identity = "$mime:${format.codecs}:${format.width}:${format.height}:${format.frameRate}:${format.bitrate}:$secure"
        formatSupport[identity]?.let { return it }
        val query = MediaFormat().apply {
            setString(MediaFormat.KEY_MIME, mime)
            if (format.width > 0) setInteger(MediaFormat.KEY_WIDTH, format.width)
            if (format.height > 0) setInteger(MediaFormat.KEY_HEIGHT, format.height)
            if (format.frameRate > 0) setFloat(MediaFormat.KEY_FRAME_RATE, format.frameRate)
            if (format.bitrate > 0) setInteger(MediaFormat.KEY_BIT_RATE, format.bitrate)
            androidx.media3.exoplayer.mediacodec.MediaCodecUtil.getCodecProfileAndLevel(format)?.let {
                setInteger(MediaFormat.KEY_PROFILE, it.first)
                setInteger(MediaFormat.KEY_LEVEL, it.second)
            }
        }
        val supported = codecs.any { info ->
            try {
                if (info.supportedTypes.none { it.equals(mime, true) } || quarantined(info.name)) false
                else info.getCapabilitiesForType(mime).let { caps ->
                    (!secure || caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback)) && caps.isFormatSupported(query)
                }
            } catch (_: IllegalArgumentException) { false }
        }
        if (formatSupport.size > 128) formatSupport.clear()
        formatSupport[identity] = supported
        PlaybackTransferStats.codecQuerySummary = "decoders=${codecs.size} checked_formats=${formatSupport.size}"
        return supported
    }
    fun outcome(name: String?, success: Boolean) {
        if (name.isNullOrBlank()) return
        formatSupport.clear()
        val key = "codec:$name"
        val failures = if (success) 0 else preferences.getInt("$key:failures", 0) + 1
        preferences.edit().putInt("$key:failures", failures).putLong("$key:at", System.currentTimeMillis()).putBoolean("$key:success", success).apply()
        PlaybackTransferStats.event(if (success) "decoder_initialized" else "decoder_failed")
    }
    private fun quarantined(name: String): Boolean = preferences.getInt("codec:$name:failures", 0) >= 2 &&
        System.currentTimeMillis() - preferences.getLong("codec:$name:at", 0L) in 0 until 15 * 60 * 1000L
    val selector = MediaCodecSelector { mime, secure, tunnel ->
        val available = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunnel)
        val candidates = available.filterNot { quarantined(it.name) }
        // An expired or sole decoder must never become an invented permanent unsupported codec.
        candidates.ifEmpty { available }
    }
    fun snapshot(): JSONArray = JSONArray().apply {
        codecs.forEach { info ->
            info.supportedTypes.forEach { mime ->
                try {
                    val caps = info.getCapabilitiesForType(mime)
                    val row = JSONObject().put("name", info.name).put("mime", mime)
                        .put("secure", caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback))
                        .put("quarantined", quarantined(info.name))
                    if (Build.VERSION.SDK_INT >= 29) row.put("hardware", info.isHardwareAccelerated).put("software", info.isSoftwareOnly)
                    val profiles = JSONArray()
                    caps.profileLevels.forEach { profiles.put(JSONObject().put("profile", it.profile).put("level", it.level)) }
                    row.put("profiles", profiles)
                    caps.videoCapabilities?.let { video ->
                        row.put("width", video.supportedWidths.toString()).put("height", video.supportedHeights.toString())
                            .put("fps", video.supportedFrameRates.toString()).put("bitrate", video.bitrateRange.toString())
                    }
                    put(row)
                } catch (_: IllegalArgumentException) { /* Component removed by a platform codec update. */ }
            }
        }
    }
    companion object {
        @Volatile private var instance: PlaybackCodecRegistry? = null
        fun get(context: Context): PlaybackCodecRegistry = instance ?: synchronized(this) {
            instance ?: PlaybackCodecRegistry(context.applicationContext).also { instance = it }
        }
    }
}

internal fun ExoPlayer.applyRuntimeQualityPolicy(registry: PlaybackCodecRegistry) {
    // A manual representation override is a user decision, not automatic ABR.
    if (trackSelectionParameters.overrides.isNotEmpty()) return
    val constrained = PlaybackTransferStats.thermalStatus >= 3 || PlaybackTransferStats.memoryLow
    val buffered = (bufferedPosition - currentPosition).coerceAtLeast(0)
    val startup = playbackState != androidx.media3.common.Player.STATE_READY || currentPosition < 3_000
    val policyHeight = when { constrained -> 720; startup || buffered < 3_000 -> 720; else -> 1080 }
    val supportedHeight = currentTracks.groups.filter { it.type == androidx.media3.common.C.TRACK_TYPE_VIDEO }
        .flatMap { group -> (0 until group.length).filter { group.isTrackSupported(it) }.map(group::getTrackFormat) }
        .filter { registry.supports(it, secure = it.drmInitData != null) }.map { it.height }.filter { it > 0 }.maxOrNull()
    val maxHeight = minOf(policyHeight, supportedHeight ?: policyHeight)
    val budget = PlaybackTransferStats.smoothedBytesPerSecond?.takeIf { it > 0 }?.let {
        (it * 8 * if (buffered < 5_000) 55 else 80) / 100
    }
    val bitrate = budget?.coerceIn(350_000L, Int.MAX_VALUE.toLong())?.toInt() ?: if (startup) 3_000_000 else Int.MAX_VALUE
    val old = trackSelectionParameters
    val updated = old.buildUpon().setMaxVideoSize(maxHeight * 16 / 9, maxHeight)
        .setMaxVideoFrameRate(if (constrained) 30 else Int.MAX_VALUE)
        .setMaxVideoBitrate(bitrate).build()
    if (updated != old) trackSelectionParameters = updated
}
