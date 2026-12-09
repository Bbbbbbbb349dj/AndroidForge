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
    val recoveryStartedAtMs: Long? = null,
) {
    val terminal: Boolean get() = stage in setOf(PlaybackStartupStage.COMPLETED, PlaybackStartupStage.FAILED, PlaybackStartupStage.CANCELLED)

    fun startupDeadline(nowMs: Long, hardCapMs: Long = 90_000L, settings: PlaybackDeadlineSettings = PlaybackDeadlineSettings()): PlaybackStartupDeadline? {
        if (terminal || stage == PlaybackStartupStage.IDLE || (playbackEstablished && recoveryStartedAtMs == null)) return null
        val recovery = playbackEstablished && recoveryStartedAtMs != null
        val attemptStarted = if (recovery) requireNotNull(recoveryStartedAtMs) else startedAtMs
        if (nowMs - attemptStarted >= hardCapMs) return PlaybackStartupDeadline(stage, hardCap = true, recovery = recovery)
        val idleLimit = settings.idleLimitMs(stage)
        return if (nowMs - lastProgressAtMs >= idleLimit) PlaybackStartupDeadline(stage, hardCap = false, recovery = recovery) else null
    }
}

data class PlaybackStartupDeadline(val stage: PlaybackStartupStage, val hardCap: Boolean, val recovery: Boolean = false) {
    val message: String get() {
        val operation = if (recovery) "Playback recovery" else "Playback startup"
        return if (hardCap) "$operation exceeded its hard deadline at $stage" else "$operation stopped making progress at $stage"
    }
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
                else previous.copy(stage = next, stageStartedAtMs = now, lastProgressAtMs = now,
                    recoveryStartedAtMs = if (next == PlaybackStartupStage.RECOVERING && previous.playbackEstablished)
                        previous.recoveryStartedAtMs ?: now else previous.recoveryStartedAtMs)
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
        // Initialization callbacks signal completion, not a still-hung video codec.
        // Once video is initialized, audio callbacks must not regress to decoder startup.
        // WAITING_FOR_FIRST_FRAME retains the same 15-second phase budget; no fake frame.
        if (video == true || snapshot().videoDecoderInitializedAtMs != null) {
            stage(PlaybackStartupStage.WAITING_FOR_FIRST_FRAME)
        } else if (snapshot().stage != PlaybackStartupStage.WAITING_FOR_FIRST_FRAME) {
            stage(PlaybackStartupStage.INITIALIZING_DECODER)
        }
        state.update { if (it.terminal) it else it.copy(decoderInitialized = true,
            videoDecoderInitializedAtMs = if (video == true) it.videoDecoderInitializedAtMs ?: initializedAtMs else it.videoDecoderInitializedAtMs,
            audioDecoderInitializedAtMs = if (video == false) it.audioDecoderInitializedAtMs ?: initializedAtMs else it.audioDecoderInitializedAtMs) }
    }

    fun firstFrame() {
        val now = clock()
        state.update { if (it.terminal) it else it.copy(stage = PlaybackStartupStage.PLAYING,
            stageStartedAtMs = now, lastProgressAtMs = now, firstFrameAtMs = it.firstFrameAtMs ?: now, playbackEstablished = true, recoveryStartedAtMs = null) }
    }

    fun audioStarted() {
        val now = clock()
        state.update { if (it.terminal) it else it.copy(stage = PlaybackStartupStage.PLAYING,
            stageStartedAtMs = now, lastProgressAtMs = now, playbackEstablished = true, recoveryStartedAtMs = null) }
    }

    fun deadline(): PlaybackStartupDeadline? {
        val settings = PlayerSettingsRepository.uiState.value.startupDeadlines.normalized()
        return snapshot().startupDeadline(clock(), settings.hardCapSeconds * 1000L, settings)
    }

    /** Rebuild renderer observations, not the overall hard deadline or saved media position. */
    fun decoderRetry() {
        val now = clock()
        state.update { if (it.terminal) it else it.copy(stage = PlaybackStartupStage.RECOVERING,
            stageStartedAtMs = now, lastProgressAtMs = now, decoderInitialized = false,
            videoDecoderInitializedAtMs = null, audioDecoderInitializedAtMs = null, tracksKnown = false,
            recoveryStartedAtMs = if (it.playbackEstablished) it.recoveryStartedAtMs ?: now else null) }
    }

    fun retry() {
        val now = clock()
        state.update { if (it.stage == PlaybackStartupStage.CANCELLED || it.stage == PlaybackStartupStage.COMPLETED) it else it.copy(stage = PlaybackStartupStage.RECOVERING,
            stageStartedAtMs = now, lastProgressAtMs = now,
            recoveryStartedAtMs = if (it.playbackEstablished) it.recoveryStartedAtMs ?: now else null) }
    }
}
