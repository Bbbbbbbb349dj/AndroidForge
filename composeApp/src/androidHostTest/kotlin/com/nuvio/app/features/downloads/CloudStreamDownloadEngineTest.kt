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
class CloudStreamDownloadEngineTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun item(url: String) = DownloadItem(id = "cloudstream-fixture", contentType = "series", parentMetaId = "fixture",
        parentMetaType = "series", videoId = "fixture:1:1", title = "Fixture", streamTitle = "Exact release",
        providerName = "Fixture", sourceUrl = url, fileName = "fixture.mp4", status = DownloadStatus.Downloading,
        createdAtEpochMs = 1, updatedAtEpochMs = 1)
    private fun request(item: DownloadItem, output: File, phases: MutableList<String?> = mutableListOf()) = DownloadExecution(
        item, FileDownloadSink(output), null, downloadHttpClient.newBuilder().readTimeout(2, TimeUnit.SECONDS).build(),
        onHeaders = { _, _ -> }, onProgress = { _, _ -> }, onPhase = { synchronized(phases) { phases += it } })
    private fun backend(root: File) = CloudStreamDownloadBackend(RuntimeEnvironment.getApplication(), root)
    private class Origin(@Volatile var bytes: ByteArray, val validator: Boolean = true) : Dispatcher() {
        val requests = ConcurrentHashMap<String, Int>()
        @Volatile var etag = "\"cloudstream-fixture-v1\""
        @Volatile var disconnect = false
        @Volatile var stall = false
        @Volatile var ignoreRanges = false
        override fun dispatch(request: RecordedRequest): MockResponse {
            val range = request.getHeader("Range").orEmpty()
            requests.merge(range, 1, Int::plus)
            val parsed = Regex("bytes=(\\d+)-(\\d*)").matchEntire(range)
            val effectiveRange = parsed?.takeUnless { ignoreRanges }
            val start = effectiveRange?.groupValues?.get(1)?.toInt() ?: 0
            val end = minOf(effectiveRange?.groupValues?.get(2)?.toIntOrNull() ?: bytes.lastIndex, bytes.lastIndex)
            val response = MockResponse().setHeader("Content-Type", "video/mp4")
            if (validator) response.setHeader("ETag", etag)
            if (effectiveRange != null) response.setResponseCode(206).setHeader("Content-Range", "bytes $start-$end/${bytes.size}")
            response.setBody(Buffer().write(bytes, start, end-start+1))
            if (range != "bytes=0-0" && end > start && disconnect) { disconnect = false; response.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) }
            if (end > start && stall) response.throttleBody(1024, 1, TimeUnit.SECONDS)
            return response
        }
    }

    @Test fun cloudStreamForkProducesExactBytesWithoutVerificationPhase(): Unit = runBlocking {
        withTimeout(20_000) { MockWebServer().use { server ->
            val bytes = ByteArray(500_000) { (it % 251).toByte() }
            server.dispatcher = Origin(bytes)
            val root = temporary.newFolder(); val output = File(temporary.newFolder(), "result")
            val phases = mutableListOf<String?>()
            backend(root).transfer(request(item(server.url("/video").toString()), output, phases))
            assertContentEquals(bytes, output.readBytes())
            assertTrue(root.walk().any { it.name.endsWith(".v3.exo") })
            assertTrue(phases.none { it.orEmpty().contains("verif", true) || it.orEmpty().contains("checking", true) })
        } }
    }

    @Test fun interruptedCloudStreamWorkersResumeWithStableValidator(): Unit = runBlocking {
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

    @Test fun validatorlessSameUrlPartialResumesWithoutWholePrefixNetworkReread(): Unit = runBlocking {
        withTimeout(20_000) { MockWebServer().use { server ->
            val bytes = ByteArray(6*1024*1024) { (it % 239).toByte() }
            val origin = Origin(bytes, validator = false).apply { disconnect = true }
            server.dispatcher = origin
            val root = temporary.newFolder(); val output = File(temporary.newFolder(), "result")
            val execution = request(item(server.url("/video").toString()), output)
            assertFailsWith<IOException> { backend(root).transfer(execution) }
            assertTrue(output.length() > 0)
            val zeroBodyRequests = origin.requests.filterKeys { it.startsWith("bytes=0-") && it != "bytes=0-0" }.values.sum()
            backend(root).transfer(execution)
            assertContentEquals(bytes, output.readBytes())
            assertEquals(zeroBodyRequests, origin.requests.filterKeys { it.startsWith("bytes=0-") && it != "bytes=0-0" }.values.sum())
            assertTrue(origin.requests.keys.any { it.startsWith("bytes=") && !it.startsWith("bytes=0-") })
        } }
    }

    @Test fun validatorlessFreshSourceDownloadsNormally(): Unit = runBlocking {
        withTimeout(20_000) { MockWebServer().use { server ->
            val bytes = ByteArray(500_000) { (it % 251).toByte() }
            server.dispatcher = Origin(bytes, validator = false)
            val output = File(temporary.newFolder(), "result")
            backend(temporary.newFolder()).transfer(request(item(server.url("/video").toString()), output))
            assertContentEquals(bytes, output.readBytes())
        } }
    }

    @Test fun validatorlessServerIgnoringRangesStillAllowsFreshDownload(): Unit = runBlocking {
        withTimeout(20_000) { MockWebServer().use { server ->
            val bytes = ByteArray(500_000) { (it % 251).toByte() }
            server.dispatcher = Origin(bytes, validator = false).apply { ignoreRanges = true }
            val output = File(temporary.newFolder(), "result")
            backend(temporary.newFolder()).transfer(request(item(server.url("/video").toString()), output))
            assertContentEquals(bytes, output.readBytes())
        } }
    }

    @Test fun validatorlessResumeWithIgnoredRangesRetainsPartialWithoutPrefixReplay(): Unit = runBlocking {
        withTimeout(20_000) { MockWebServer().use { server ->
            val origin = Origin(ByteArray(6*1024*1024) { 17 }, validator = false).apply { disconnect = true }
            server.dispatcher = origin
            val root = temporary.newFolder(); val output = File(temporary.newFolder(), "result")
            val execution = request(item(server.url("/video").toString()), output)
            assertFailsWith<IOException> { backend(root).transfer(execution) }
            val saved = output.length()
            val bodyRequests = origin.requests.filterKeys { it != "bytes=0-0" }.values.sum()
            origin.ignoreRanges = true
            assertFailsWith<DownloadResumeException> { backend(root).transfer(execution) }
            assertEquals(saved, output.length())
            assertEquals(bodyRequests, origin.requests.filterKeys { it != "bytes=0-0" }.values.sum())
        } }
    }

    @Test fun validatorlessChangedUrlKeepsPartialAndRefusesMixing(): Unit = runBlocking {
        withTimeout(20_000) { MockWebServer().use { server ->
            val origin = Origin(ByteArray(6*1024*1024) { 17 }, validator = false).apply { disconnect = true }
            server.dispatcher = origin
            val root = temporary.newFolder(); val output = File(temporary.newFolder(), "result")
            val execution = request(item(server.url("/video").toString()), output)
            assertFailsWith<IOException> { backend(root).transfer(execution) }
            val saved = output.length()
            val bodyRequests = origin.requests.filterKeys { it != "bytes=0-0" }.values.sum()
            assertFailsWith<DownloadResumeException> {
                backend(root).transfer(execution.copy(item = execution.item.copy(sourceUrl = server.url("/changed").toString())))
            }
            assertEquals(saved, output.length())
            assertEquals(bodyRequests, origin.requests.filterKeys { it != "bytes=0-0" }.values.sum())
        } }
    }

    @Test fun validatorlessChangedLengthKeepsPartialAndRefusesMixing(): Unit = runBlocking {
        withTimeout(20_000) { MockWebServer().use { server ->
            val origin = Origin(ByteArray(6*1024*1024) { 17 }, validator = false).apply { disconnect = true }
            server.dispatcher = origin
            val root = temporary.newFolder(); val output = File(temporary.newFolder(), "result")
            val execution = request(item(server.url("/video").toString()), output)
            assertFailsWith<IOException> { backend(root).transfer(execution) }
            val saved = output.length()
            val bodyRequests = origin.requests.filterKeys { it != "bytes=0-0" }.values.sum()
            origin.bytes = ByteArray(origin.bytes.size + 100) { 42 }
            assertFailsWith<DownloadResumeException> { backend(root).transfer(execution) }
            assertEquals(saved, output.length())
            assertEquals(bodyRequests, origin.requests.filterKeys { it != "bytes=0-0" }.values.sum())
        } }
    }

    @Test fun changedStrongValidatorIsStillRejectedWithoutDiscardingBytes(): Unit = runBlocking {
        withTimeout(20_000) { MockWebServer().use { server ->
            val origin = Origin(ByteArray(6*1024*1024) { 17 }).apply { disconnect = true }
            server.dispatcher = origin
            val root = temporary.newFolder(); val output = File(temporary.newFolder(), "result")
            val execution = request(item(server.url("/video").toString()), output)
            assertFailsWith<IOException> { backend(root).transfer(execution) }
            val saved = output.length()
            origin.etag = "\"different-release\""
            assertFailsWith<DownloadResumeException> { backend(root).transfer(execution) }
            assertEquals(saved, output.length())
        } }
    }

    @Test fun pauseCancelsCloudStreamWorkersAndReleasesCacheForResume(): Unit = runBlocking {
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
    @Test fun completedCacheCanBeSavedOfflineAfterDestinationWriteFailureWithoutPrefixReread(): Unit = runBlocking {
        withTimeout(20_000) { MockWebServer().use { server ->
            val bytes = ByteArray(1000) { (it % 251).toByte() }; server.dispatcher = Origin(bytes)
            val root = temporary.newFolder(); val output = File(temporary.newFolder(), "result")
            val execution = request(item(server.url("/video").toString()), output)
            val failingSink = object : DownloadSink {
                override fun length() = output.takeIf { it.exists() }?.length() ?: 0L
                override fun input(): java.io.InputStream = error("Destination prefix must not be reread")
                override fun open(append: Boolean): java.io.FileOutputStream = object : java.io.FileOutputStream(output, append) {
                    override fun write(bytes: ByteArray, offset: Int, count: Int) { throw IOException("Fixture destination unavailable") }
                }
            }
            assertFailsWith<IOException> { backend(root).transfer(execution.copy(sink = failingSink)) }
            val requests = server.requestCount
            server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(503) }
            backend(root).transfer(execution)
            assertEquals(requests, server.requestCount)
            assertContentEquals(bytes, output.readBytes())
        } }
    }

    @Test fun finalCopyUsesDurableOffsetWithoutOpeningSavedDestinationForReading(): Unit = runBlocking {
        val bytes = ByteArray(500_000) { (it % 251).toByte() }
        val output = File(temporary.newFolder(), "result").apply { writeBytes(bytes.copyOf(123_456)) }
        val journal = Media3DownloadJournal(temporary.newFolder(), "fixture-release")
        journal.update { it.copy(copyIdentity = "fixture-copy", copiedBytes = output.length()) }
        var openedAt = -1L
        val sink = object : DownloadSink {
            override fun length() = output.length()
            override fun input(): java.io.InputStream = error("Saved destination must not be reread")
            override fun open(append: Boolean) = java.io.FileOutputStream(output, append)
        }
        copyManagedDownloadOutput(request(item("https://fixture.invalid/video"), output).copy(sink = sink),
            journal, bytes.size.toLong(), "fixture-copy") { offset ->
            openedAt = offset
            bytes.inputStream(offset.toInt(), bytes.size - offset.toInt())
        }
        assertEquals(123_456L, openedAt)
        assertContentEquals(bytes, output.readBytes())
    }

}
