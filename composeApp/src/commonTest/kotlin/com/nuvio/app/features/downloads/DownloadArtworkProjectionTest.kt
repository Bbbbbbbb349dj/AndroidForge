package com.nuvio.app.features.downloads

import kotlin.test.*

class DownloadArtworkProjectionTest {
    private fun item() = DownloadItem(
        id = "stable", contentType = "movie", parentMetaId = "polar", parentMetaType = "movie",
        videoId = "polar", title = "The Polar Express", poster = "old", streamTitle = "source",
        providerName = "provider", sourceUrl = "https://example.test/video", fileName = "original.mkv",
        status = DownloadStatus.Downloading, downloadedBytes = 1234L, createdAtEpochMs = 1L,
        updatedAtEpochMs = 1L,
    )

    @Test fun progressDoesNotChangeArtworkIdentityOrTransferData() {
        val original = item()
        val updated = original.copy(downloadedBytes = 5678L, updatedAtEpochMs = 2L)
        assertEquals(original.artworkKey(), updated.artworkKey())
        val metadata = StoredOfflineMeta("polar", "The Polar Express", "movie", poster = "correct")
        val projection = original.artworkKey().resolve(metadata, null)
        assertEquals(updated.copy(poster = "correct", episodeThumbnail = "correct"), projection.applyTo(updated))
    }

    @Test fun incompatibleMetadataIsNotDisplayedAndManualCorrectionWins() {
        val key = item().artworkKey()
        val wrong = StoredOfflineMeta("polar", "Polar", "series", poster = "wrong")
        assertNull(key.resolve(wrong, null).poster)
        assertEquals("manual", key.resolve(wrong, MediaCorrection("The Polar Express", poster = "manual")).poster)
        assertNull(key.resolve(wrong, MediaCorrection("The Polar Express")).poster)
    }
}
