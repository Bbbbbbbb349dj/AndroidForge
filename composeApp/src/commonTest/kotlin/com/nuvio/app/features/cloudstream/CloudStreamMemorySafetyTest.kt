package com.nuvio.app.features.cloudstream

import com.nuvio.app.features.streams.fastCloudStreamSourcesToStreamItems
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class CloudStreamMemorySafetyTest {
    @Test fun sharedAbsoluteSubtitleListIsConvertedOncePerSnapshot() {
        val subtitles = listOf(CloudStreamSubtitle("https://captions.example/en.vtt", "English"))
        val sources = List(269) { index ->
            CloudStreamPlaybackSource("Mirror $index", "https://video.example/$index/master.m3u8",
                subtitles = subtitles, isHls = true)
        }
        val mapped = fastCloudStreamSourcesToStreamItems("provider", "Test", sources)
        assertEquals(269, mapped.size)
        assertEquals(sources.map { it.url }, mapped.map { it.url })
        assertSame(mapped.first().externalSubtitles, mapped.last().externalSubtitles)
        assertEquals("en", mapped.first().externalSubtitles.single().language)
    }

    @Test fun relativeSubtitleUrlsAndReferersStaySourceSpecific() {
        val subtitles = listOf(CloudStreamSubtitle("caption.vtt", "English"))
        val sources = listOf(
            CloudStreamPlaybackSource("A", "https://a.example/path/master.m3u8", referer = "https://a.example/", subtitles = subtitles),
            CloudStreamPlaybackSource("B", "https://b.example/path/master.m3u8", referer = "https://b.example/", subtitles = subtitles),
        )
        val mapped = fastCloudStreamSourcesToStreamItems("provider", "Test", sources)
        assertEquals("https://a.example/path/caption.vtt", mapped[0].externalSubtitles.single().url)
        assertEquals("https://b.example/path/caption.vtt", mapped[1].externalSubtitles.single().url)
        assertEquals("https://a.example/", mapped[0].externalSubtitles.single().headers?.get("Referer"))
        assertEquals("https://b.example/", mapped[1].externalSubtitles.single().headers?.get("Referer"))
    }
}
