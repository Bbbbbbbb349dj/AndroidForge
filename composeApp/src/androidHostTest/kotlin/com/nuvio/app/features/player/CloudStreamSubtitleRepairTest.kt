@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.player

import android.app.Application
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser
import com.lagradost.cloudstream3.ui.player.CustomDecoder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CloudStreamSubtitleRepairTest {
    private fun parse(body: String, mime: String, delay: Long = 0): List<CuesWithTiming> {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val padded = byteArrayOf(0, 1, 2) + bytes + byteArrayOf(3, 4)
        val output = mutableListOf<CuesWithTiming>()
        CustomDecoder.subtitleOffset = delay
        try {
            CustomDecoder(Format.Builder().setSampleMimeType(mime).build()).parse(
                padded, 3, bytes.size, SubtitleParser.OutputOptions.allCues(), { output.add(it) },
            )
        } finally { CustomDecoder.subtitleOffset = 0 }
        return output
    }

    @Test fun utf8CuesAreNotTruncatedAfterConversion() {
        val text = "हिन्दी 日本語 café"
        val cues = parse("1\n00:00:01,000 --> 00:00:03,000\n$text\n", MimeTypes.APPLICATION_SUBRIP)
        assertTrue(cues.flatMap { it.cues }.any { it.text.toString().contains(text) })
        assertEquals(1_000_000L, cues.first().startTimeUs)
    }

    @Test fun webvttHandlesSlicesAndPositiveDelay() {
        val cues = parse("WEBVTT\n\n00:01.000 --> 00:03.000\nVisible\n", MimeTypes.TEXT_VTT, 500)
        assertTrue(cues.flatMap { it.cues }.any { it.text.toString().contains("Visible") })
        assertEquals(1_500_000L, cues.first().startTimeUs)
    }

    @Test fun shortSubtitlePacketsDoNotThrowSubstringErrors() {
        // A short blank cue is legal; no substring(0, 10/30) may be attempted.
        parse("\n", MimeTypes.APPLICATION_SUBRIP)
    }

    @Test fun assTextParsesWithNonAsciiCharacters() {
        val body = """
            [Script Info]
            ScriptType: v4.00+
            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: Default,Arial,24,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,1,0,2,10,10,10,1
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,日本語
        """.trimIndent()
        val cues = parse(body, MimeTypes.TEXT_SSA)
        assertTrue(cues.flatMap { it.cues }.any { it.text.toString().contains("日本語") })
    }
    @Test fun originalExtractorMetadataIsScopedToRequestCredentials(): Unit = kotlinx.coroutines.runBlocking {
        val url = "https://cdn.test/shared-metadata"
        val first = com.lagradost.cloudstream3.utils.newExtractorLink("First", "First", url) {
            headers = mapOf("Cookie" to "session=first")
            referer = "https://provider.test/"
        }
        val second = com.lagradost.cloudstream3.utils.newExtractorLink("Second", "Second", url) {
            headers = mapOf("Cookie" to "session=second")
            referer = "https://provider.test/"
        }
        val store = com.nuvio.app.features.cloudstream.CloudStreamExtractedLinkStore
        store.put(first)
        store.put(second)
        assertSame(first, store.get(url, mapOf("cookie" to "session=first", "referer" to "https://provider.test/")))
        assertSame(second, store.get(url, mapOf("Cookie" to "session=second", "Referer" to "https://provider.test/")))
        assertNull(store.get(url, mapOf("Cookie" to "unknown")))
    }

}
