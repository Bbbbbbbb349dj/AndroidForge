package com.nuvio.app.features.downloads

import android.app.Application
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
class TransferIntegrityV125Test {
    @get:Rule val temporary = TemporaryFolder()

    private fun item(url: String, index: Int = 0): DownloadItem = downloadItem(url, "task-$index").copy(
        fileName = "${UUID.randomUUID()}-$index.mp4",
        sourceHeaders = mapOf("Authorization" to "Bearer $index"),
    )

    @Test fun independentFilesHeadersAndBytesAtTwoFiveTenAndThirtyTwoTransfers(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val index = request.path!!.substringAfterLast('/').toInt()
                    if (request.getHeader("Authorization") != "Bearer $index") return MockResponse().setResponseCode(403)
                    return MockResponse().setBody("episode-$index:" + "x".repeat(1024 * (index + 1)))
                        .throttleBody(4096, 1, TimeUnit.MILLISECONDS)
                }
            }
            for (count in listOf(2, 5, 10, 32)) {
                val directory = temporary.newFolder()
                (0 until count).map { index -> async(Dispatchers.IO) {
                    val task = item(server.url("/episode/$index").toString(), index)
                    val result = transferAndroidDownload(task, directory, null, { _, _ -> }, { _, _ -> })
                    assertEquals("episode-$index:" + "x".repeat(1024 * (index + 1)), result.readText())
                } }.awaitAll()
                assertEquals(count, directory.listFiles()!!.size)
            }
        }
    }

    @Test fun schedulerFinalizesTenIndependentFilesOnlyAfterTheirBytesAreWritten(): Unit = runBlocking {
        val scheduler = DownloadsPlatformDownloader.scheduler(RuntimeEnvironment.getApplication())
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse().setBody("complete:${request.path}")
            }
            (0 until 10).map { index -> async(Dispatchers.IO) {
                val task = item(server.url("/final/$index").toString(), index)
                val transfer = scheduler.store.begin(task)
                assertFalse(scheduler.execute(transfer, onProgress = {}))
                val finished = assertNotNull(scheduler.store.get(task.fileName)).item
                assertEquals(DownloadStatus.Completed, finished.status)
                assertEquals("complete:/final/$index", File(scheduler.directory, task.fileName).readText())
                assertEquals(File(scheduler.directory, task.fileName).length(), finished.totalBytes)
                assertFalse(File(scheduler.directory, "${task.fileName}.part").exists())
            } }.awaitAll()
        }
    }

    @Test fun unfinishedPlaylistCannotBecomeAnOfflineVideo(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("#EXTM3U\n#EXTINF:10,\nhalf.ts\n"))
            val directory = temporary.newFolder()
            val task = item(server.url("/live.m3u8").toString())
            val failure = assertFailsWith<IOException> {
                transferAndroidDownload(task, directory, null, { _, _ -> }, { _, _ -> })
            }
            assertTrue(failure.message!!.contains("incomplete"))
            assertFalse(File(directory, "${task.fileName}.part").exists())
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun tenConcurrentPlaylistsKeepTheirOwnSegmentsInOrderAndRetryTransientErrors(): Unit = runBlocking {
        MockWebServer().use { server ->
            val attempts = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path!!
                    val parts = path.trim('/').split('/')
                    val index = parts[0].toInt()
                    if (request.getHeader("Authorization") != "Bearer $index") return MockResponse().setResponseCode(403)
                    if (path.endsWith("m3u8")) return MockResponse().setBody("#EXTM3U\n#EXTINF:10,\na.ts\n#EXTINF:10,\nb.ts\n#EXT-X-ENDLIST\n")
                    if (path.endsWith("b.ts") && attempts.computeIfAbsent(path) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet() == 1) {
                        return MockResponse().setResponseCode(503)
                    }
                    return MockResponse().setBody("$index:${parts[1]};")
                }
            }
            val directory = temporary.newFolder()
            (0 until 10).map { index -> async(Dispatchers.IO) {
                val task = item(server.url("/$index/media.m3u8").toString(), index)
                val result = transferAndroidDownload(task, directory, null, { _, _ -> }, { _, _ -> })
                assertEquals("$index:a.ts;$index:b.ts;", result.readText())
            } }.awaitAll()
        }
    }

    @Test fun changedManifestFailsWithoutErasingAnInterruptedCheckpoint(): Unit = runBlocking {
        DownloadsLiveStatusPlatform.initialize(RuntimeEnvironment.getApplication())
        MockWebServer().use { server ->
            val task = item(server.url("/media.m3u8").toString())
            val directory = temporary.newFolder()
            val partial = File(directory, "${task.fileName}.part").apply { writeText("obsolete") }
            // Old checkpoints were bound only to the URL, permitting stale first-half bytes.
            DownloadsLiveStatusPlatform.checkpointFile("${task.fileName}.hls")!!.writeText("${task.sourceUrl}\n1\n8")
            server.enqueue(MockResponse().setBody("#EXTM3U\n#EXTINF:10,\na.ts\n#EXTINF:10,\nb.ts\n#EXT-X-ENDLIST\n"))
            server.enqueue(MockResponse().setBody("first"))
            server.enqueue(MockResponse().setBody("second"))
            val progress = mutableListOf<Long>()
            assertFailsWith<DownloadResumeException> {
                transferAndroidDownload(task, FileDownloadSink(partial), null, onHeaders = { _, _ -> }, onProgress = { bytes, _ -> progress += bytes })
            }
            assertEquals("obsolete", partial.readText())
            assertTrue(progress.all { it >= 8L })
            assertEquals("${task.sourceUrl}\n1\n8", DownloadsLiveStatusPlatform.checkpointFile("${task.fileName}.hls")!!.readText())
        }
    }

    @Test fun partialWithoutValidatorIsKeptWhenTheSourceChanged(): Unit = runBlocking {
        MockWebServer().use { server ->
            val task = item(server.url("/video").toString())
            val directory = temporary.newFolder()
            File(directory, "${task.fileName}.part").writeText("stale")
            server.enqueue(MockResponse().setBody("complete replacement"))
            assertFailsWith<DownloadResumeException> { transferAndroidDownload(task, directory, null, { _, _ -> }, { _, _ -> }) }
            assertNull(server.takeRequest().getHeader("Range"))
            assertEquals("stale", File(directory, "${task.fileName}.part").readText())
        }
    }

    @Test fun missingValidatorVerifiesAcrossReadBufferBoundaries(): Unit = runBlocking {
        MockWebServer().use { server ->
            val task = item(server.url("/video").toString())
            val directory = temporary.newFolder()
            val prefix = "abcdefghijk".repeat(15_000)
            File(directory, "${task.fileName}.part").writeText(prefix)
            server.enqueue(MockResponse().setBody(prefix + "tail"))
            val progress = mutableListOf<Long>()
            val result = transferAndroidDownload(task, directory, null, { _, _ -> }, { bytes, _ -> progress += bytes })
            assertEquals(prefix + "tail", result.readText())
            assertTrue(progress.all { it >= prefix.length })
            assertNull(server.takeRequest().getHeader("Range"))
        }
    }

    @Test fun changedValidatorOnPartialResponseIsRejected(): Unit = runBlocking {
        MockWebServer().use { server ->
            val task = item(server.url("/video").toString())
            val directory = temporary.newFolder()
            val partial = File(directory, "${task.fileName}.part").apply { writeText("hello") }
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 5-10/11").setHeader("ETag", "\"new\"").setBody(" world"))
            assertFailsWith<IOException> { transferAndroidDownload(task, directory, "\"old\"", { _, _ -> }, { _, _ -> }) }
            assertEquals("hello", partial.readText())
        }
    }

    @Test fun truncatedSegmentNeverReportsComplete(): Unit = runBlocking {
        MockWebServer().use { server ->
            val task = item(server.url("/media.m3u8").toString())
            server.enqueue(MockResponse().setBody("#EXTM3U\n#EXTINF:10,\na.ts\n#EXT-X-ENDLIST\n"))
            repeat(3) { server.enqueue(MockResponse().setBody("incomplete-segment").setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)) }
            var complete = false
            assertFailsWith<IOException> {
                transferAndroidDownload(task, temporary.newFolder(), null, { _, _ -> }, { bytes, total -> if (total != null && total == bytes && bytes > 0) complete = true })
            }
            assertFalse(complete)
        }
    }
}
