package com.nuvio.app.features.player

import android.app.Application
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VlcPlaybackUriTest {
    @Test fun openingAndAudioAloneDoNotCompleteAVideo() {
        assertEquals(false, hasOfflinePlaybackEvidence(false, 0, 0, false))
        assertEquals(false, hasOfflinePlaybackEvidence(false, 0, 20, true))
        assertEquals(true, hasOfflinePlaybackEvidence(false, 0, 20, false))
        assertEquals(true, hasOfflinePlaybackEvidence(false, 1, 0, true))
    }
    @Test fun resumeRejectsOutOfBoundsWithoutDroppingUnknownDuration() {
        assertEquals(0L, validVlcPosition(9000L, 9000L))
        assertEquals(0L, validVlcPosition(10000L, 9000L))
        assertEquals(8000L, validVlcPosition(8000L, 9000L))
        assertEquals(8000L, validVlcPosition(8000L, -1L))
    }
    @Test fun javaAndAndroidFileUrisAndRawPathsHaveTheSameMrl() {
        val path = "/storage/emulated/0/Download/episode 1.mp4"
        val expected = "file:///storage/emulated/0/Download/episode%201.mp4"
        for (input in listOf(path, File(path).toURI().toString(), expected)) {
            assertEquals(expected, vlcPlaybackUri(input).toString())
            assertEquals(path, vlcPlaybackUri(input).path)
        }
    }

    @Test fun encodedDelimitersAndUnicodeAreNotDoubleEncodedOrTruncated() {
        val path = "/storage/emulated/0/Download/épisode #1%2F?.srt"
        val result = vlcPlaybackUri(File(path).toURI().toASCIIString())
        assertEquals(path, result.path)
        assertEquals(result, vlcPlaybackUri(result.toString()))
    }

    @Test fun providerAndNetworkUrisRemainByteForByteIntact() {
        for (input in listOf("content://media/external/video/12", "https://fixture.invalid/a%20b.mp4?x=a%2Fb#t=3",
            "file://server/share/episode.mp4", "fd://42", "file:relative.mp4")) {
            assertEquals(input, vlcPlaybackUri(input).toString())
        }
    }
}
