package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaybackStartupProgressTest {
    private var now = 0L
    private fun progress(id: Long = 1) = PlaybackStartupProgress(id) { now }

    @Test fun realByteProgressExtendsIdleDeadlineButNotHardCap() {
        val p = progress()
        p.stage(PlaybackStartupStage.CONNECTING)
        now = 20_000; p.bytes(64)
        now = 40_000; assertNull(p.deadline())
        now = 46_000; assertFalse(assertNotNull(p.deadline()).hardCap)
        now = 89_999; p.bytes(64)
        now = 90_000; assertTrue(assertNotNull(p.deadline()).hardCap)
    }

    @Test fun bufferingBeforeAnyTracksDoesNotConcealConnectionPhase() {
        val p = progress()
        p.stage(PlaybackStartupStage.CONNECTING)
        p.stage(PlaybackStartupStage.BUFFERING)
        assertEquals(PlaybackStartupStage.CONNECTING, p.snapshot().stage)
        p.stage(PlaybackStartupStage.VALIDATING_RESPONSE)
        p.stage(PlaybackStartupStage.READING_MEDIA_HEADER)
        p.tracks(); p.decoder()
        assertTrue(p.snapshot().tracksKnown)
        assertTrue(p.snapshot().decoderInitialized)
        assertEquals(PlaybackStartupStage.INITIALIZING_DECODER, p.snapshot().stage)
        p.stage(PlaybackStartupStage.CONNECTING) // concurrent subtitle/segment connection
        assertEquals(PlaybackStartupStage.INITIALIZING_DECODER, p.snapshot().stage)
    }

    @Test fun audioAndVideoInitializationHaveIndependentObservedTimestamps() {
        val p = progress()
        now = 45
        p.decoder(video = true)
        now = 59
        p.decoder(video = false)
        assertEquals(45L, p.snapshot().videoDecoderInitializedAtMs)
        assertEquals(59L, p.snapshot().audioDecoderInitializedAtMs)
        assertNull(p.snapshot().firstFrameAtMs)
        p.stage(PlaybackStartupStage.CANCELLED)
        now = 1_000
        p.decoder(video = true)
        assertEquals(45L, p.snapshot().videoDecoderInitializedAtMs)
    }

    @Test fun firstFrameIsNotInferredFromDecoderOrReady() {
        val p = progress()
        p.tracks(); p.decoder(); p.stage(PlaybackStartupStage.WAITING_FOR_FIRST_FRAME)
        assertNull(p.snapshot().firstFrameAtMs)
        now = 16_000
        assertNotNull(p.deadline())
        p.firstFrame()
        assertEquals(now, p.snapshot().firstFrameAtMs)
        now = 200_000
        assertNull(p.deadline())
    }

    @Test fun lateAudioInitializationDoesNotRegressReadyVideoToDecoderStartup() {
        val p = progress()
        p.tracks(); p.decoder(video = true)
        p.stage(PlaybackStartupStage.WAITING_FOR_FIRST_FRAME)
        p.decoder(video = false)
        assertEquals(PlaybackStartupStage.WAITING_FOR_FIRST_FRAME, p.snapshot().stage)
        assertNull(p.snapshot().firstFrameAtMs)
    }

    // Added with the HEVC Main10/AAC 5.1 regression; deliberately not executed for build342.
    @Test fun initializedVideoAndLateMultichannelAudioDoNotImplyVideoDecoderIsStillInitializing() {
        val p = progress()
        p.tracks()
        p.decoder(video = true)
        assertEquals(PlaybackStartupStage.WAITING_FOR_FIRST_FRAME, p.snapshot().stage)
        p.decoder(video = false)
        assertEquals(PlaybackStartupStage.WAITING_FOR_FIRST_FRAME, p.snapshot().stage)
        assertNull(p.snapshot().firstFrameAtMs)
        now = 15_001
        assertNotNull(p.deadline())
    }

    @Test fun decoderRebuildClearsOldObservationsWithoutExtendingHardDeadline() {
        val p = progress()
        p.tracks(); p.decoder(video = true)
        now = 10_000; p.decoderRetry()
        assertFalse(p.snapshot().decoderInitialized)
        assertFalse(p.snapshot().tracksKnown)
        assertNull(p.snapshot().videoDecoderInitializedAtMs)
        now = 90_000
        assertTrue(assertNotNull(p.deadline()).hardCap)
    }

    @Test fun cancelledSessionCannotBeRevivedByLateCallbacksOrRetry() {
        val old = progress(1)
        val current = progress(2)
        old.stage(PlaybackStartupStage.CANCELLED)
        old.firstFrame(); old.bytes(1000); old.tracks(); old.decoder(); old.retry()
        assertEquals(PlaybackStartupStage.CANCELLED, old.snapshot().stage)
        assertEquals(0L, old.snapshot().bytesRead)
        current.stage(PlaybackStartupStage.CONNECTING)
        assertEquals(PlaybackStartupStage.CONNECTING, current.snapshot().stage)
        assertEquals(2L, current.snapshot().sessionId)
    }

    @Test fun failureCanBeDisposedAndDoesNotBecomeReadyWithoutExplicitRetry() {
        val p = progress()
        p.stage(PlaybackStartupStage.FAILED)
        p.stage(PlaybackStartupStage.WAITING_FOR_FIRST_FRAME)
        assertEquals(PlaybackStartupStage.FAILED, p.snapshot().stage)
        p.retry()
        assertEquals(PlaybackStartupStage.RECOVERING, p.snapshot().stage)
        p.stage(PlaybackStartupStage.FAILED)
        p.stage(PlaybackStartupStage.CANCELLED)
        assertEquals(PlaybackStartupStage.CANCELLED, p.snapshot().stage)
    }

    @Test fun audioOnlyEstablishesPlaybackWithoutInventingVideoFrame() {
        val p = progress()
        p.audioStarted()
        assertTrue(p.snapshot().playbackEstablished)
        assertNull(p.snapshot().firstFrameAtMs)
        now = 200_000
        assertNull(p.deadline())
    }
}
