@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.app.Application
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import com.google.common.collect.ImmutableList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ExoNativeVideoQualityTest {
    @Test fun reportsOnlyRuntimeSupportedVideoFormatsWithoutCodecAssumptions() {
        val av1 = Format.Builder().setId("av1-hw").setSampleMimeType("video/av01").setCodecs("av01.0.08M.08").setWidth(1920).setHeight(1080).setAverageBitrate(4_000_000).build()
        val h264 = Format.Builder().setId("avc").setSampleMimeType("video/avc").setWidth(1280).setHeight(720).build()
        val hevc = Format.Builder().setId("unsupported").setSampleMimeType("video/hevc").build()
        val audio = Format.Builder().setId("audio").setSampleMimeType("audio/mp4a-latm").build()
        val tracks = Tracks(ImmutableList.of(
            Tracks.Group(TrackGroup("video", av1, h264, hevc), true,
                intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED, C.FORMAT_UNSUPPORTED_SUBTYPE), booleanArrayOf(true, false, false)),
            Tracks.Group(TrackGroup("audio", audio), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true)),
        ))
        val qualities = tracks.nativeVideoQualities()
        assertEquals(2, qualities.size)
        assertEquals(listOf(1080, 720), qualities.map { it.height })
        assertEquals(4_000_000L, qualities.first().bandwidth)
        assertTrue(qualities.first().codec.startsWith("av01"))
        assertEquals(2, qualities.map { it.id }.distinct().size)
    }
}
