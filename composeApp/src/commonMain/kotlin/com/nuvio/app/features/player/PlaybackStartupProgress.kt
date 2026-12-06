package com.nuvio.app.features.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** States describe observed work; unobserved stages (e.g. extractor-internal index work) are not guessed. */
enum class PlaybackStartupStage {
    IDLE, RESOLVING_SOURCE, CONNECTING, VALIDATING_RESPONSE, READING_MEDIA_HEADER, LOADING_INDEX,
    SELECTING_TRACKS, INITIALIZING_DECODER, BUFFERING, WAITING_FOR_FIRST_FRAME, PLAYING,
    SEEKING, RECOVERING, COMPLETED, FAILED, CANCELLED,
}

data class PlaybackStartupSnapshot(
    val sessionId: Long,
    val stage: PlaybackStartupStage,
    val startedAtMs: Long,
    val stageStartedAtMs: Long,
    val lastProgressAtMs: Long,
    val bytesRead: Long = 0L,
    val firstFrameAtMs: Long? = null,
    val decoderInitialized: Boolean = false,
    val videoDecoderInitializedAtMs: Long? = null,
    val audioDecoderInitializedAtMs: Long? = null,
    val tracksKnown: Boolean = false,
    val playbackEstablished: Boolean = false,
) {
    val terminal: Boolean get() = stage in setOf(PlaybackStartupStage.COMPLETED, PlaybackStartupStage.FAILED, PlaybackStartupStage.CANCELLED)

    fun startupDeadline(nowMs: Long, hardCapMs: Long = 90_000L): PlaybackStartupDeadline? {
        if (terminal || playbackEstablished || stage == PlaybackStartupStage.IDLE) return null
        if (nowMs - startedAtMs >= hardCapMs) return PlaybackStartupDeadline(stage, hardCap = true)
        val idleLimit = when (stage) {
            PlaybackStartupStage.CONNECTING -> 25_000L
            PlaybackStartupStage.VALIDATING_RESPONSE, PlaybackStartupStage.READING_MEDIA_HEADER -> 20_000L
            PlaybackStartupStage.LOADING_INDEX -> 25_000L
            PlaybackStartupStage.INITIALIZING_DECODER, PlaybackStartupStage.WAITING_FOR_FIRST_FRAME -> 15_000L
            else -> 30_000L
        }
        return if (nowMs - lastProgressAtMs >= idleLimit) PlaybackStartupDeadline(stage, hardCap = false) else null
    }
}

data class PlaybackStartupDeadline(val stage: PlaybackStartupStage, val hardCap: Boolean) {
    val message: String get() = if (hardCap) "Playback startup exceeded its hard deadline at $stage"
        else "Playback startup stopped making progress at $stage"
}

/** Atomic updates allow loader/network callbacks and application-thread player callbacks to coexist. */
internal class PlaybackStartupProgress(sessionId: Long, private val clock: () -> Long) {
    private val created = clock()
    private val state = MutableStateFlow(PlaybackStartupSnapshot(sessionId, PlaybackStartupStage.IDLE, created, created, created))
    fun snapshot(): PlaybackStartupSnapshot = state.value

    fun stage(next: PlaybackStartupStage) {
        val now = clock()
        state.update { previous ->
            if (next == PlaybackStartupStage.CANCELLED) previous.copy(stage = next, stageStartedAtMs = now, lastProgressAtMs = now)
            else if (previous.terminal || (previous.playbackEstablished && next.ordinal < PlaybackStartupStage.PLAYING.ordinal && next != PlaybackStartupStage.BUFFERING)) previous
            else {
                val notYetObserved = (next == PlaybackStartupStage.BUFFERING && !previous.tracksKnown) ||
                    (next == PlaybackStartupStage.SELECTING_TRACKS && previous.decoderInitialized) ||
                    (next in setOf(PlaybackStartupStage.CONNECTING, PlaybackStartupStage.VALIDATING_RESPONSE,
                        PlaybackStartupStage.READING_MEDIA_HEADER) && (previous.tracksKnown || previous.decoderInitialized))
                if (notYetObserved || previous.stage == next) previous
                else previous.copy(stage = next, stageStartedAtMs = now, lastProgressAtMs = now)
            }
        }
    }

    fun bytes(count: Long) {
        if (count <= 0L) return
        val now = clock()
        state.update { if (it.terminal) it else it.copy(bytesRead = it.bytesRead + count, lastProgressAtMs = now) }
    }

    fun tracks() {
        stage(PlaybackStartupStage.SELECTING_TRACKS)
        state.update { if (it.terminal) it else it.copy(tracksKnown = true) }
    }

    fun decoder(video: Boolean? = null, initializedAtMs: Long = clock()) {
        stage(PlaybackStartupStage.INITIALIZING_DECODER)
        state.update { if (it.terminal) it else it.copy(decoderInitialized = true,
            videoDecoderInitializedAtMs = if (video == true) it.videoDecoderInitializedAtMs ?: initializedAtMs else it.videoDecoderInitializedAtMs,
            audioDecoderInitializedAtMs = if (video == false) it.audioDecoderInitializedAtMs ?: initializedAtMs else it.audioDecoderInitializedAtMs) }
    }

    fun firstFrame() {
        val now = clock()
        state.update { if (it.terminal) it else it.copy(stage = PlaybackStartupStage.PLAYING,
            stageStartedAtMs = now, lastProgressAtMs = now, firstFrameAtMs = it.firstFrameAtMs ?: now, playbackEstablished = true) }
    }

    fun audioStarted() {
        val now = clock()
        state.update { if (it.terminal) it else it.copy(stage = PlaybackStartupStage.PLAYING,
            stageStartedAtMs = now, lastProgressAtMs = now, playbackEstablished = true) }
    }

    fun deadline(): PlaybackStartupDeadline? = snapshot().startupDeadline(clock())

    fun retry() {
        val now = clock()
        state.update { if (it.stage == PlaybackStartupStage.CANCELLED || it.stage == PlaybackStartupStage.COMPLETED) it else it.copy(stage = PlaybackStartupStage.RECOVERING,
            stageStartedAtMs = now, lastProgressAtMs = now) }
    }
}
