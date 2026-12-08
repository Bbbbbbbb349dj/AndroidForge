package com.nuvio.app.features.downloads

import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.mockwebserver.*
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
@Config(sdk = [34], application = android.app.Application::class)
class NativeDownloadManagerTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun item(url: String) = DownloadItem(id = "native-fixture", contentType = "series", parentMetaId = "fixture",
        parentMetaType = "series", videoId = "fixture:1:1", title = "Fixture", streamTitle = "Exact release",
        providerName = "Fixture", sourceUrl = url, fileName = "fixture.mp4", status = DownloadStatus.Downloading,
        createdAtEpochMs = 1, updatedAtEpochMs = 1)
    private fun request(item: DownloadItem, output: File, phases: MutableList<String?> = mutableListOf()) = DownloadExecution(
        item, FileDownloadSink(output), null, downloadHttpClient.newBuilder().readTimeout(2, TimeUnit.SECONDS).build(),
        onHeaders = { _, _ -> }, onProgress = { _, _ -> }, onPhase = { synchronized(phases) { phases += it } })
    private fun backend(root: File) = NativeDownloadManagerBackend(RuntimeEnvironment.getApplication(), root)
    private class Origin(val bytes: ByteArray, val validator: Boolean = true) : Dispatcher() {
        val requests = ConcurrentHashMap<String, Int>()
        @Volatile var disconnect = false
        @Volatile var stall = false
        override fun dispatch(request: RecordedRequest): MockResponse {
            val range = request.getHeader("Range").orEmpty()
            requests.merge(range, 1, Int::plus)
            val parsed = Regex("bytes=(\\d+)-(\\d*)").matchEntire(range)
            val start = parsed?.groupValues?.get(1)?.toInt() ?: 0
            val end = minOf(parsed?.groupValues?.get(2)?.toIntOrNull() ?: bytes.lastIndex, bytes.lastIndex)
            val response = MockResponse().setHeader("Content-Type", "video/mp4")
            if (validator) response.setHeader("ETag", "\"native-fixture-v1\"")
            if (parsed != null) response.setResponseCode(206).setHeader("Content-Range", "bytes $start-$end/${bytes.size}")
            response.setBody(Buffer().write(bytes, start, end-start+1))
            if (end > start && disconnect) { disconnect = false; response.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) }
            if (end > start && stall) response.throttleBody(1024, 1, TimeUnit.SECONDS)
            return response
        }
    }

    @Test fun actualDownloadManagerPersistsIndexAndProducesExactBytesWithoutVerificationPhase(): Unit = runBlocking {
        withTimeout(20_000) { MockWebServer().use { server ->
            val bytes = ByteArray(500_000) { (it % 251).toByte() }
            server.dispatcher = Origin(bytes)
            val root = temporary.newFolder(); val output = File(temporary.newFolder(), "result")
            val phases = mutableListOf<String?>()
            backend(root).transfer(request(item(server.url("/video").toString()), output, phases))
            assertContentEquals(bytes, output.readBytes())
            assertTrue(root.walk().any { it.name == "manager-index.db" })
            assertTrue(phases.none { it.orEmpty().contains("verif", true) || it.orEmpty().contains("checking", true) })
        } }
    }

    @Test fun interruptedManagerRecreationResumesCachedHolesWithStableValidator(): Unit = runBlocking {
        withTimeout(30_000) { MockWebServer().use { server ->
            val bytes = ByteArray(6*1024*1024) { (it % 239).toByte() }
            val origin = Origin(bytes).apply { disconnect = true }; server.dispatcher = origin
            val root = temporary.newFolder(); val output = File(temporary.newFolder(), "result")
            val execution = request(item(server.url("/video").toString()), output)
            assertFailsWith<IOException> { backend(root).transfer(execution) }
            backend(root).transfer(execution)
            assertContentEquals(bytes, output.readBytes())
            assertTrue(origin.requests.keys.any { it.startsWith("bytes=") && !it.startsWith("bytes=0-") })
        } }
    }

    @Test fun validatorlessPartialSettlesWithoutWholePrefixNetworkReread(): Unit = runBlocking {
        withTimeout(20_000) { MockWebServer().use { server ->
            val origin = Origin(ByteArray(6*1024*1024) { 17 }, validator = false).apply { disconnect = true }
            server.dispatcher = origin
            val root = temporary.newFolder(); val output = File(temporary.newFolder(), "result")
            val execution = request(item(server.url("/video").toString()), output)
            assertFailsWith<IOException> { backend(root).transfer(execution) }
            val bodyRequests = origin.requests.filterKeys { it != "bytes=0-0" }.values.sum()
            assertFailsWith<DownloadResumeException> { backend(root).transfer(execution) }
            assertEquals(bodyRequests, origin.requests.filterKeys { it != "bytes=0-0" }.values.sum())
            assertTrue(root.walk().any { it.name.endsWith(".v3.exo") })
        } }
    }

    @Test fun finalizationRetryDoesNotContactOrigin(): Unit = runBlocking {
        withTimeout(20_000) { MockWebServer().use { server ->
            val bytes = ByteArray(350_000) { (it % 239).toByte() }; server.dispatcher = Origin(bytes)
            val root = temporary.newFolder(); val output = File(temporary.newFolder(), "result")
            val execution = request(item(server.url("/video").toString()), output)
            assertFailsWith<IOException> { backend(root).transfer(execution.copy(sink = object : DownloadSink {
                override fun length() = 0L
                override fun open(append: Boolean): java.io.FileOutputStream = throw IOException("Storage unavailable")
            })) }
            val before = server.requestCount
            server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(503) }
            backend(root).transfer(execution)
            assertEquals(before, server.requestCount)
            assertContentEquals(bytes, output.readBytes())
        } }
    }

    @Test fun pauseCancelsNativeManagerAndReleasesCacheForResume(): Unit = runBlocking {
        withTimeout(20_000) { MockWebServer().use { server ->
            val bytes = ByteArray(500_000) { (it % 251).toByte() }; val origin = Origin(bytes).apply { stall = true }
            server.dispatcher = origin
            val root = temporary.newFolder(); val output = File(temporary.newFolder(), "result")
            val execution = request(item(server.url("/video").toString()), output)
            val running = async { backend(root).transfer(execution) }
            while (origin.requests.filterKeys { it != "bytes=0-0" }.isEmpty()) delay(20)
            withTimeout(2_000) { running.cancelAndJoin() }
            origin.stall = false
            backend(root).transfer(execution)
            assertContentEquals(bytes, output.readBytes())
        } }
    }
}
