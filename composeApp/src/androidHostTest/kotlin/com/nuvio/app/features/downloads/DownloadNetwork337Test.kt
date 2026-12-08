package com.nuvio.app.features.downloads

import android.app.Application
import com.nuvio.app.core.network.MediaRequestScheduler
import com.nuvio.app.core.network.MediaSchedulingInterceptor
import java.io.File
import java.io.InterruptedIOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DownloadNetwork337Test {
    @get:Rule val temporary = TemporaryFolder()
    private fun item(url: String) = DownloadItem(
        id = UUID.randomUUID().toString(), contentType = "series", parentMetaId = "fixture", parentMetaType = "series",
        videoId = "fixture:1:1", title = "Fixture", seasonNumber = 1, episodeNumber = 1,
        streamTitle = "Exact fixture source", providerName = "Fixture", sourceUrl = url,
        fileName = UUID.randomUUID().toString() + ".mkv", status = DownloadStatus.Downloading,
        createdAtEpochMs = 1, updatedAtEpochMs = 1,
    )
    private fun runner(client: okhttp3.OkHttpClient = downloadHttpClient) = AndroidDownloadScheduler(
        RuntimeEnvironment.getApplication(),
        networkAllowed = { true },
        backend = DownloadBackend { r -> transferAndroidDownload(r.item, r.sink, r.validator, r.client, r.onHeaders, r.onProgress, r.onPhase) }, transferClient = client, prepareSubtitles = { _, _ -> }, sidecarGraceMs = 1,
        transferStore = AndroidDownloadStore(temporary.newFolder(), encrypt = { it }, decrypt = { it }),
    )
    private fun nowMs() = System.nanoTime() / 1_000_000L

    @Test fun opaqueUrlDownloadCompletesWhilePlaybackStartupBlocksBackgroundAdmission(): Unit = runBlocking {
        val owner = 337001L
        MediaRequestScheduler.starting(owner)
        try {
            assertFalse(downloadHttpClient.interceptors.any { it is MediaSchedulingInterceptor })
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody("independent download"))
                withTimeout(5_000) {
                    val task = item(server.url("/?file=fixture&rayid=1").toString())
                    val sink = File(temporary.newFolder(), "part")
                    transferAndroidDownload(task, FileDownloadSink(sink), null, onHeaders = { _, _ -> }, onProgress = { _, _ -> })
                    assertEquals("independent download", sink.readText())
                    assertEquals(1, server.requestCount)
                }
            }
        } finally { MediaRequestScheduler.finished(owner) }
    }

    @Test fun twoPlaybackBackgroundLeasesCannotStarveEpisodeTransfers(): Unit = runBlocking {
        val calls = (1..2).map { downloadHttpClient.newCall(okhttp3.Request.Builder().url("https://fixture.invalid/background").build()) }
        val leases = calls.map { MediaRequestScheduler.acquire(it) }
        try {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody("still advances"))
                withTimeout(5_000) {
                    val task = item(server.url("/opaque").toString())
                    val sink = File(temporary.newFolder(), "part")
                    transferAndroidDownload(task, FileDownloadSink(sink), null, onHeaders = { _, _ -> }, onProgress = { _, _ -> })
                    assertEquals("still advances", sink.readText())
                }
            }
        } finally { leases.forEach { it.close() }; calls.forEach { it.cancel() } }
    }

    @Test fun inactivityBeforeHeadersIsBoundedEvenWhenSocketTimeoutHasNotStarted(): Unit = runBlocking {
        val client = downloadHttpClient.newBuilder()
            .addInterceptor(downloadIdleInterceptor(120, 10, ::nowMs))
            .addInterceptor { chain ->
                while (!chain.call().isCanceled()) Thread.sleep(5)
                throw InterruptedIOException("Fixture pre-header wait cancelled")
            }.build()
        withTimeout(5_000) {
            val task = item("https://fixture.invalid/never-connected")
            assertFailsWith<DownloadIdleException> {
                transferAndroidDownload(task, FileDownloadSink(File(temporary.newFolder(), "part")), null, client,
                    onHeaders = { _, _ -> }, onProgress = { _, _ -> })
            }
        }
    }

    @Test fun stalledBodyIsCancelledAndRetriedByProductionScheduler(): Unit = runBlocking {
        val client = downloadHttpClient.newBuilder().readTimeout(10, TimeUnit.SECONDS)
            .addInterceptor(downloadIdleInterceptor(150, 10, ::nowMs)).build()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("recovered after body stall").setBodyDelay(1, TimeUnit.SECONDS))
            server.enqueue(MockResponse().setBody("recovered after body stall"))
            val scheduler = runner(client)
            val transfer = scheduler.store.begin(item(server.url("/video").toString()))
            withTimeout(12_000) { scheduler.executeUntilSettled(transfer) { } }
            val completed = assertNotNull(scheduler.store.get(transfer.item.fileName))
            assertEquals(DownloadStatus.Completed, completed.item.status)
            assertEquals(1, completed.retryCount)
            assertEquals("recovered after body stall", File(scheduler.directory, completed.item.fileName).readText())
        }
    }

    @Test fun interruptionsAtSeveralFilePositionsRecoverWithoutMissingOrDuplicatedBytes(): Unit = runBlocking {
        val payload = buildString { repeat(12_000) { append("fixture-line-$it\n") } }
        for (offset in listOf(1027, 31_889, 98_117)) {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody(payload.take(offset)).setHeader("Content-Length", payload.length)
                    .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END))
                server.enqueue(MockResponse().setBody(payload))
                val scheduler = runner()
                val transfer = scheduler.store.begin(item(server.url("/opaque").toString()))
                withTimeout(12_000) { scheduler.executeUntilSettled(transfer) { } }
                val completed = assertNotNull(scheduler.store.get(transfer.item.fileName))
                assertEquals(DownloadStatus.Completed, completed.item.status)
                assertEquals(1, completed.retryCount)
                assertEquals(payload, File(scheduler.directory, completed.item.fileName).readText())
            }
        }
    }

    @Test fun validatorlessPrefixVerificationReportsActivityWithoutResettingSavedProgress(): Unit = runBlocking {
        MockWebServer().use { server ->
            val payload = "fixture:" + "x".repeat(96_000)
            server.enqueue(MockResponse().setBody(payload))
            val part = File(temporary.newFolder(), "part").apply { writeText(payload.take(33_333)) }
            val phases = mutableListOf<String?>()
            transferAndroidDownload(item(server.url("/opaque").toString()).copy(downloadedBytes = 33_333),
                FileDownloadSink(part), null, onHeaders = { _, _ -> },
                onProgress = { bytes, _ -> assertTrue(bytes >= 33_333) }, onPhase = { phases += it })
            assertTrue(phases.any { it?.startsWith("Checking saved data") == true })
            assertNull(phases.last())
            assertEquals(payload, part.readText())
        }
    }
}
