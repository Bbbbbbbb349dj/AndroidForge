package com.nuvio.app.features.player

import com.nuvio.app.features.cloudstream.CloudStreamPlaybackSource
import com.nuvio.app.features.cloudstream.CloudStreamSubtitle
import com.nuvio.app.features.cloudstream.toStreamItem
import com.nuvio.app.features.streams.StreamSubtitle
import kotlin.test.*

class CloudStreamPlaybackRepairTest {
    @Test fun readyAudioIsNotVideoReadiness() {
        val gate = CloudStreamVideoGate().apply { wantsPlayback = true; ready = true; surfaceAttached = true }
        assertFalse(gate.canPlay)
        assertTrue(gate.opening)
        gate.frameRendered = true
        assertTrue(gate.canPlay)
        assertFalse(gate.opening)
    }

    @Test fun allReadinessConditionsAreNecessary() {
        for (mask in 0 until 128) {
            val gate = CloudStreamVideoGate().apply {
                wantsPlayback = mask and 1 != 0
                surfaceAttached = mask and 2 != 0
                ready = mask and 4 != 0
                frameRendered = mask and 8 != 0
                foreground = mask and 16 != 0
                failed = mask and 32 != 0
            }
            assertEquals(mask and 63 == 31, gate.canPlay, "mask=$mask")
        }
    }

    @Test fun seekingAndSurfaceLossRequireAnotherRealFrame() {
        val gate = CloudStreamVideoGate().apply {
            wantsPlayback = true; ready = true; surfaceAttached = true; frameRendered = true
        }
        gate.invalidateFrame()
        assertFalse(gate.canPlay)
        gate.frameRendered = true
        assertTrue(gate.canPlay)
        gate.surfaceAttached = false
        gate.invalidateFrame()
        assertFalse(gate.canPlay)
        gate.surfaceAttached = true
        assertFalse(gate.canPlay)
        gate.frameRendered = true
        assertTrue(gate.canPlay)
    }

    @Test fun rebufferPauseAndRecoveryPreserveUserIntent() {
        val gate = CloudStreamVideoGate().apply {
            wantsPlayback = true; ready = true; surfaceAttached = true; frameRendered = true
        }
        gate.ready = false
        assertFalse(gate.canPlay)
        gate.ready = true
        assertTrue(gate.canPlay)
        gate.wantsPlayback = false
        gate.resetPlayer()
        gate.ready = true
        gate.frameRendered = true
        assertFalse(gate.canPlay, "Recovery must not undo Pause")
        gate.wantsPlayback = true
        gate.failed = true
        assertFalse(gate.canPlay)
    }

    @Test fun extensionLanguagesHeadersAndProvenanceSurviveTheAdapter() {
        val subs = listOf("en", "hi", "ja").map { lang ->
            CloudStreamSubtitle("https://subs.test/$lang.srt|Referer=https%3A%2F%2Fprovider.test", lang,
                lang, mapOf("Cookie" to "auth=test", "User-Agent" to "Extension"))
        }
        val stream = CloudStreamPlaybackSource("Extension", "https://cdn.test/play", subtitles = subs, isHls = true)
            .toStreamItem("provider", "Provider")
        assertEquals("hls", stream.streamType)
        val merged = mergeStreamAndAddonSubtitles(emptyList(), stream.externalSubtitles)
        assertEquals(listOf("en", "hi", "ja"), merged.map { it.language })
        merged.forEach {
            assertEquals("CloudStream Extension", it.addonName)
            assertEquals("auth=test", it.headers["Cookie"])
            assertEquals("https://provider.test", it.headers["Referer"])
            assertEquals("Extension", it.headers["User-Agent"])
            assertFalse(it.url.contains('|'))
        }
    }

    @Test fun embeddedExtensionAndLocalTracksCoexistWithoutDuplicateUrls() {
        val stream = StreamSubtitle("https://subs.test/en.srt", "en", "English", source = "CloudStream Extension")
        val local = StreamSubtitle("file:///tmp/ja.ass", "ja", "Japanese")
        val addons = mergeStreamAndAddonSubtitles(listOf(stream.toAddonSubtitle().copy(id = "other-id")), listOf(stream, stream, local))
        assertEquals(2, addons.size)
        val embedded = SubtitleTrack(0, "embedded-en", "English — Embedded", "en")
        val options = buildSubtitleSelectionOptions("en", listOf(embedded), addons)
        assertEquals(2, options.size)
        assertIs<SubtitleSelectionOption.BuiltIn>(options[0])
        assertIs<SubtitleSelectionOption.Addon>(options[1])
        assertTrue(buildSubtitleSelectionOptions(SubtitleOffLanguageKey, listOf(embedded), addons).isEmpty())
        assertEquals(listOf("CloudStream Extension", "External"), addons.map { it.addonName })
    }
    @Test fun subtitleHeadersOverrideSuffixWithoutDuplicatesOrInjection() {
        val stream = CloudStreamPlaybackSource("Extension", "https://cdn.test/video", subtitles = listOf(
            CloudStreamSubtitle("https://subs.test/track.srt|USER-AGENT=old&X-Bad=bad%0D%0AInjected%3Ayes", "hi", "Hindi",
                mapOf("user-agent" to "new", "Cookie" to "token=kept")),
        )).toStreamItem("provider", "Provider")
        val headers = stream.externalSubtitles.single().headers.orEmpty()
        assertEquals(1, headers.keys.count { it.equals("User-Agent", true) })
        assertEquals("new", headers["user-agent"])
        assertEquals("token=kept", headers["Cookie"])
        assertFalse(headers.containsKey("X-Bad"))
    }

    @Test fun readyRequiresDecodableVideoAndDoesNotSilentlyIgnoreUnsupportedAudio() {
        assertNotNull(cloudStreamTrackReadinessError(false, false, true, true))
        assertNotNull(cloudStreamTrackReadinessError(true, false, true, true))
        assertNotNull(cloudStreamTrackReadinessError(true, true, true, false))
        assertNull(cloudStreamTrackReadinessError(true, true, true, true))
        assertNull(cloudStreamTrackReadinessError(true, true, false, false))
    }

}
