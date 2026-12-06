package com.nuvio.app.features.downloads

import kotlin.test.*

class DownloadUxRepairTest {
    private fun item(status: DownloadStatus, episode: Boolean) = DownloadItem(
        id = "stable-transfer-id", contentType = if (episode) "series" else "movie",
        parentMetaId = "title", parentMetaType = if (episode) "series" else "movie",
        videoId = "title:1:2", title = "Title", seasonNumber = if (episode) 1 else null,
        episodeNumber = if (episode) 2 else null, streamTitle = "Source", providerName = "Provider",
        sourceUrl = "https://example.test/video", fileName = "stable-file.mkv", status = status,
        downloadedBytes = 1234L, createdAtEpochMs = 1L, updatedAtEpochMs = 1L,
    )

    @Test fun repeatTapsNeverReplaceRunningOrCompletedMoviesAndEpisodes() {
        listOf(false, true).forEach { episode ->
            listOf(DownloadStatus.Downloading, DownloadStatus.Queued).forEach { status ->
                assertEquals(DownloadEnqueueResult.AlreadyQueued, repeatedDownloadResult(item(status, episode), "https://other.test/new"))
            }
            assertEquals(DownloadEnqueueResult.AlreadyDownloaded, repeatedDownloadResult(item(DownloadStatus.Completed, episode), "https://other.test/new"))
        }
    }

    @Test fun matchingPausedAndFailedTransfersResumeButDifferentLinksDoNotReuseBytes() {
        listOf(DownloadStatus.Paused, DownloadStatus.Failed).forEach { status ->
            val old = item(status, true)
            assertEquals(DownloadEnqueueResult.Resumed, repeatedDownloadResult(old, old.sourceUrl))
            assertNull(repeatedDownloadResult(old, "https://other.test/new"))
            assertEquals(1234L, old.downloadedBytes)
        }
    }

    @Test fun cancelledAttemptCallbacksCannotOverwriteResumedOrRemovedItems() {
        val registry = DownloadAttemptRegistry()
        val before = registry.begin("id")
        registry.invalidate("id")
        val resumed = registry.begin("id")
        assertFalse(registry.isCurrent("id", before))
        assertTrue(registry.isCurrent("id", resumed))
        registry.clear()
        assertFalse(registry.isCurrent("id", resumed))
    }
}
