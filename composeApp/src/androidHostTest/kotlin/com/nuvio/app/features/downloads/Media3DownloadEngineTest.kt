@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.downloads

import android.app.Application
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class Media3DownloadEngineTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun item(url: String) = DownloadItem(id = "fixture-episode", contentType = "series", parentMetaId = "fixture",
        parentMetaType = "series", videoId = "fixture:1:1", title = "Fixture", streamTitle = "Exact fixture release",
        providerName = "Fixture", sourceUrl = url, fileName = "fixture.mkv", status = DownloadStatus.Downloading,
        createdAtEpochMs = 1, updatedAtEpochMs = 1)
    private fun request(item: DownloadItem, file: File, phases: MutableList<String?> = mutableListOf()) = DownloadExecution(
        item, FileDownloadSink(file), null,
        downloadHttpClient.newBuilder().readTimeout(2, TimeUnit.SECONDS).build(),
        onHeaders = { _, _ -> }, onProgress = { _, _ -> }, onPhase = { synchronized(phases) { phases += it } })
    private fun engine(root: File) = Media3DownloadBackend(RuntimeEnvironment.getApplication(), root)

    private class RangeServer(var payload: ByteArray, var etag: String? = "\"fixture-v1\"") : Dispatcher() {
        val counts = ConcurrentHashMap<String, Int>()
        @Volatile var ignoreRanges = false
        @Volatile var failNextBody = false
        override fun dispatch(request: RecordedRequest): MockResponse {
            val header = request.getHeader("Range").orEmpty()
            counts.merge(header, 1, Int::plus)
            val response = MockResponse().setHeader("Content-Type", "video/x-matroska")
            etag?.let { response.setHeader("ETag", it) }
            val match = Regex("bytes=(\\d+)-(\\d*)").matchEntire(header)
            if (match != null && !ignoreRanges) {
                val start = match.groupValues[1].toInt()
                val end = match.groupValues[2].toIntOrNull() ?: (payload.size - 1)
                response.setResponseCode(206).setHeader("Content-Range", "bytes $start-$end/${payload.size}")
                    .setBody(Buffer().write(payload, start, end - start + 1))
            } else response.setBody(Buffer().write(payload))
            if (failNextBody && header != "bytes=0-0") {
                failNextBody = false
                response.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
            }
            return response
        }
    }

    @Test fun progressiveUsesActualMedia3CacheAndProducesExactFinalFile(): Unit = runBlocking {
        withTimeout(15_000) {
            MockWebServer().use { server ->
                val payload = ByteArray(512_000) { (it % 251).toByte() }
                val fixture = RangeServer(payload); server.dispatcher = fixture
                val root = temporary.newFolder(); val output = File(temporary.newFolder(), "video")
                engine(root).transfer(request(item(server.url("/opaque").toString()), output))
                assertContentEquals(payload, output.readBytes())
                assertTrue(root.walk().any { it.name.endsWith(".v3.exo") })
                assertTrue(fixture.counts.containsKey("bytes=0-0"))
            }
        }
    }

    @Test fun recreatedEngineRetriesMissingRangesWithoutStartingFromZero(): Unit = runBlocking {
        withTimeout(20_000) {
            MockWebServer().use { server ->
                val payload = ByteArray(6 * 1024 * 1024) { (it % 239).toByte() }
                val fixture = RangeServer(payload).apply { failNextBody = true }; server.dispatcher = fixture
                val root = temporary.newFolder(); val output = File(temporary.newFolder(), "video")
                val task = item(server.url("/video").toString())
                assertFailsWith<IOException> { engine(root).transfer(request(task, output)) }
                assertTrue(root.walk().any { it.name.endsWith(".v3.exo") })
                engine(root).transfer(request(task, output))
                assertContentEquals(payload, output.readBytes())
                assertTrue(fixture.counts.keys.any { it.startsWith("bytes=") && it != "bytes=0-0" && !it.startsWith("bytes=0-") })
            }
        }
    }

    @Test fun finalizationRetryUsesCommittedCacheWhenOriginIsOffline(): Unit = runBlocking {
        withTimeout(15_000) {
            MockWebServer().use { server ->
                val payload = "verified offline bytes".toByteArray()
                val fixture = RangeServer(payload); server.dispatcher = fixture
                val root = temporary.newFolder(); val output = File(temporary.newFolder(), "video")
                val task = item(server.url("/video").toString())
                val bad = request(task, output).copy(sink = object : DownloadSink {
                    override fun length() = 0L
                    override fun open(append: Boolean): java.io.FileOutputStream = throw IOException("Fixture storage temporarily unavailable")
                })
                assertFailsWith<IOException> { engine(root).transfer(bad) }
                val requestsBefore = server.requestCount
                server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(503) }
                engine(root).transfer(request(task, output))
                assertEquals(requestsBefore, server.requestCount)
                assertContentEquals(payload, output.readBytes())
            }
        }
    }

    @Test fun validatorlessChangedReleaseDoesNotMixWithCommittedRanges(): Unit = runBlocking {
        withTimeout(20_000) {
            MockWebServer().use { server ->
                val payload = ByteArray(6 * 1024 * 1024) { (it % 239).toByte() }
                val fixture = RangeServer(payload, null).apply { failNextBody = true }; server.dispatcher = fixture
                val root = temporary.newFolder(); val output = File(temporary.newFolder(), "video")
                val task = item(server.url("/video").toString())
                assertFailsWith<IOException> { engine(root).transfer(request(task, output)) }
                fixture.payload = ByteArray(payload.size) { 42 }
                assertFailsWith<DownloadResumeException> { engine(root).transfer(request(task, output)) }
                assertFalse(output.exists())
            }
        }
    }

    @Test fun validLegacyPartialIsVerifiedAndMigratedWithoutTruncation(): Unit = runBlocking {
        withTimeout(15_000) {
            MockWebServer().use { server ->
                val payload = ByteArray(600_000) { (it % 251).toByte() }
                server.dispatcher = RangeServer(payload)
                val root = temporary.newFolder(); val output = File(temporary.newFolder(), "video").apply { writeBytes(payload.copyOf(123_457)) }
                val task = item(server.url("/video").toString()).copy(downloadedBytes = output.length())
                val phases = mutableListOf<String?>()
                engine(root).transfer(request(task, output, phases))
                assertContentEquals(payload, output.readBytes())
                assertTrue(phases.any { it?.contains("migrating") == true })
            }
        }
    }

    @Test fun largeValidatedSourceUsesDisjointBoundedRanges(): Unit = runBlocking {
        withTimeout(45_000) {
            MockWebServer().use { server ->
                val payload = ByteArray(33 * 1024 * 1024) { (it % 251).toByte() }
                val fixture = RangeServer(payload); server.dispatcher = fixture
                val output = File(temporary.newFolder(), "video")
                engine(temporary.newFolder()).transfer(request(item(server.url("/video").toString()), output))
                assertContentEquals(payload, output.readBytes())
                val bounded = fixture.counts.keys.filter { it.matches(Regex("bytes=\\d+-\\d+")) && it != "bytes=0-0" }
                assertTrue(bounded.size >= 4, "Expected persisted disjoint Media3 block requests, got $bounded")
            }
        }
    }

    @Test fun serverIgnoringRangesUsesSafeSingleConnectionCompatibility(): Unit = runBlocking {
        withTimeout(15_000) {
            MockWebServer().use { server ->
                val payload = ByteArray(800_000) { (it % 239).toByte() }
                val fixture = RangeServer(payload).apply { ignoreRanges = true }; server.dispatcher = fixture
                val output = File(temporary.newFolder(), "video")
                engine(temporary.newFolder()).transfer(request(item(server.url("/opaque").toString()), output))
                assertContentEquals(payload, output.readBytes())
            }
        }
    }

    @Test fun cancellingARequestReleasesTheCacheForSubsequentResume(): Unit = runBlocking {
        withTimeout(12_000) {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
                val root = temporary.newFolder(); val output = File(temporary.newFolder(), "video")
                val task = item(server.url("/video").toString())
                val execution = request(task, output).copy(client = downloadHttpClient.newBuilder().readTimeout(10, TimeUnit.SECONDS).build())
                val work = launch { engine(root).transfer(execution) }
                assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(2, TimeUnit.SECONDS) })
                withTimeout(2_000) { work.cancelAndJoin() }
                server.dispatcher = RangeServer("resumed after cancel".toByteArray())
                engine(root).transfer(request(task, output))
                assertEquals("resumed after cancel", output.readText())
            }
        }
    }

}
