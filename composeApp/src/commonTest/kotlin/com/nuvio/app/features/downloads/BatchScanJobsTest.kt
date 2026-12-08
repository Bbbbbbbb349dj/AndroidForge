package com.nuvio.app.features.downloads

import kotlinx.coroutines.Job
import kotlin.test.*

class BatchScanJobsTest {
    @Test fun replacingOneEpisodeCancelsOnlyItsOldWorkerAndPreservesOtherEpisodes() {
        val scans = BatchScanJobs<String>()
        val previous = Job()
        val otherEpisode = Job()
        val replacement = Job()
        scans["episode-1"] = previous
        scans["episode-2"] = otherEpisode
        scans["episode-1"] = replacement
        assertTrue(previous.isCancelled)
        assertTrue(otherEpisode.isActive)
        assertTrue(replacement.isActive)
        assertSame(replacement, scans["episode-1"])
        assertSame(otherEpisode, scans["episode-2"])
        assertEquals(setOf("episode-1", "episode-2"), scans.keys)
        scans.values.forEach { it.cancel() }
        scans.clear()
        assertTrue(scans.keys.isEmpty())
    }
}
