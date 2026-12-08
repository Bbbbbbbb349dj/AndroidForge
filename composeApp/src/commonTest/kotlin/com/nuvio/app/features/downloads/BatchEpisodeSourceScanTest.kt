package com.nuvio.app.features.downloads

import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceUntilIdle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BatchEpisodeSourceScanTest {
    private fun link(episode: Int) = StreamItem(name = "Hindmoviez", url = "https://fixture.invalid/episode-$episode", addonName = "Fixture", addonId = "fixture")

    @Test fun fiveEpisodesAdvancePastTwoExtractorsThatNeverFinish() = runTest {
        val slots = Semaphore(2)
        val started = mutableListOf<Int>()
        val results = mutableMapOf<Int, List<StreamItem>>()
        (5..9).forEach { episode -> launch {
            slots.withPermit {
                started += episode
                results[episode] = scanBatchEpisodeSources(90_000, 1_000, { it.isNotEmpty() }, {}) { progress ->
                    progress(listOf(link(episode)))
                    awaitCancellation()
                }
            }
        } }
        runCurrent()
        assertEquals(listOf(5, 6), started)
        advanceTimeBy(1_001); runCurrent()
        assertEquals(listOf(5, 6, 7, 8), started)
        advanceTimeBy(2_001); runCurrent()
        assertEquals((5..9).toList(), started)
        assertEquals((5..9).toSet(), results.keys)
        results.forEach { (ep, streams) -> assertEquals("https://fixture.invalid/episode-$ep", streams.single().url) }
        assertEquals(2, slots.availablePermits)
    }

    @Test fun twentyEightAndFortyEightEpisodeBatchesSettleWithoutExceedingScanConcurrency() = runTest {
        for (count in listOf(28, 48)) {
            val slots = Semaphore(2)
            var active = 0
            var peak = 0
            val settled = mutableMapOf<Int, List<StreamItem>>()
            (1..count).forEach { episode -> launch {
                slots.withPermit {
                    active++; peak = maxOf(peak, active)
                    try {
                        settled[episode] = scanBatchEpisodeSources(90_000, 1_000, { it.isNotEmpty() }, {}) { progress ->
                            // One genuinely unavailable episode gets its full bounded budget.
                            if (episode != 3) progress(listOf(link(episode)))
                            awaitCancellation()
                        }
                    } finally { active-- }
                }
            } }
            advanceUntilIdle()
            assertEquals(count, settled.size)
            assertTrue(settled.getValue(3).isEmpty())
            assertEquals(count - 1, settled.values.count { it.isNotEmpty() })
            assertEquals(2, peak)
            assertEquals(0, active)
            assertEquals(2, slots.availablePermits)
        }
    }

    @Test fun cancellingChosenEpisodeImmediatelyReleasesSlotForNextEpisode() = runTest {
        val slots = Semaphore(1)
        var nextStarted = false
        val first = launch { slots.withPermit {
            scanBatchEpisodeSources(90_000, isUsable = { false }, onProgress = {}) { awaitCancellation() }
        } }
        launch { slots.withPermit { nextStarted = true } }
        runCurrent()
        assertFalse(nextStarted)
        first.cancel()
        runCurrent()
        assertTrue(nextStarted)
        assertEquals(1, slots.availablePermits)
    }

    @Test fun wholeLookupHasDeadlineEvenBeforeFirstProgressAndRetainsPartialResults() = runTest {
        val noResult = scanBatchEpisodeSources(100, isUsable = { false }, onProgress = {}) { awaitCancellation() }
        assertTrue(noResult.isEmpty())
        val partial = scanBatchEpisodeSources(100, isUsable = { false }, onProgress = {}) { progress ->
            progress(listOf(link(7)))
            awaitCancellation()
        }
        assertEquals(link(7), partial.single())
    }

    @Test fun unrelatedPartialResultsDoNotEndSearchForChosenSourceEarly() = runTest {
        var finished = false
        val work = launch {
            scanBatchEpisodeSources(90_000, 100, { streams -> streams.any { it.name == "Chosen" } }, {}) { progress ->
                progress(listOf(link(8)))
                awaitCancellation()
            }
            finished = true
        }
        runCurrent(); advanceTimeBy(1_000); runCurrent()
        assertFalse(finished)
        work.cancel(); runCurrent()
    }
}
