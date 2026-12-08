package com.nuvio.app.features.downloads

import android.app.Application
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.mockwebserver.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DownloadStall336Test {
    @get:Rule val temporary = TemporaryFolder()
    private fun plainFixtureStore(directory: File) = AndroidDownloadStore(directory, encrypt = { it }, decrypt = { it })
    private fun item(url: String) = DownloadItem(
        id = UUID.randomUUID().toString(), contentType = "series", parentMetaId = "fixture", parentMetaType = "series",
        videoId = "fixture:1:1", title = "Fixture", seasonNumber = 1, episodeNumber = 1,
        streamTitle = "Fixture exact source", providerName = "Fixture", sourceUrl = url,
        fileName = UUID.randomUUID().toString() + ".mp4", status = DownloadStatus.Downloading,
        createdAtEpochMs = 1, updatedAtEpochMs = 1,
    )
    private fun scheduler(subtitles: suspend (DownloadItem, String) -> Unit = { _, _ -> }) = AndroidDownloadScheduler(
        RuntimeEnvironment.getApplication(),
        networkAllowed = { true },
        backend = DownloadBackend { r -> transferAndroidDownload(r.item, r.sink, r.validator, r.client, r.onHeaders, r.onProgress, r.onPhase) },
        transferClient = downloadHttpClient.newBuilder().readTimeout(150, TimeUnit.MILLISECONDS).build(),
        prepareSubtitles = subtitles, sidecarGraceMs = 30,
        transferStore = plainFixtureStore(temporary.newFolder()),
    )

    @Test fun noResponseRecoversInsideTheSameJobAndMarksVideoComplete(): Unit = runBlocking {
        withTimeout(15_000) {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
                server.enqueue(MockResponse().setBody("recovered video"))
                val runner = scheduler()
                val transfer = runner.store.begin(item(server.url("/episode").toString()))
                runner.executeUntilSettled(transfer) { }
                val completed = assertNotNull(runner.store.get(transfer.item.fileName))
                assertEquals(DownloadStatus.Completed, completed.item.status)
                assertEquals(1, completed.retryCount)
                assertEquals("recovered video", File(runner.directory, completed.item.fileName).readText())
                assertNull(completed.item.transferMessage)
            }
        }
    }

    @Test fun midBodyDisconnectPreservesPrefixThenCompletesWithoutDuplicateBytes(): Unit = runBlocking {
        withTimeout(15_000) {
            MockWebServer().use { server ->
                val payload = "episode:" + "a".repeat(32_768)
                server.enqueue(MockResponse().setBody(payload).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
                server.enqueue(MockResponse().setBody(payload))
                val runner = scheduler()
                val transfer = runner.store.begin(item(server.url("/episode").toString()))
                runner.executeUntilSettled(transfer) { }
                val completed = assertNotNull(runner.store.get(transfer.item.fileName))
                assertEquals(DownloadStatus.Completed, completed.item.status)
                assertEquals(payload, File(runner.directory, completed.item.fileName).readText())
                assertEquals(1, completed.retryCount)
            }
        }
    }

    @Test fun neverFinishingSubtitleProviderCannotHoldACompletedVideo(): Unit = runBlocking {
        withTimeout(10_000) {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody("complete video"))
                val runner = scheduler { _, _ -> awaitCancellation() }
                val transfer = runner.store.begin(item(server.url("/episode").toString()))
                runner.executeUntilSettled(transfer) { }
                assertEquals(DownloadStatus.Completed, runner.store.get(transfer.item.fileName)?.item?.status)
            }
        }
    }

    @Test fun persistedFallbackOwnershipSurvivesStoreRecreation() {
        val dir = temporary.newFolder()
        val first = plainFixtureStore(dir)
        val transfer = first.begin(item("https://fixture.invalid/video"))
        first.update(transfer.item.fileName, transfer.generation) { it.copy(workManagerFallback = true, retryCount = 2) }
        val restored = assertNotNull(plainFixtureStore(dir).get(transfer.item.fileName))
        assertTrue(restored.workManagerFallback)
        assertEquals(transfer.generation, restored.generation)
        assertEquals(2, restored.retryCount)
    }
}
