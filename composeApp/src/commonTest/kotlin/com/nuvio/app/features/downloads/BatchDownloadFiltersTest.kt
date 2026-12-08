package com.nuvio.app.features.downloads

import com.nuvio.app.features.streams.*
import kotlin.test.*

class BatchDownloadFiltersTest {
    private fun stream(label: String, source: String = "Provider", episode: Int = 1) = StreamItem(
        name = label, sourceName = "$source Episode $episode 1080p", title = label,
        url = "https://fixture.invalid/$episode", addonId = "cloudstream:fixture", addonName = "Fixture")
    private val device = SmartDeviceProfile(SmartScreenInfo(1920,1080,emptySet(),false,false,false,false,false), true, 4096)

    @Test fun labelledUnsupportedCodecsHdrAndResolutionAreExcludedForDevice() {
        assertTrue(stream("1080p H264 English").isBatchDeviceSuitable(device))
        assertFalse(stream("1080p HEVC English").isBatchDeviceSuitable(device))
        assertFalse(stream("1080p AV1 English").isBatchDeviceSuitable(device))
        assertFalse(stream("1080p HDR10 English").isBatchDeviceSuitable(device))
        assertFalse(stream("2160p H264 English").isBatchDeviceSuitable(device))
        assertTrue(stream("Unknown format").isBatchDeviceSuitable(device))
    }

    @Test fun sourceFilterIsStableAcrossEpisodeNumbersButNotAcrossExtractors() {
        val key = stream("1080p English", "Alpha",1).batchFilterSourceKey()
        val filter = BatchDownloadFilters(sourceKey = key)
        assertTrue(stream("1080p English", "Alpha",12).matchesBatchDownloadFilters(filter))
        assertFalse(stream("1080p English", "Beta",12).matchesBatchDownloadFilters(filter))
    }

    @Test fun languageFilterRequiresReportedLanguageRatherThanTreatingMultiAsEveryLanguage() {
        val filter = BatchDownloadFilters(languageCode = "hi")
        assertTrue(stream("1080p Hindi English").matchesBatchDownloadFilters(filter))
        assertFalse(stream("1080p Japanese").matchesBatchDownloadFilters(filter))
        assertFalse(stream("1080p MULTI").matchesBatchDownloadFilters(filter))
        assertTrue(stream("Unknown language").matchesBatchDownloadFilters(BatchDownloadFilters()))
    }
}
