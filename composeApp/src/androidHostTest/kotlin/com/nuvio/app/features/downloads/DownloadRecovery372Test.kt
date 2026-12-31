package com.nuvio.app.features.downloads

import android.app.Application
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DownloadRecovery372Test {
    @get:Rule val temporary = TemporaryFolder()
    private val stores = java.util.concurrent.CopyOnWriteArrayList<AndroidDownloadStore>()
    @org.junit.After fun closeStores() { stores.forEach { it.close() } }
    private fun item() = DownloadItem(
        id = UUID.randomUUID().toString(), contentType = "series", parentMetaId = "fixture", parentMetaType = "series",
        videoId = "fixture:1:2", title = "Fixture", seasonNumber = 1, episodeNumber = 2,
        streamTitle = "Fixture", providerName = "Host", sourceUrl = "https://fixture.invalid/expired",
        fileName = UUID.randomUUID().toString() + ".mkv", status = DownloadStatus.Queued, createdAtEpochMs = 1,
        updatedAtEpochMs = 1, recoveryFilters = BatchDownloadFilters(saveSubtitles = false, saveSkipMarkers = false),
        sourceRefreshPreference = BatchSourcePreference("id", "Host", null, "Fixture", null, null, null),
    )

    private fun store(dir: File) = AndroidDownloadStore(dir, { it }, { it }).also { stores.add(it) }
    private fun scheduler(
        store: AndroidDownloadStore,
        backend: DownloadBackend,
        recover: suspend (DownloadItem) -> DownloadItem?,
    ) = AndroidDownloadScheduler(RuntimeEnvironment.getApplication(), prepareSubtitles = { _, _ -> },
        transferStore = store, backend = backend, networkAllowed = { true }, recoverSource = recover)

    @Test fun oneExpiredLinkSearchResumesTheOriginalFileWithoutDroppingTheValidator(): Unit = runBlocking {
        val dir = temporary.newFolder()
        val state = store(dir)
        val task = item().copy(downloadedBytes = 3)
        var searches = 0
        var requests = 0
        val runner = scheduler(state, DownloadBackend { request ->
            if (++requests == 1) throw DownloadHttpException(403)
            assertEquals("https://fixture.invalid/renewed", request.item.sourceUrl)
            assertEquals("etag", request.validator)
            assertEquals(3L, request.sink.length())
            request.sink.open(true).use { it.write("def".toByteArray()) }
            request.onHeaders(6, "etag")
            request.onProgress(6, 6)
        }) { failed ->
            searches++
            assertTrue(store(dir).get(task.fileName)!!.item.recoveryAttempted)
            failed.copy(sourceUrl = "https://fixture.invalid/renewed")
        }
        runner.directory.mkdirs()
        File(runner.directory, task.fileName + ".part").writeText("abc")
        val start = state.begin(task)
        state.update(task.fileName, start.generation) { it.copy(validator = "etag") }
        withTimeout(5_000) { runner.executeUntilSettled(start) { } }
        assertEquals(1, searches)
        assertEquals(2, requests)
        assertEquals(DownloadStatus.Completed, state.get(task.fileName)?.item?.status)
        assertEquals("abcdef", File(runner.directory, task.fileName).readText())
    }

    @Test fun failedReplacementKeepsOriginalBytesAndNeverSearchesTwice(): Unit = runBlocking {
        val state = store(temporary.newFolder())
        val task = item().copy(downloadedBytes = 4)
        var searches = 0
        var requests = 0
        val runner = scheduler(state, DownloadBackend { request ->
            if (++requests == 1) throw DownloadHttpException(410)
            assertEquals(0L, request.sink.length())
            request.sink.open(false).use { it.write(66) }
            throw DownloadHttpException(403)
        }) { failed ->
            searches++
            failed.copy(sourceUrl = "https://fixture.invalid/other", replacementSelected = true)
        }
        runner.directory.mkdirs()
        val original = File(runner.directory, task.fileName + ".part").apply { writeText("keep") }
        withTimeout(5_000) { runner.executeUntilSettled(state.begin(task)) { } }
        assertEquals(1, searches)
        assertEquals(2, requests)
        assertEquals("keep", original.readText())
        assertEquals(DownloadStatus.Failed, state.get(task.fileName)?.item?.status)
        assertTrue(state.get(task.fileName)!!.item.recoveryAttempted)
    }

    @Test fun fullDiskAndLostNetworkNeverSpendSourceRecovery(): Unit = runBlocking {
        for (offline in listOf(false, true)) {
            val state = store(temporary.newFolder())
            val task = item()
            var online = true
            val runner = AndroidDownloadScheduler(RuntimeEnvironment.getApplication(), transferStore = state,
                networkAllowed = { online }, prepareSubtitles = { _, _ -> }, recoverSource = { fail("Unexpected provider search") },
                backend = DownloadBackend {
                    if (!offline) throw IOException("ENOSPC")
                    online = false
                    throw java.net.SocketException("Lost network")
                })
            withTimeout(5_000) { runner.executeUntilSettled(state.begin(task)) { } }
            val row = assertNotNull(state.get(task.fileName))
            assertFalse(row.item.recoveryAttempted)
            assertEquals(if (offline) DownloadStatus.Queued else DownloadStatus.Failed, row.item.status)
            assertEquals(0, row.retryCount)
        }
    }

    @Test fun progressSurvivesReopenWithoutReencryptingTheSourceOnEachTick() {
        val dir = temporary.newFolder()
        var encrypted = 0
        val state = AndroidDownloadStore(dir, { encrypted++; it }, { it }).also { stores.add(it) }
        val task = item()
        val start = state.begin(task)
        val count = encrypted
        repeat(10) { index ->
            state.update(task.fileName, start.generation) {
                it.copy(item = it.item.copy(downloadedBytes = 100L + index, updatedAtEpochMs = 999L))
            }
        }
        assertEquals(count, encrypted)
        assertEquals(109L, store(dir).get(task.fileName)?.item?.downloadedBytes)
    }

    @Test fun staleSelectionCannotUndoPauseOrDeletion() {
        val state = store(temporary.newFolder())
        val task = item()
        state.importQueue(listOf(task), 1, null)
        val selection = assertNotNull(state.get(task.fileName))
        state.command(task.copy(status = DownloadStatus.Paused))
        assertNull(state.claimQueued(selection))
        state.remove(task.fileName)
        assertNull(state.claimQueued(selection))
        assertNull(state.get(task.fileName))
    }

    @Test fun tenEpisodesTwoWorkersOneTransientFailureDoNotRestartSidecars(): Unit = runBlocking {
        val dir = temporary.newFolder()
        val state = store(dir)
        val tasks = (1..10).map { index -> item().copy(
            episodeNumber = index, videoId = "fixture:1:$index", createdAtEpochMs = index.toLong(),
            recoveryFilters = BatchDownloadFilters(saveSubtitles = true, saveSkipMarkers = false),
            downloadBatchId = "batch-10") }
        state.importQueue(tasks, 1, null)
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val assets = AtomicInteger()
        val attempts = AtomicInteger()
        val pair = CompletableDeferred<Unit>()
        val runner = AndroidDownloadScheduler(RuntimeEnvironment.getApplication(), transferStore = state,
            networkAllowed = { true }, queuePolicy = { DownloadQueuePolicy(2, 2, 1, true) },
            prepareSubtitles = { _, _ -> assets.incrementAndGet() },
            recoverSource = { fail("No replacement needed") }, backend = DownloadBackend { r ->
                val current = active.incrementAndGet()
                try {
                    peak.updateAndGet { maxOf(it, current) }
                    if (current == 2) pair.complete(Unit)
                    pair.await()
                    if (attempts.incrementAndGet() == 1) throw java.net.SocketTimeoutException("transient")
                    val data = r.item.videoId.toByteArray()
                    r.onHeaders(data.size.toLong(), "fixture")
                    r.sink.open(false).use { it.write(data) }
                    r.onProgress(data.size.toLong(), data.size.toLong())
                    delay(10)
                } finally { active.decrementAndGet() }
            })
        withTimeout(20_000) {
            repeat(5) {
                val next = DownloadQueuePolicy(2, 2, 1, true).itemsToStart(state.transfers.value.values.map { it.item })
                assertEquals(2, next.size)
                next.map { task ->
                    val row = assertNotNull(state.claimQueued(assertNotNull(state.get(task.fileName))))
                    async { runner.executeUntilSettled(row) { } }
                }.awaitAll()
            }
        }
        assertEquals(2, peak.get())
        assertEquals(11, attempts.get())
        assertEquals(0, assets.get())
        val pending = state.transfers.value.values.toList()
        assertTrue(pending.all { it.hasPendingAssets })
        pending.forEach { runner.assets.process(it.item.fileName, it.generation) }
        assertEquals(10, assets.get())
        val restored = store(dir).transfers.value.values
        assertEquals(10, restored.size)
        assertEquals(10L, restored.sumOf { it.workerStarts })
        assertEquals(11L, restored.sumOf { it.transferAttempts })
        for (row in restored) {
            assertEquals("batch-10", row.item.downloadBatchId)
            assertEquals(DownloadStatus.Completed, row.item.status)
            assertEquals(row.item.videoId, File(runner.directory, row.item.fileName).readText())
        }
    }

    @Test fun duplicateOsDispatchesCannotRestartTheSameGeneration(): Unit = runBlocking {
        val state = store(temporary.newFolder())
        val task = state.begin(item())
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val runner = scheduler(state, DownloadBackend { request ->
            entered.complete(Unit)
            release.await()
            request.onHeaders(3L, "etag")
            request.sink.open(false).use { it.write("abc".toByteArray()) }
            request.onProgress(3L, 3L)
        }) { error("Duplicate dispatch must not trigger replacement") }
        withTimeout(10_000) {
            val original = async { runner.executeUntilSettled(task) { } }
            entered.await()
            val duplicates = List(25) { async { runner.executeUntilSettled(task) { } } }
            delay(50)
            assertEquals(1, runner.activeWorkerCount())
            release.complete(Unit)
            (duplicates + original).awaitAll()
        }
        val result = assertNotNull(state.get(task.item.fileName))
        assertEquals(DownloadStatus.Completed, result.item.status)
        assertEquals(1L, result.workerStarts)
        assertEquals(1L, result.transferAttempts)
        assertEquals(0, runner.activeWorkerCount())
    }

    @Test fun interruptedSubtitleWorkerResumesOnlyPendingWorkAfterStoreReopen(): Unit = runBlocking {
        val dir = temporary.newFolder()
        val state = store(dir)
        val task = item().copy(recoveryFilters = BatchDownloadFilters())
        val entered = CompletableDeferred<Unit>()
        val markers = AtomicInteger()
        val subtitles = AtomicInteger()
        val videos = AtomicInteger()
        val runner = AndroidDownloadScheduler(RuntimeEnvironment.getApplication(), transferStore = state,
            networkAllowed = { true }, prepareSubtitles = { _, _ ->
                subtitles.incrementAndGet()
                entered.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }, prepareMarkers = {
                markers.incrementAndGet()
                throw IOException("Optional marker provider unavailable")
            }, backend = DownloadBackend { request ->
                videos.incrementAndGet()
                request.onHeaders(3L, "fixture")
                request.sink.open(false).use { it.write("abc".toByteArray()) }
                request.onProgress(3L, 3L)
            })
        val start = state.begin(task)
        withTimeout(5_000) { runner.executeUntilSettled(start) { } }
        val completed = assertNotNull(state.get(task.fileName))
        assertEquals(DownloadStatus.Completed, completed.item.status)
        assertTrue(completed.subtitlesPending && completed.markersPending)
        assertEquals(0, runner.activeWorkerCount())
        assertEquals(0, subtitles.get())
        withTimeout(5_000) {
            val background = async { runner.assets.process(task.fileName, start.generation) }
            entered.await()
            while (state.get(task.fileName)!!.markersPending) delay(5)
            background.cancel()
            background.join()
        }
        val restored = store(dir)
        val remaining = assertNotNull(restored.get(task.fileName))
        assertTrue(remaining.subtitlesPending)
        assertFalse(remaining.markersPending)
        val afterRestart = AndroidDownloadScheduler(RuntimeEnvironment.getApplication(), transferStore = restored,
            prepareSubtitles = { _, _ -> subtitles.incrementAndGet() },
            prepareMarkers = { markers.incrementAndGet(); throw IOException() },
            backend = DownloadBackend { error("Video must stay closed") })
        List(10) { async { afterRestart.assets.process(task.fileName, start.generation) } }.awaitAll()
        val done = assertNotNull(restored.get(task.fileName))
        assertFalse(done.hasPendingAssets)
        assertEquals(DownloadStatus.Completed, done.item.status)
        assertEquals(1L, done.transferAttempts)
        assertEquals(1, videos.get())
        assertEquals(1, markers.get())
        assertEquals(2, subtitles.get())
    }

    @Test fun noReplacementStopsAndPersistsClaimAcrossRestart(): Unit = runBlocking {
        val dir = temporary.newFolder()
        val state = store(dir)
        var attempts = 0
        var searches = 0
        val runner = scheduler(state, DownloadBackend { attempts++; throw DownloadHttpException(404) }) {
            searches++
            null
        }
        val transfer = state.begin(item())
        withTimeout(5_000) { runner.executeUntilSettled(transfer) { } }
        val restored = assertNotNull(store(dir).get(transfer.item.fileName))
        assertEquals(DownloadStatus.Failed, restored.item.status)
        assertTrue(restored.item.recoveryAttempted)
        assertFalse(restored.item.recoverySearchInProgress)
        assertEquals(1, attempts)
        assertEquals(1, searches)
    }

    @Test fun seasonQueueHonorsBothCeilingsAndRefillsOneSlot() {
        val tasks = (1..30).map { item().copy(episodeNumber = it, createdAtEpochMs = it.toLong()) }
        val policy = DownloadQueuePolicy(10, 10, 1, true)
        assertEquals(tasks.take(10), policy.itemsToStart(tasks))
        val running = tasks.take(10).map { it.copy(status = DownloadStatus.Downloading) }
        assertTrue(policy.itemsToStart(running + tasks.drop(10)).isEmpty())
        assertEquals(listOf(tasks[10]), policy.itemsToStart(running.drop(1) + tasks.drop(10)))
        assertEquals(3, policy.copy(maxEpisodesPerShow = 3).itemsToStart(tasks).size)
    }

    @Test fun laneAllocationIsBoundedAndReleased(): Unit = runBlocking {
        suspend fun occupy(n: Int, used: Int) {
            if (n == 0) { assertEquals(20, used); return }
            DownloadResourceBudget.withLanes(10) { occupy(n - 1, used + it) }
        }
        occupy(10, 0)
        DownloadResourceBudget.withLanes(10) { assertEquals(10, it) }
    }

    @Test fun signedLinkExpiryIsDistinctFromDurationAndFragment() {
        val now = 1_800_000_000_000L
        assertTrue(hasExpiredDownloadUrl("https://fixture.invalid/a?expire=1799999999", now))
        assertFalse(hasExpiredDownloadUrl("https://fixture.invalid/a?Expires=3600", now))
        assertFalse(hasExpiredDownloadUrl("https://fixture.invalid/a#?expire=1799999999", now))
        assertFalse(hasExpiredDownloadUrl("https://fixture.invalid/a?expires=1800000001000", now))
    }

    @Test fun invalidPlaylistTriggersOnlyOneSearchWithoutTransportRetries(): Unit = runBlocking {
        val state = store(temporary.newFolder())
        var attempts = 0
        var searches = 0
        val runner = scheduler(state, DownloadBackend {
            attempts++
            throw androidx.media3.common.ParserException.createForMalformedManifest("invalid playlist", null)
        }) { searches++; null }
        val transfer = state.begin(item())
        withTimeout(5000) { runner.executeUntilSettled(transfer) { } }
        assertEquals(1, attempts)
        assertEquals(1, searches)
        assertEquals(DownloadStatus.Failed, state.get(transfer.item.fileName)?.item?.status)
    }
}
