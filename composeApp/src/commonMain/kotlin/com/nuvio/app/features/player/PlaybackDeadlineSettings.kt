package com.nuvio.app.features.player

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PlaybackDeadlineSettings(
    val connectSeconds: Int = 25,
    val headerSeconds: Int = 20,
    val indexSeconds: Int = 25,
    val decoderSeconds: Int = 15,
    val frameSeconds: Int = 15,
    val otherSeconds: Int = 30,
    val hardCapSeconds: Int = 90,
) {
    fun normalized() = copy(connectSeconds = connectSeconds.coerceIn(5, 120), headerSeconds = headerSeconds.coerceIn(5, 120),
        indexSeconds = indexSeconds.coerceIn(5, 120), decoderSeconds = decoderSeconds.coerceIn(5, 120),
        frameSeconds = frameSeconds.coerceIn(5, 120), otherSeconds = otherSeconds.coerceIn(5, 120), hardCapSeconds = hardCapSeconds.coerceIn(30, 300))
    internal fun idleLimitMs(stage: PlaybackStartupStage): Long = 1000L * when (stage) {
        PlaybackStartupStage.CONNECTING -> connectSeconds
        PlaybackStartupStage.VALIDATING_RESPONSE, PlaybackStartupStage.READING_MEDIA_HEADER -> headerSeconds
        PlaybackStartupStage.LOADING_INDEX -> indexSeconds
        PlaybackStartupStage.INITIALIZING_DECODER -> decoderSeconds
        PlaybackStartupStage.WAITING_FOR_FIRST_FRAME -> frameSeconds
        else -> otherSeconds
    }
    internal fun encode(): String = Json.encodeToString(serializer(), normalized())
    companion object {
        internal fun decode(text: String?): PlaybackDeadlineSettings = try {
            if (text == null) PlaybackDeadlineSettings() else Json { ignoreUnknownKeys = true }.decodeFromString(serializer(), text).normalized()
        } catch (_: Exception) { PlaybackDeadlineSettings() }
    }
}
