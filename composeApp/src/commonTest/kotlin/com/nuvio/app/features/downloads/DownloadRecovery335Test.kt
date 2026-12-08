package com.nuvio.app.features.downloads

import com.nuvio.app.features.streams.StreamItem
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlin.test.*

class DownloadRecovery335Test {
    private fun stream(quality: Int = 1080, addon: String = "cloudstream:fixture", source: String = "Host A", url: String = "https://fixture.invalid/new.mp4") =
        StreamItem(name = "Exact source S01E02 ${quality}p", sourceName = source, url = url,
            addonId = addon, addonName = "Fixture")

    private fun item(id: Int = 2) = DownloadItem(
        id = "$id", contentType = "series", parentMetaId = "tt1234567", parentMetaType = "series",
        videoId = "tt1234567:1:$id", title = "Show", seasonNumber = 1, episodeNumber = id,
        streamTitle = "  Host A · 1080p ✨\nOriginal CASE  ", providerName = "Fixture",
        sourceUrl = "https://fixture.invalid/expired.mp4", fileName = "$id.mp4", status = DownloadStatus.Queued,
        createdAtEpochMs = id.toLong(), updatedAtEpochMs = 1,
        sourceRefreshPreference = BatchSourcePreference.from(stream()), sourceProfileId = 0, sourceAccountId = "fixture_account",
        sourceResolvedAtEpochMs = 1,
    )

    @Test fun notificationLabelAndSavedRecipeRoundTripWithoutNormalization() {
        val original = item()
        val restored = Json.decodeFromString<DownloadItem>(Json.encodeToString(original))
        assertEquals(original, restored)
        assertEquals("  Host A · 1080p ✨\nOriginal CASE  ", restored.notificationSourceTitle)
        assertEquals("Show", original.copy(streamTitle = "").notificationSourceTitle)
        val legacy = Json.encodeToString(original.copy(sourceRefreshPreference = null, sourceProfileId = null, sourceResolvedAtEpochMs = 0))
        assertNull(Json.decodeFromString<DownloadItem>(legacy).sourceRefreshPreference)
        assertFalse(Json.decodeFromString<DownloadItem>(legacy).needsQueuedSourceRefresh(999_999L))
    }

    @Test fun renewalKeepsEpisodeSourceTitleProgressAndFileIdentity() {
        val original = item().copy(downloadedBytes = 5, totalBytes = 11)
        val renewed = assertNotNull(renewedDownloadSource(original, listOf(stream()), 500_000))
        assertEquals("https://fixture.invalid/new.mp4", renewed.sourceUrl)
        assertEquals(original.videoId, renewed.videoId)
        assertEquals(original.episodeNumber, renewed.episodeNumber)
        assertEquals(original.fileName, renewed.fileName)
        assertEquals(original.streamTitle, renewed.streamTitle)
        assertEquals(5L, renewed.downloadedBytes)
        assertEquals(11L, renewed.totalBytes)
        assertFalse(renewed.needsQueuedSourceRefresh(500_001))
        assertTrue(renewed.needsQueuedSourceRefresh(800_001))
    }

    @Test fun renewalNeverFallsBackToAnotherQualityProviderHostOrAdaptivePartial() {
        val original = item()
        assertNull(renewedDownloadSource(original, listOf(stream(720)), 500_000))
        assertNull(renewedDownloadSource(original, listOf(stream(addon = "cloudstream:other")), 500_000))
        assertNull(renewedDownloadSource(original, listOf(stream(source = "Host B")), 500_000))
        assertNull(renewedDownloadSource(original.copy(streamFormat = "hls", downloadedBytes = 1), listOf(stream()), 500_000))
        assertNull(renewedDownloadSource(original, listOf(stream(url = "https://fixture.invalid/new.m3u8")), 500_000))
        assertNull(renewedDownloadSource(original.copy(sourceRefreshPreference = null), listOf(stream()), 500_000))
    }

    @Test fun boundedQueuesDrain48_100_1000EpisodesWithoutLossOrDuplicateStarts() {
        for (count in listOf(48, 100, 1000)) {
            var queue = (1..count).map(::item)
            val started = mutableSetOf<String>()
            val policy = DownloadQueuePolicy(4, 4, 1, true)
            while (queue.any { it.status == DownloadStatus.Queued }) {
                val picks = policy.itemsToStart(queue)
                assertTrue(picks.isNotEmpty())
                assertTrue(picks.size <= 4)
                val ids = picks.map { it.id }.toSet()
                picks.forEach { assertTrue(started.add(it.id)) }
                // A stalled/expired episode failing must release its slot just like completion.
                queue = queue.map { if (it.id in ids) it.copy(status = if (it.episodeNumber!! % 7 == 0) DownloadStatus.Failed else DownloadStatus.Completed) else it }
            }
            assertEquals(count, started.size)
            assertEquals(count, queue.size)
        }
    }

    @Test fun unlimitedPolicyDoesNotImposeAnArtificial48_100_1000ItemCap() {
        for (count in listOf(48, 100, 1000)) {
            assertEquals(count, DownloadQueuePolicy(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE, true)
                .itemsToStart((1..count).map(::item)).size)
        }
    }

    @Test fun trickleHasBoundedRecoveryButNormalProgressHasNoTotalDurationCap() {
        val trickle = DownloadProgressWindow(0)
        assertFalse(trickle.isStalled(1, 60_000))
        assertFalse(trickle.isStalled(1, 120_000))
        assertTrue(trickle.isStalled(1, 180_000))
        val progressing = DownloadProgressWindow(0)
        for (minute in 1L..1000L) assertFalse(progressing.isStalled(65_536, minute * 60_000))
    }
}
