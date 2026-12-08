package com.nuvio.app.features.downloads

import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
class CloudStreamBrowserCompatibilityTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun item(url: String) = DownloadItem(id = "browser-fixture", contentType = "movie", parentMetaId = "fixture",
        parentMetaType = "movie", videoId = "fixture", title = "Fixture", streamTitle = "Fixture",
        providerName = "Fixture", sourceUrl = url, fileName = "fixture.mp4", status = DownloadStatus.Downloading,
        createdAtEpochMs = 1, updatedAtEpochMs = 1)
    private fun request(url: String, output: File) = DownloadExecution(item(url), FileDownloadSink(output), null,
        downloadHttpClient.newBuilder().readTimeout(1, TimeUnit.SECONDS).build(), { _, _ -> }, { _, _ -> }, {})
    private fun backend() = CloudStreamDownloadBackend(RuntimeEnvironment.getApplication(), temporary.newFolder())

    @Test fun range403And416FallbackAreRealPlainGets(): Unit = runBlocking {
        for (code in listOf(403, 416)) MockWebServer().use { server ->
            val bytes = ByteArray(100_000) { (it % 251).toByte() }
            val plain = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = if (request.getHeader("Range") != null) {
                    MockResponse().setResponseCode(code)
                } else {
                    plain.incrementAndGet()
                    MockResponse().setHeader("Content-Type", "video/mp4").setBody(Buffer().write(bytes))
                }
            }
            val output = File(temporary.newFolder(), "result")
            withTimeout(15_000) { backend().transfer(request(server.url("/video").toString(), output)) }
            assertContentEquals(bytes, output.readBytes())
            assertTrue(plain.get() >= 1)
        }
    }

    @Test fun redirectCookieAndSourceHeadersSurviveWithoutCrossHostCredentialLeak(): Unit = runBlocking {
        MockWebServer().use { server ->
            val bytes = ByteArray(16_000) { 42 }
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path == "/start") return MockResponse().setResponseCode(302)
                        .setHeader("Location", "/video").setHeader("Set-Cookie", "redirect_session=private; Path=/; HttpOnly")
                    if (request.getHeader("Cookie")?.contains("redirect_session=private") != true ||
                        request.getHeader("Cookie")?.contains("source_session=private") != true ||
                        request.getHeader("Referer") != "https://source.invalid/" || request.getHeader("User-Agent") != "SourceAgent") {
                        return MockResponse().setResponseCode(403)
                    }
                    return MockResponse().setHeader("Content-Type", "video/mp4").setBody(Buffer().write(bytes))
                }
            }
            val output = File(temporary.newFolder(), "result")
            val r = request(server.url("/start").toString(), output)
            backend().transfer(r.copy(item = r.item.copy(sourceHeaders = mapOf("Cookie" to "source_session=private",
                "Referer" to "https://source.invalid/", "User-Agent" to "SourceAgent"))))
            assertContentEquals(bytes, output.readBytes())
            val jar = DownloadHttpSession(server.url("/").toString(), mapOf("Cookie" to "secret=private"), okhttp3.CookieJar.NO_COOKIES)
            assertTrue(jar.loadForRequest(server.url("/")).isNotEmpty())
            assertTrue(jar.loadForRequest(server.url("/").newBuilder().host("127.0.0.2").build()).isEmpty())
        }
    }

    @Test fun redirectAcrossHostsDoesNotForwardExplicitSessionOrAuthorization(): Unit = runBlocking {
        MockWebServer().use { server ->
            val bytes = ByteArray(1000) { 17 }
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path == "/start") return MockResponse().setResponseCode(302)
                        .setHeader("Location", server.url("/video").newBuilder().host("127.0.0.1").build())
                    if (request.getHeader("Cookie") != null || request.getHeader("Authorization") != null)
                        return MockResponse().setResponseCode(403)
                    return MockResponse().setHeader("Content-Type", "video/mp4").setBody(Buffer().write(bytes))
                }
            }
            val output = File(temporary.newFolder(), "result")
            val r = request(server.url("/start").toString(), output)
            backend().transfer(r.copy(item = r.item.copy(sourceHeaders = mapOf("Cookie" to "private_session=secret-cookie",
                "Authorization" to "Bearer secret-authorization"))))
            assertContentEquals(bytes, output.readBytes())
            val logs = com.nuvio.app.core.logging.InAppLogger.entries.value.filter { it.tag == "DownloadHTTP" }.joinToString { it.message }
            assertFalse(logs.contains("secret-cookie")); assertFalse(logs.contains("secret-authorization"))
            assertFalse(logs.contains("/start")); assertFalse(logs.contains("/video"))
        }
    }

    @Test fun rateLimitedProbeIsNotImmediatelyBypassedWithPlainGet(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "2"))
            val output = File(temporary.newFolder(), "result")
            val failure = assertFailsWith<DownloadHttpException> { backend().transfer(request(server.url("/video").toString(), output)) }
            assertEquals(429, failure.statusCode); assertEquals(2000L, failure.retryAfterMs)
            assertEquals(1, server.requestCount); assertFalse(output.exists())
        }
    }

    @Test fun retryAfterDeltaAndDateAreParsedWithoutLoggingValues() {
        fun response(value: String) = okhttp3.Response.Builder().request(okhttp3.Request.Builder().url("https://fixture.invalid/").build())
            .protocol(okhttp3.Protocol.HTTP_1_1).code(429).message("rate limited").header("Retry-After", value).build()
        assertEquals(2000L, downloadRetryAfter(response("2")))
        assertEquals(0L, downloadRetryAfter(response("Wed, 21 Oct 2015 07:28:00 GMT")))
        assertNull(downloadRetryAfter(response("invalid")))
    }

    @Test fun rejectedParallelWorkerDowngradesToOneOpenEndedConnection(): Unit = runBlocking {
        for (failure in listOf(403, 416, 429, 0)) withTimeout(30_000) { MockWebServer().use { server ->
            val bytes = ByteArray(22*1024*1024) { (it % 251).toByte() }
            val openEnded = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val range = request.getHeader("Range")
                    val parsed = range?.let { Regex("bytes=(\\d+)-(\\d*)").matchEntire(it) }
                    val start = parsed?.groupValues?.get(1)?.toInt() ?: 0
                    val bounded = parsed?.groupValues?.get(2)?.toIntOrNull()
                    if (start > 0 && bounded != null && failure != 0) return MockResponse().setResponseCode(failure).setHeader("Retry-After", "0")
                    if (range == null || parsed?.groupValues?.get(2) == "") openEnded.incrementAndGet()
                    val end = minOf(bounded ?: bytes.lastIndex, bytes.lastIndex)
                    return MockResponse().apply { if (failure != 416) setHeader("ETag", "\"fixture\"") }.setHeader("Content-Type", "video/mp4")
                        .apply { if (parsed != null) setResponseCode(206).setHeader("Content-Range", "bytes $start-$end/${bytes.size}") }
                        .setBody(Buffer().write(bytes, start, end-start+1))
                        .apply { if (failure == 0 && start > 0 && bounded != null) setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) }
                }
            }
            val output = File(temporary.newFolder(), "result")
            backend().transfer(request(server.url("/video").toString(), output))
            assertContentEquals(bytes, output.readBytes())
            assertTrue(openEnded.get() > 0)
        } }
    }

    @Test fun initialProbeSuccessDoesNotForceRangesOnSmallFile(): Unit = runBlocking {
        MockWebServer().use { server ->
            val bytes = ByteArray(100_000) { 17 }
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val range = request.getHeader("Range")
                    if (range == "bytes=0-0") return MockResponse().setResponseCode(206)
                        .setHeader("Content-Type", "video/mp4").setHeader("Content-Range", "bytes 0-0/${bytes.size}")
                        .setBody(Buffer().writeByte(17))
                    if (range != null) return MockResponse().setResponseCode(403)
                    return MockResponse().setHeader("Content-Type", "video/mp4").setBody(Buffer().write(bytes))
                }
            }
            val output = File(temporary.newFolder(), "result")
            backend().transfer(request(server.url("/video").toString(), output))
            assertContentEquals(bytes, output.readBytes())
        }
    }

    @Test fun stalledTransferDoesNotBlockAnotherActiveDownload(): Unit = runBlocking {
        withTimeout(10_000) { MockWebServer().use { server ->
            val bytes = ByteArray(16_000) { 71 }
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path == "/stalled") return MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
                    return MockResponse().setHeader("Content-Type", "video/mp4").setBody(Buffer().write(bytes))
                }
            }
            val stalled = launch { runCatching { backend().transfer(request(server.url("/stalled").toString(), File(temporary.newFolder(), "slow"))) } }
            val output = File(temporary.newFolder(), "fast")
            try {
                withTimeout(5000) { backend().transfer(request(server.url("/fast").toString(), output)) }
                assertContentEquals(bytes, output.readBytes())
            } finally { stalled.cancelAndJoin() }
        } }
    }
}
