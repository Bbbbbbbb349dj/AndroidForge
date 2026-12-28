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
    private data class SupportDecision(val supported: Boolean, val atMs: Long)
    private val formatSupport = java.util.concurrent.ConcurrentHashMap<String, SupportDecision>()
    private val codecs by lazy { MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.filterNot { it.isEncoder } }
    init {
        val generation = "format-scoped-v2:${Build.FINGERPRINT}:${Build.VERSION.SDK_INT}"
        if (preferences.getString("generation", null) != generation) preferences.edit().clear().putString("generation", generation).apply()
    }
    fun supports(format: Format, secure: Boolean = false): Boolean {
        val mime = format.sampleMimeType ?: return false
        val identity = formatIdentity(format) + ":$secure"
        val now = android.os.SystemClock.elapsedRealtime()
        formatSupport[identity]?.let { if (now - it.atMs < 60_000) return it.supported }
        val query = MediaFormat().apply {
            setString(MediaFormat.KEY_MIME, mime)
            if (format.width > 0) setInteger(MediaFormat.KEY_WIDTH, format.width)
            if (format.height > 0) setInteger(MediaFormat.KEY_HEIGHT, format.height)
            if (format.frameRate > 0) setFloat(MediaFormat.KEY_FRAME_RATE, format.frameRate)
            if (format.bitrate > 0) setInteger(MediaFormat.KEY_BIT_RATE, format.bitrate)
            if (format.sampleRate > 0) setInteger(MediaFormat.KEY_SAMPLE_RATE, format.sampleRate)
            if (format.channelCount > 0) setInteger(MediaFormat.KEY_CHANNEL_COUNT, format.channelCount)
            androidx.media3.exoplayer.mediacodec.MediaCodecUtil.getCodecProfileAndLevel(format)?.let {
                setInteger(MediaFormat.KEY_PROFILE, it.first)
                setInteger(MediaFormat.KEY_LEVEL, it.second)
            }
        }
        val supported = codecs.any { info ->
            try {
                if (info.supportedTypes.none { it.equals(mime, true) } || quarantined(info.name, format)) false
                else info.getCapabilitiesForType(mime).let { caps ->
                    (!secure || caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback)) && caps.isFormatSupported(query)
                }
            } catch (_: IllegalArgumentException) { false }
        }
        if (formatSupport.size > 128) formatSupport.clear()
        formatSupport[identity] = SupportDecision(supported, now)
        PlaybackTransferStats.codecQuerySummary = "decoders=${codecs.size} checked_formats=${formatSupport.size}"
        return supported
    }
    private fun formatIdentity(format: Format): String =
        "${format.sampleMimeType}:${format.codecs}:${format.width}:${format.height}:${format.frameRate}:${format.bitrate}:" +
            "${format.colorInfo?.lumaBitdepth}:${format.colorInfo?.colorTransfer}:${format.channelCount}:${format.sampleRate}:${format.drmInitData != null}"
    private fun outcomeKey(name: String, format: Format?): String {
        val scope = format?.let { value -> java.security.MessageDigest.getInstance("SHA-256")
            .digest(formatIdentity(value).toByteArray()).take(16).joinToString("") { "%02x".format(it.toInt() and 255) } } ?: "unknown-format"
        return "codec:$name:$scope"
    }
    @Synchronized fun outcome(name: String?, success: Boolean, format: Format? = null, runtime: Boolean = false) {
        if (name.isNullOrBlank()) return
        formatSupport.clear()
        val key = outcomeKey(name, format)
        val counter = if (runtime) "runtime-failures" else "init-failures"
        val failures = if (success) 0 else (preferences.getInt("$key:$counter", 0) + 1).coerceAtMost(100)
        val edit = preferences.edit().putInt("$key:$counter", failures)
            .putLong("$key:at", System.currentTimeMillis()).putBoolean("$key:success", success)
        // Keep this private outcome store bounded across long-lived libraries and formats.
        val observations = preferences.all.keys.filter { it.startsWith("codec:") && it.endsWith(":at") }
            .sortedBy { preferences.getLong(it, 0L) }
        observations.take((observations.size - 255).coerceAtLeast(0)).forEach { old ->
            val prefix = old.removeSuffix(":at")
            listOf(":at", ":success", ":init-failures", ":runtime-failures").forEach { edit.remove(prefix + it) }
        }
        edit.apply()
        PlaybackTransferStats.event(if (success) "decoder_initialized" else if (runtime) "decoder_runtime_failed" else "decoder_init_failed")
    }
    /** Initialization alone must not erase a repeated runtime crash. Clear it after stable output. */
    @Synchronized fun healthy(name: String?, format: Format?) {
        if (name.isNullOrBlank()) return
        val key = outcomeKey(name, format)
        if (preferences.getInt("$key:runtime-failures", 0) > 0) {
            preferences.edit().putInt("$key:runtime-failures", 0).apply()
            formatSupport.clear()
        }
    }
    private fun quarantined(name: String, format: Format? = null): Boolean {
        val key = outcomeKey(name, format)
        return (preferences.getInt("$key:init-failures", 0) >= 2 || preferences.getInt("$key:runtime-failures", 0) >= 2) &&
            System.currentTimeMillis() - preferences.getLong("$key:at", 0L) in 0 until 15 * 60 * 1000L
    }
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
    PlaybackTransferStats.refreshMemoryState()
    // A manual representation override is a user decision, not automatic ABR.
    if (trackSelectionParameters.overrides.keys.any { it.type == androidx.media3.common.C.TRACK_TYPE_VIDEO }) return
    val constrained = PlaybackTransferStats.thermalStatus >= 3 || PlaybackTransferStats.memoryLow
    val buffered = (bufferedPosition - currentPosition).coerceAtLeast(0)
    val startup = playbackState != androidx.media3.common.Player.STATE_READY || currentPosition < 3_000
    val supportedFormats = currentTracks.groups
        .filter { it.type == androidx.media3.common.C.TRACK_TYPE_VIDEO }
        .flatMap { group -> (0 until group.length).filter { group.isTrackSupported(it) }.map(group::getTrackFormat) }
        .filter { registry.supports(it, secure = it.drmInitData != null) }
    val supportedHeight = supportedFormats.map { it.height }.filter { it > 0 }.maxOrNull()
    val policyHeight = when {
        constrained -> 720
        startup || buffered < 3_000 -> 720
        else -> supportedHeight ?: Int.MAX_VALUE
    }
    val maxHeight = minOf(policyHeight, supportedHeight ?: policyHeight)
    val supportedWidthAtHeight = supportedFormats
        .filter { it.height in 1..maxHeight && it.width > 0 }
        .maxOfOrNull { it.width }
    val maxWidth = supportedWidthAtHeight ?: if (maxHeight == Int.MAX_VALUE) Int.MAX_VALUE else maxHeight * 21 / 9
    val budget = PlaybackTransferStats.smoothedBytesPerSecond?.takeIf { it > 0 }?.let {
        (it * 8 * if (buffered < 5_000) 55 else 80) / 100
    }
    val bitrate = budget?.coerceIn(350_000L, Int.MAX_VALUE.toLong())?.toInt() ?: if (startup) 3_000_000 else Int.MAX_VALUE
    val old = trackSelectionParameters
    val updated = old.buildUpon().setMaxVideoSize(maxWidth, maxHeight)
        .setMaxVideoFrameRate(if (constrained) 30 else Int.MAX_VALUE)
        .setMaxVideoBitrate(bitrate).build()
    if (updated != old) trackSelectionParameters = updated
}
