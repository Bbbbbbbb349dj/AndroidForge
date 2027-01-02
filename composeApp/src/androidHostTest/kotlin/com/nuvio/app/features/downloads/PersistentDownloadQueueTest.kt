package com.nuvio.app.features.downloads

import android.app.Application
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PersistentDownloadQueueTest {
    @get:Rule val temporary = TemporaryFolder()
    private val stores = java.util.concurrent.CopyOnWriteArrayList<AndroidDownloadStore>()
    @org.junit.After fun closeStores() { stores.forEach { it.close() } }
    private fun store(root: File) = AndroidDownloadStore(root, encrypt = { it }, decrypt = { it }).also { stores.add(it) }
    private fun item(index: Int) = DownloadItem(id = "fixture-$index", fileName = "fixture-$index.mp4", contentType = "series",
        parentMetaId = "series", parentMetaType = "series", videoId = "series:1:$index", title = "Fixture", seasonNumber = 1,
        episodeNumber = index, streamTitle = "Exact release", providerName = "Fixture", sourceUrl = "https://fixture.invalid/$index",
        status = DownloadStatus.Queued, createdAtEpochMs = index.toLong(), updatedAtEpochMs = 1)

    @Test fun restoredArchiveRetainsLocalInputAndRejectsStalePublication() {
        val dir = temporary.newFolder()
        val episode = item(2).copy(status = DownloadStatus.Failed)
        val journal = ArchiveJournal("content://fixture/archive", 852903290L, "ZIP")
        val initial = store(dir)
        repeat(2) {
            initial.importQueue(listOf(episode), 1, "content://fixture/tree", mapOf(episode.id to journal))
        }
        val restored = store(dir)
        val before = restored.transfers.value.values.single()
        assertEquals(journal, before.archiveJournal)
        val active = restored.begin(episode)
        assertEquals(journal, active.archiveJournal)
        assertNull(restored.update(episode.fileName, before.generation) { it.copy(archiveJournal = null) })
        assertEquals(journal, store(dir).get(episode.fileName)?.archiveJournal)
    }

    @Test fun batches28And48And100SurviveStoreRecreationAndDrainDespiteOneBadEpisode() {
        for (size in listOf(28, 48, 100)) {
            val dir = temporary.newFolder()
            val first = store(dir)
            first.importQueue((1..size).map(::item), 1, null)
            assertEquals(size, store(dir).transfers.value.size)
            val recreated = store(dir)
            val policy = DownloadQueuePolicy(3, 2, 3, true)
            while (recreated.transfers.value.values.any { it.item.status == DownloadStatus.Queued }) {
                val picked = policy.itemsToStart(recreated.transfers.value.values.map { it.item })
                assertTrue(picked.isNotEmpty())
                picked.forEach { selected ->
                    val run = recreated.begin(selected)
                    recreated.update(selected.fileName, run.generation) { it.copy(item = it.item.copy(
                        status = if (selected.episodeNumber == 3) DownloadStatus.Failed else DownloadStatus.Completed)) }
                }
            }
            val restored = store(dir).transfers.value.values
            assertEquals(size - 1, restored.count { it.item.status == DownloadStatus.Completed })
            assertEquals(1, restored.count { it.item.status == DownloadStatus.Failed })
        }
    }

    @Test fun upgradeImportsUnstartedHistoryAcrossProfilesOnlyOnceAndPreservesOwnedJobs() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val preferences = context.getSharedPreferences("nuvio_downloads", android.content.Context.MODE_PRIVATE)
        preferences.edit().clear()
            .putString("downloads_payload_1", DownloadsCodec.encodePayload(listOf(item(1), item(2))))
            .putString("downloads_payload_2", DownloadsCodec.encodePayload(listOf(item(3).copy(status = DownloadStatus.Paused))))
            .putString("download_location_uri_2", "content://fixture/second-profile")
            .commit()
        val directory = temporary.newFolder()
        val queue = store(directory)
        val active = queue.begin(item(1))
        queue.update(active.item.fileName, active.generation) { it.copy(item = it.item.copy(downloadedBytes = 6543)) }
        queue.importLegacyHistory(context)
        assertEquals(3, queue.transfers.value.size)
        assertEquals(active.generation, queue.get(active.item.fileName)?.generation)
        assertEquals(6543L, queue.get(active.item.fileName)?.item?.downloadedBytes)
        assertEquals(DownloadStatus.Queued, queue.get(item(2).fileName)?.item?.status)
        assertEquals(2, queue.get(item(3).fileName)?.ownerProfileId)
        assertEquals(DownloadStatus.Paused, queue.get(item(3).fileName)?.item?.status)
        assertEquals("content://fixture/second-profile", queue.get(item(3).fileName)?.exportTreeUri)
        queue.remove(item(2).fileName)
        store(directory).also { recreated ->
            recreated.importLegacyHistory(context)
            assertNull(recreated.get(item(2).fileName), "A deleted row must not be resurrected from the retained migration backup")
        }
    }

    @Test fun pauseAndRetryInvalidateOldExecutionGenerationWithoutDiscardingSavedBytes() {
        val dir = temporary.newFolder(); val first = store(dir)
        first.importQueue(listOf(item(1)), 1, "content://fixture/location")
        val running = first.begin(item(1))
        first.update(running.item.fileName, running.generation) { it.copy(item = it.item.copy(downloadedBytes = 12345)) }
        first.command(running.item.copy(status = DownloadStatus.Paused))
        assertNull(first.update(running.item.fileName, running.generation) { it.copy(item = it.item.copy(status = DownloadStatus.Completed)) })
        val paused = assertNotNull(store(dir).get(running.item.fileName))
        assertEquals(12345, paused.item.downloadedBytes)
        assertEquals(DownloadStatus.Paused, paused.item.status)
        assertEquals("content://fixture/location", paused.exportTreeUri)
    }

    @Test fun recoveredQueuedTransferPreservesRetryAndPartialIdentity() {
        val dir = temporary.newFolder()
        val queue = store(dir)
        queue.importQueue(listOf(item(1)), 1, "content://fixture/location")
        val running = queue.begin(item(1))
        val recovered = assertNotNull(queue.update(running.item.fileName, running.generation) {
            it.copy(item = it.item.copy(status = DownloadStatus.Queued, downloadedBytes = 12345),
                retryCount = 2, retryNotBeforeEpochMs = 98765, validator = "fixture-validator",
                partialDocumentUri = "content://fixture/partial")
        })
        val resumed = store(dir).begin(recovered.item)
        assertEquals(12345L, resumed.item.downloadedBytes)
        assertEquals(2, resumed.retryCount)
        assertEquals(98765L, resumed.retryNotBeforeEpochMs)
        assertEquals("fixture-validator", resumed.validator)
        assertEquals("content://fixture/partial", resumed.partialDocumentUri)
        assertTrue(resumed.generation != running.generation)
    }

    @Test fun replacementBudgetAndPreferencesSurviveProcessRecreation() {
        val directory = temporary.newFolder()
        val queue = store(directory)
        val candidate = item(1).copy(recoveryFilters = BatchDownloadFilters(
            quality = "1080p", languageCode = "en", maximumSizeMb = 1500,
            saveSubtitles = false, saveSkipMarkers = true))
        val running = queue.begin(candidate)
        queue.update(running.item.fileName, running.generation) { it.copy(item = it.item.copy(
            recoveryAttempted = true, recoverySearchInProgress = true)) }
        val recovered = assertNotNull(store(directory).get(running.item.fileName))
        assertTrue(recovered.item.recoveryAttempted)
        assertTrue(recovered.item.recoverySearchInProgress)
        assertEquals(candidate.recoveryFilters, recovered.item.recoveryFilters)
        assertFalse(recovered.item.replacementSelected)
    }


    @Test fun thirtyEpisodePauseAndResumeSurviveReopen() {
        val dir = temporary.newFolder()
        val db = store(dir)
        val batch = (1..30).map(::item)
        db.importQueue(batch, 1, null)
        val owners = batch.take(2).map { db.begin(it) }
        assertEquals(30, db.commands(batch.map { it.copy(status = DownloadStatus.Paused) }).size)
        owners.forEach { row -> assertNull(db.update(row.item.fileName, row.generation) { it }) }
        val reopened = store(dir)
        assertEquals(30, reopened.transfers.value.values.count { it.item.status == DownloadStatus.Paused })
        reopened.commands(batch.map { it.copy(status = DownloadStatus.Queued) })
        assertEquals(30, reopened.transfers.value.values.count { it.item.status == DownloadStatus.Queued })
    }

    @Test fun recoveryClaimHasOnlyOneWinnerAcrossRestart() {
        val dir = temporary.newFolder()
        val db = store(dir)
        val row = db.begin(item(1))
        val failed = assertNotNull(db.update(row.item.fileName, row.generation) { it.copy(recoveryEligible = true) })
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val claims = List(12) { pool.submit<Boolean> { db.claimRecovery(failed) != null } }
            assertEquals(1, claims.count { it.get() })
            assertNull(store(dir).claimRecovery(failed))
        } finally { pool.shutdownNow() }
    }

    @Test fun rapidCommandsFenceLateWritesAndDuplicateImports() {
        val db = store(temporary.newFolder())
        val task = item(1)
        db.importQueue(List(30) { task }, 1, null)
        assertEquals(1, db.transfers.value.size)
        repeat(20) {
            val queued = assertNotNull(db.get(task.fileName))
            val owner = assertNotNull(db.claimQueued(queued))
            assertNull(db.claimQueued(queued))
            val pause = task.copy(status = DownloadStatus.Paused)
            assertEquals(owner.generation, db.command(pause)?.generation)
            assertNull(db.command(pause))
            assertNull(db.update(task.fileName, owner.generation) { it })
            assertNotNull(db.command(task.copy(status = DownloadStatus.Queued)))
        }
        val last = db.begin(task)
        db.update(task.fileName, last.generation) { it.copy(item = it.item.copy(status = DownloadStatus.Completed)) }
        assertEquals(DownloadStatus.Completed, db.begin(task).item.status)
        assertNull(db.command(task.copy(status = DownloadStatus.Queued)))
    }
}
