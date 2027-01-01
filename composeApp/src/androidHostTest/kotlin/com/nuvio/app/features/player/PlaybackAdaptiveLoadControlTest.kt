@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.app.Application
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import java.lang.reflect.Modifier
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlaybackAdaptiveLoadControlTest {
    @Test fun defaultNetworkAndLocalProfilesConstructTheActualExoPlayer() {
        val context = RuntimeEnvironment.getApplication()
        for (local in listOf(false, true)) {
            val control = PlayerSettingsUiState(customPlaybackBuffersEnabled = false)
                .buildPlaybackLoadControl(localFileSource = local, memorySafeBufferEnabled = false)
            assertIs<PlaybackAdaptiveLoadControl>(control)
            // Regression: build() synchronously calls getBackBufferDurationUs(PlayerId).
            // Kotlin `LoadControl by delegate` reached Media3's throwing Java default.
            val player = ExoPlayer.Builder(context).setLoadControl(control).build()
            player.release()
        }
    }

    @Test fun fullLocalByteBudgetStartsEvenBeforeFiveHundredMilliseconds() {
        val delegate = DefaultLoadControl.Builder().setTargetBufferBytes(64 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false).build()
        val control = PlaybackAdaptiveLoadControl(delegate, local = true)
        val id = PlayerId.UNSET
        val parameters = LoadControl.Parameters(id, Timeline.EMPTY, MediaSource.MediaPeriodId(Any()),
            0L, 100_000L, 1f, true, false, C.TIME_UNSET, C.TIME_UNSET)
        control.onPrepared(id)
        control.onTracksSelected(parameters, TrackGroupArray.EMPTY, emptyArray<ExoTrackSelection?>())
        val allocation = control.allocator.allocate()
        try {
            assertTrue(delegate.shouldStartPlayback(parameters), "Filled byte budget must allow playback")
            assertFalse(control.shouldContinueLoading(parameters), "Loader must honor byte budget")
            assertTrue(control.shouldStartPlayback(parameters), "Do not deadlock local startup waiting for more bytes")
        } finally { control.allocator.release(allocation); control.onReleased(id) }
    }

    @Test fun allModernMedia3CallbacksAreExplicitlyOverridden() {
        val callbacks = LoadControl::class.java.declaredMethods.filter {
            Modifier.isPublic(it.modifiers) && !Modifier.isStatic(it.modifiers) &&
                !it.isAnnotationPresent(java.lang.Deprecated::class.java)
        }
        assertTrue(callbacks.isNotEmpty())
        for (callback in callbacks) {
            // Fail on future interface additions too, rather than inheriting another throwing default.
            PlaybackAdaptiveLoadControl::class.java.getDeclaredMethod(callback.name, *callback.parameterTypes)
        }
    }

    @Test fun preparationTracksBufferStateAndTeardownReachTheRealDelegate() {
        val delegate = DefaultLoadControl.Builder().setBackBuffer(1_234, true).build()
        val control = PlaybackAdaptiveLoadControl(delegate, local = false)
        val id = PlayerId.UNSET
        val period = MediaSource.MediaPeriodId(Any())
        val parameters = LoadControl.Parameters(id, Timeline.EMPTY, period, 0L, 0L,
            1f, true, false, C.TIME_UNSET, C.TIME_UNSET)
        assertSame(delegate.allocator, control.allocator)
        assertEquals(1_234_000L, control.getBackBufferDurationUs(id))
        assertTrue(control.retainBackBufferFromKeyframe(id))
        control.onPrepared(id)
        control.onTracksSelected(parameters, TrackGroupArray.EMPTY, emptyArray<ExoTrackSelection?>())
        assertTrue(control.shouldContinueLoading(parameters))
        assertFalse(control.shouldStartPlayback(parameters))
        assertEquals(delegate.shouldContinuePreloading(Timeline.EMPTY, period, 0),
            control.shouldContinuePreloading(Timeline.EMPTY, period, 0))
        control.onStopped(id)
        control.onPrepared(id)
        control.onReleased(id)
    }

    @Test fun normalVodWaitsForRecoveryReserveAndHonorsMemoryCap() {
        val delegate=DefaultLoadControl.Builder().setTargetBufferBytes(64*1024)
            .setPrioritizeTimeOverSizeThresholds(false).build()
        val control=PlaybackAdaptiveLoadControl(delegate,false)
        val id=PlayerId.UNSET
        val period=MediaSource.MediaPeriodId(Any())
        fun params(ms:Long)=LoadControl.Parameters(id,Timeline.EMPTY,period,0L,ms*1000,1f,true,true,C.TIME_UNSET,C.TIME_UNSET)
        control.onPrepared(id)
        control.onTracksSelected(params(0),TrackGroupArray.EMPTY,emptyArray<ExoTrackSelection?>())
        assertTrue(control.shouldContinueLoading(params(1200)))
        assertFalse(control.shouldStartPlayback(params(1200)))
        assertTrue(control.shouldStartPlayback(params(8000)))
        val block=control.allocator.allocate()
        try {
            assertFalse(control.shouldContinueLoading(params(1200)))
            assertTrue(control.shouldStartPlayback(params(1200)))
        } finally {control.allocator.release(block);control.onReleased(id)}
    }
}
