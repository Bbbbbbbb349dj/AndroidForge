package com.nuvio.app.features.player

import android.app.Application
import android.net.Uri
import androidx.media3.datasource.DataSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.test.assertTrue
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MediaResponseValidationIntegrationTest {
    private val client = OkHttpClient.Builder().addInterceptor(MediaResponseValidationInterceptor()).build()

    @Test fun htmlWithSuccessStatusIsRejectedOnActualMedia3Path() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "video/mp4").setBody("<!DOCTYPE html><html>404 Not Found</html>"))
            val source = PlayerPlaybackNetworking.createHttpDataSourceFactory().createDataSource()
            try {
                val error = assertFailsWith<IOException> { source.open(DataSpec(Uri.parse(server.url("/video").toString()))) }
                var cause: Throwable? = error
                while (cause != null && cause !is MediaResponseException) cause = cause.cause
                assertEquals(MediaResponseFailure.INVALID_CONTENT, (cause as? MediaResponseException)?.failure)
            } finally { source.close() }
        }
    }

    @Test fun sniffedBytesAreNotConsumedAndWrongMimeIsAccepted() {
        MockWebServer().use { server ->
            val bytes = byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte(), 0, 1, 2, 3)
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody(okio.Buffer().write(bytes)))
            client.newCall(Request.Builder().url(server.url("/mkv")).build()).execute().use {
                assertContentEquals(bytes, it.body!!.bytes())
            }
        }
    }

    @Test fun sniffHasAnElapsedDeadlineAndDoesNotWaitForTheOrdinaryReadTimeout() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBodyDelay(3, TimeUnit.SECONDS).setBody("late media"))
            val bounded = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS)
                .addInterceptor(MediaResponseValidationInterceptor(sniffTimeoutMillis = 200L)).build()
            val started = System.nanoTime()
            assertFailsWith<IOException> {
                bounded.newCall(Request.Builder().url(server.url("/slow-body")).build()).execute().close()
            }
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 2_000L)
        }
    }

    @Test fun sniffDeadlineIsNotAppliedToTheRestOfTheMediaBody() {
        MockWebServer().use { server ->
            // Enough bytes for the bounded sniff arrive immediately, while the rest arrives
            // after the sniff deadline. Actual streaming must remain readable.
            val bytes = ByteArray(1024) { 0x42.toByte() }
            server.enqueue(MockResponse().setBody(okio.Buffer().write(bytes))
                .throttleBody(512L, 500L, TimeUnit.MILLISECONDS))
            val bounded = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS)
                .addInterceptor(MediaResponseValidationInterceptor(sniffTimeoutMillis = 200L)).build()
            bounded.newCall(Request.Builder().url(server.url("/stream")).build()).execute().use {
                assertContentEquals(bytes, it.body!!.bytes())
            }
        }
    }

    @Test fun ignoredNonzeroRangeFailsBeforeReturningBody() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("wrong bytes"))
            val error = assertFailsWith<MediaResponseException> {
                client.newCall(Request.Builder().url(server.url("/index")).header("Range", "bytes=5000000000-5000000010").build()).execute()
            }
            assertEquals(MediaResponseFailure.INVALID_RANGE, error.failure)
        }
    }

    @Test fun ignoredOpenEndedRangeUsesMedia3SkipAndReturnsCorrectResumeBytes() {
        for (chunked in listOf(false, true)) MockWebServer().use { server ->
            val bytes = ByteArray(4096) { (it % 251).toByte() }
            val body = okio.Buffer().write(bytes)
            server.enqueue(if (chunked) MockResponse().setChunkedBody(body, 173)
                else MockResponse().setBody(body))
            val source = PlayerPlaybackNetworking.createHttpDataSourceFactory().createDataSource()
            try {
                val remaining = source.open(DataSpec.Builder().setUri(server.url("/sequential-media").toString())
                    .setPosition(1024L).build())
                if (!chunked) assertEquals(3072L, remaining)
                assertEquals("bytes=1024-", server.takeRequest().getHeader("Range"))
                val received = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(317)
                while (true) {
                    val count = source.read(buffer, 0, buffer.size)
                    if (count == -1) break
                    received.write(buffer, 0, count)
                }
                assertContentEquals(bytes.copyOfRange(1024, bytes.size), received.toByteArray())
            } finally { source.close() }
        }
    }

    @Test fun ignoredRangeStillRejectsHtmlAtBodyStartBeforeSkipping() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("<!DOCTYPE html><html>Access denied</html>"))
            val source = PlayerPlaybackNetworking.createHttpDataSourceFactory().createDataSource()
            try {
                val error = assertFailsWith<IOException> {
                    source.open(DataSpec.Builder().setUri(server.url("/denied").toString()).setPosition(10L).build())
                }
                var cause: Throwable? = error
                while (cause != null && cause !is MediaResponseException) cause = cause.cause
                assertEquals(MediaResponseFailure.INVALID_CONTENT, (cause as? MediaResponseException)?.failure)
            } finally { source.close() }
        }
    }

    @Test fun validTailRangeDoesNotSniffArbitraryIndexBytesAsHtml() {
        MockWebServer().use { server ->
            val bytes = "<html>".toByteArray()
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 5000000000-5000000005/5000000006").setBody("<html>"))
            client.newCall(Request.Builder().url(server.url("/index")).header("Range", "bytes=5000000000-").build()).execute().use {
                assertContentEquals(bytes, it.body!!.bytes())
            }
        }
    }

    @Test fun actualHttp404IsPreservedForStatusSpecificRecovery() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404).setBody("<html>Not found</html>"))
            client.newCall(Request.Builder().url(server.url("/gone")).build()).execute().use {
                assertEquals(404, it.code)
            }
        }
    }

    @Test fun finalResourceIdentityComesFromTheActualOpenedDataSource() {
        MockWebServer().use { origin ->
            MockWebServer().use { cdn ->
                val target = cdn.url("/resolved-media")
                origin.enqueue(MockResponse().setResponseCode(302).setHeader("Location", target))
                cdn.enqueue(MockResponse().setHeader("ETag", "\"fixture-version\"").setBody("media"))
                val identity = PlaybackResourceIdentity()
                val source = PlayerPlaybackNetworking.createHttpDataSourceFactory()
                    .observingResourceIdentity(identity).createDataSource()
                val original = Uri.parse(origin.url("/start").toString())
                try {
                    source.open(DataSpec(original))
                    assertEquals(Uri.parse(target.toString()), identity.resolvedUri(original))
                } finally { source.close() }
            }
        }
    }

    @Test fun cookiesDoNotLeakAcrossRedirectOrigins() {
        MockWebServer().use { origin ->
            MockWebServer().use { cdn ->
                origin.enqueue(MockResponse().setResponseCode(302).setHeader("Location", cdn.url("/target")))
                cdn.enqueue(MockResponse().setBody("media"))
                PlayerPlaybackNetworking.playbackHttpClient.newCall(Request.Builder().url(origin.url("/start")).header("Cookie", "secret=value").build()).execute().close()
                assertEquals("secret=value", origin.takeRequest().getHeader("Cookie"))
                assertNull(cdn.takeRequest().getHeader("Cookie"))
            }
        }
    }
}
