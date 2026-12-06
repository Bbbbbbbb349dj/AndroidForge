package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MediaResponseValidationTest {
    @Test fun automaticQualityKeepsTheAdaptiveMaster() {
        val state = PlayerQualitySelectionState(sourceUrl = "https://media.test/master.m3u8",
            variants = listOf(PlayerQualityVariant("hd", "1080p", 1920, 1080, 4_000_000L, "avc1", null,
                "https://media.test/hd.m3u8", "file:///temporary.m3u8")), recommendedVariantId = "hd")
        assertEquals(state.sourceUrl, state.playbackUrlFor(null))
        assertEquals(state.sourceUrl, state.playbackUrlFor(PlayerQualityAutoId))
        assertEquals("file:///temporary.m3u8", state.playbackUrlFor("hd"))
    }

    @Test fun offsetsAboveFourGiBAreNotNarrowedToInt() {
        val range = MediaResponseValidation.parseContentRange("bytes 5000000000-5000061439/6000000000")!!
        assertEquals(5_000_000_000L, range.start)
        assertEquals(61_440L, range.length)
        assertNull(problem("bytes=5000000000-5000061439", 206, "bytes 5000000000-5000061439/6000000000", 61_440L))
    }

    @Test fun malformedOverflowingOrImpossibleContentRangesFail() {
        for (value in listOf(null, "bytes */100", "bytes 9-1/20", "bytes 1-20/20", "bytes -1-9/20",
            "bytes 0-9223372036854775807/*", "bytes 9223372036854775808-9999999999999999999/*",
            "items 0-9/10", "bytes 0-9/0", "bytes 0-9/9223372036854775808")) {
            assertNull(MediaResponseValidation.parseContentRange(value), value)
        }
    }

    @Test fun wrongStartWrongLengthAndOversizedRangeFail() {
        assertNotNull(problem("bytes=100-199", 206, "bytes 99-198/300", 100))
        assertNotNull(problem("bytes=100-199", 206, "bytes 100-199/300", 99))
        assertNotNull(problem("bytes=100-199", 206, "bytes 100-200/300", 101))
        assertNotNull(problem("bytes=100-199", 206, "bytes 100-149/300", 50))
        assertNull(problem("bytes=100-199", 206, "bytes 100-149/150", 50))
    }

    @Test fun ignoredTailOrBoundedIndexNeverBecomesFullDownload() {
        assertNotNull(problem("bytes=5000000000-", 200, null, 6_000_000_000L))
        assertNotNull(problem("bytes=0-1023", 200, null, 6_000_000_000L))
        assertNotNull(problem("bytes=0-1023", 200, null, null))
        assertNull(problem("bytes=0-", 200, null, 6_000_000_000L))
        assertNull(problem("bytes=0-1023", 200, null, 512L))
        assertNull(problem("bytes=0-9223372036854775807", 200, null, Long.MAX_VALUE))
    }

    @Test fun malformedRequestsAndEncodedRangesFail() {
        for (value in listOf("bytes=-1-9", "bytes=9-1", "bytes=0-999999999999999999999999", "bytes=0-1,5-6")) {
            assertNotNull(problem(value, 206, "bytes 0-1/10", 2))
        }
        assertNotNull(MediaResponseValidation.rangeProblem("bytes=0-9", 206, "bytes 0-9/10", 10, "gzip"))
        assertNull(MediaResponseValidation.rangeProblem("bytes=0-9", 206, "bytes 0-9/10", 10, "identity"))
    }

    @Test fun errorStatusesRemainHttpErrorsIncludingRange416() {
        for (status in listOf(401, 403, 404, 410, 416, 429, 500, 503)) {
            assertNull(problem("bytes=100-", status, null, 20))
        }
    }

    @Test fun confirmedErrorDocumentsAreRejectedIndependentlyOfMime() {
        for (text in listOf("<!DOCTYPE html><title>404</title>", " \n<html>Not found</html>",
            "\uFEFF<head><title>Denied</title>", "{\"error\":\"expired\"}", "[{\"message\":\"not found\"}]",
            "<?xml version=\"1.0\"?><Error><Code>AccessDenied</Code></Error>", "<Error>Missing</Error>")) {
            assertNotNull(MediaResponseValidation.errorDocument(text.encodeToByteArray()), text)
        }
    }

    @Test fun realMediaPlaylistsAndSubtitlesAreNotClassifiedByMimeOrTextAlone() {
        for (text in listOf("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\nsegment.ts",
            "<?xml version=\"1.0\"?><MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\">",
            "<tt xmlns=\"http://www.w3.org/ns/ttml\">", "WEBVTT\n\n00:00.000 --> 00:01.000\nHello",
            "[Script Info]\nScriptType: v4.00+", "1\n00:00:00,000 --> 00:00:01,000\nHello")) {
            assertNull(MediaResponseValidation.errorDocument(text.encodeToByteArray()), text)
        }
        assertNull(MediaResponseValidation.errorDocument(byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte())))
        assertNull(MediaResponseValidation.errorDocument(byteArrayOf(0, 0, 0, 24, 102, 116, 121, 112)))
        assertNull(MediaResponseValidation.errorDocument(byteArrayOf(0x47, 0x40, 0, 0x10)))
    }

    private fun problem(request: String?, status: Int, range: String?, length: Long?) =
        MediaResponseValidation.rangeProblem(request, status, range, length, null)
}
