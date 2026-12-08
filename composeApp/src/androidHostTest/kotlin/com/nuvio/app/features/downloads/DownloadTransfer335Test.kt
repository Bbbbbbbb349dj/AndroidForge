package com.nuvio.app.features.downloads

import android.app.Application
import com.nuvio.app.features.streams.StreamItem
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DownloadTransfer335Test {
    @get:Rule val temporary = TemporaryFolder()

    private fun item(url: String, episode: Int = 1) = DownloadItem(
        id = "$episode", contentType = "series", parentMetaId = "fixture", parentMetaType = "series",
        videoId = "fixture:1:$episode", title = "Fixture Show", seasonNumber = 1, episodeNumber = episode,
        streamTitle = "Source label 1:1 ✨\nSecond line", providerName = "Fixture",
        sourceUrl = url, sourceHeaders = mapOf("X-Episode" to "$episode"), fileName = "$episode.mp4",
        status = DownloadStatus.Downloading, createdAtEpochMs = 1, updatedAtEpochMs = 1,
    )

    @Test fun fortyEightConcurrentLocalTransfersKeepTheirOwnUrlsHeadersAndBytes(): Unit = runBlocking {
        withTimeout(60_000L) {
            MockWebServer().use { server ->
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val id = request.path!!.substringAfterLast('/')
                        return if (request.getHeader("X-Episode") == id)
                            MockResponse().setBody("episode-$id:" + "x".repeat(32_768))
                        else MockResponse().setResponseCode(403)
                    }
                }
                val dir = temporary.newFolder()
                (1..48).map { episode -> async(Dispatchers.IO) {
                    val task = item(server.url("/episode/$episode").toString(), episode)
                    val part = File(dir, task.fileName + ".part")
                    transferAndroidDownload(task, FileDownloadSink(part), null, onHeaders = { _, _ -> }, onProgress = { _, _ -> })
                    assertEquals("episode-$episode:" + "x".repeat(32_768), part.readText())
                } }.awaitAll()
                assertEquals(48, server.requestCount)
                assertEquals(48, dir.listFiles()!!.size)
            }
        }
    }

    @Test fun renewedSourceComparesExistingBytesAndRejectsDifferentContent(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("hello world"))
            server.enqueue(MockResponse().setBody("wrong world"))
            val source = StreamItem(name = "Source", sourceName = "Host", addonId = "cloudstream:fixture", addonName = "Fixture", url = server.url("/fresh").toString())
            val old = item(server.url("/expired").toString()).copy(downloadedBytes = 5, totalBytes = 11,
                sourceRefreshPreference = BatchSourcePreference.from(source))
            val fresh = assertNotNull(renewedDownloadSource(old, listOf(source), 1000))
            val part = File(temporary.newFolder(), "part").apply { writeText("hello") }
            transferAndroidDownload(fresh, FileDownloadSink(part), null, onHeaders = { _, _ -> }, onProgress = { _, _ -> })
            assertEquals("hello world", part.readText())
            assertNull(server.takeRequest().getHeader("Range")) // No inherited validator across renewal.
            part.writeText("hello")
            assertFailsWith<DownloadResumeException> {
                transferAndroidDownload(fresh, FileDownloadSink(part), null, onHeaders = { _, _ -> }, onProgress = { _, _ -> })
            }
            assertEquals("hello", part.readText())
        }
    }

    @Test fun realReadPathRejectsTrickleAndKeepsRetryBudgetFinite(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("x".repeat(32_768)))
            val clock = AtomicLong()
            val client = downloadHttpClient.newBuilder().apply { networkInterceptors().clear() }
                .addNetworkInterceptor(downloadProgressInterceptor { clock.addAndGet(180_000L) }).build()
            val part = File(temporary.newFolder(), "part").apply { writeText("kept") }
            val error = assertFailsWith<IOException> {
                transferAndroidDownload(item(server.url("/trickle").toString()).copy(downloadedBytes = 4),
                    FileDownloadSink(part), null, client, onHeaders = { _, _ -> }, onProgress = { _, _ -> })
            }
            assertTrue(error.message.orEmpty().contains("stalled"))
            assertEquals("kept", part.readText())
            assertTrue(shouldRetryAndroidDownload(error, 3))
            assertFalse(shouldRetryAndroidDownload(error, 4))
            assertFalse(shouldRetryAndroidDownload(DownloadResumeException("changed"), 0))
        }
    }

    @Test fun notificationContainsVerbatimSourceAndSeparateShowEpisodeContext() {
        val task = item("https://fixture.invalid/video").copy(status = DownloadStatus.Queued)
        val notification = DownloadsLiveStatusPlatform.buildNotification(RuntimeEnvironment.getApplication(), task)
        assertEquals(task.streamTitle, notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString())
        val expanded = notification.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT).toString()
        assertTrue(expanded.startsWith(task.streamTitle + "\n"))
        assertTrue(expanded.contains("Fixture Show"))
        assertTrue(expanded.contains("S1 E1"))
    }
}
