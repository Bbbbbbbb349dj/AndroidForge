package com.nuvio.app.features.downloads

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.streams.StreamItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BatchPlanProgressTest {
    private fun plan(count: Int, status: (Int) -> EpisodePlanStatus?): BatchDownloadPlan {
        val episodes = (1..count).map { n -> MetaVideo(id = "fixture:$n", title = "Episode $n", season = (n - 1) / 12 + 1, episode = (n - 1) % 12 + 1) }
        val grouped = episodes.groupBy { requireNotNull(it.season) }
        return BatchDownloadPlan(
            meta = MetaDetails(id = "fixture", type = "series", name = "Fixture", videos = episodes),
            availableSeasons = grouped.keys.toList(), seasonsToSource = grouped.keys.toList(), episodesBySeason = grouped,
            selectedEpisodeKeys = episodes.map { it.batchKey(requireNotNull(it.season)) }.toSet(),
            seasonPlans = grouped.mapValues { (season, videos) -> PlannedSeasonEpisodes(season, videos.mapNotNull { video ->
                val n = video.id.substringAfter(':').toInt()
                status(n)?.let { state -> PlannedEpisodeItem(video, state,
                    streamCandidate = if (state == EpisodePlanStatus.Ready) StreamItem(name = "Fixture", url = "https://fixture.invalid/$n", addonName = "Fixture", addonId = "fixture") else null,
                    isWaitingForScan = state == EpisodePlanStatus.Loading)
                }
            }) },
        )
    }

    @Test fun twoReadyEpisodesCannotSilentlyQueueAndDiscardFortySixPendingOnes() {
        val plan = plan(48) { if (it <= 2) EpisodePlanStatus.Ready else EpisodePlanStatus.Loading }
        assertEquals(48, plan.sourceProgress.total)
        assertEquals(2, plan.sourceProgress.ready)
        assertEquals(46, plan.sourceProgress.waiting)
        assertFalse(plan.sourceProgress.canQueue)
        assertEquals(BatchQueueResult.StillScanning, plan.queueBlockReason(false))
        assertEquals(BatchQueueResult.StillScanning, plan.queueBlockReason(true))
    }

    @Test fun unopenedSeasonsAreCountedAsWaitingRatherThanLost() {
        val plan = plan(48) { if (it <= 12) EpisodePlanStatus.Ready else null }
        assertEquals(36, plan.sourceProgress.pending)
        assertEquals(BatchQueueResult.StillScanning, plan.queueBlockReason(false))
    }

    @Test fun partialQueueRequiresExplicitConsentAfterAllScansSettle() {
        val plan = plan(48) { if (it == 7) EpisodePlanStatus.NoSourceFound else EpisodePlanStatus.Ready }
        assertEquals(47, plan.sourceProgress.ready)
        assertEquals(1, plan.sourceProgress.missing)
        assertEquals(BatchQueueResult.MissingSources, plan.queueBlockReason(false))
        assertNull(plan.queueBlockReason(true))
    }

    @Test fun allTwentyEightAndFortyEightEpisodeTargetsAreRepresented() {
        for (count in listOf(28, 48)) {
            val plan = plan(count) { EpisodePlanStatus.Ready }
            assertEquals(count, plan.sourceProgress.total)
            assertEquals(count, plan.sourceProgress.ready)
            assertEquals(0, plan.sourceProgress.pending)
            assertTrue(plan.sourceProgress.canQueue)
            assertNull(plan.queueBlockReason(false))
        }
    }

    @Test fun existingDownloadsDoNotBecomeMissingOrPendingWork() {
        val plan = plan(28) { if (it <= 2) EpisodePlanStatus.AlreadyDownloaded else EpisodePlanStatus.Ready }
        assertEquals(2, plan.sourceProgress.skipped)
        assertEquals(26, plan.sourceProgress.ready)
        assertEquals(0, plan.sourceProgress.missing)
        assertNull(plan.queueBlockReason(false))
    }
}
