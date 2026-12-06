package com.nuvio.app.features.player

import android.app.Application
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlaybackCallScopeTest {
    @Test fun cancellationUnblocksAnActualHeaderWaitWithoutCancellingOtherSessions() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeadersDelay(20, TimeUnit.SECONDS).setBody("late"))
            val scope = PlaybackCallScope()
            val shared = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
            val call = scope.factory(shared).newCall(Request.Builder().url(server.url("/slow")).build())
            val other = PlaybackCallScope().factory(shared)
                .newCall(Request.Builder().url(server.url("/other")).build())
            val executor = Executors.newSingleThreadExecutor()
            try {
                val completed = executor.submit<Boolean> {
                    try { call.execute().use { it.body?.string() }; false }
                    catch (expected: IOException) { call.isCanceled() }
                }
                // Wait for the real server request, not an assumed scheduling delay.
                assertEquals("/slow", server.takeRequest(5, TimeUnit.SECONDS)?.path)
                scope.cancelActive()
                assertTrue(completed.get(5, TimeUnit.SECONDS))
                assertFalse(other.isCanceled())
                server.enqueue(MockResponse().setBody("healthy"))
                other.execute().use { assertEquals("healthy", it.body?.string()) }
            } finally {
                scope.close()
                other.cancel()
                executor.shutdownNow()
                shared.connectionPool.evictAll()
                shared.dispatcher.executorService.shutdownNow()
            }
        }
    }

    @Test fun closedSessionRejectsLateCallsButCannotCancelAnUnrelatedSession() {
        val client = OkHttpClient()
        val scope = PlaybackCallScope()
        val factory = scope.factory(client)
        val request = Request.Builder().url("https://example.invalid/media").build()
        val first = factory.newCall(request)
        scope.close()
        val late = factory.newCall(request)
        assertTrue(first.isCanceled())
        assertTrue(late.isCanceled())
        scope.resume()
        assertTrue(factory.newCall(request).isCanceled())
        assertFalse(PlaybackCallScope().factory(client).newCall(request).isCanceled())
    }

    @Test fun completedCallsLeaveTheRegistryAndRetryCanCreateNewCalls() {
        val scope = PlaybackCallScope()
        val factory = scope.factory(OkHttpClient())
        val request = Request.Builder().url("https://example.invalid/media").build()
        val completed = factory.newCall(request)
        scope.finished(completed)
        scope.cancelActive()
        assertFalse(completed.isCanceled())
        assertTrue(factory.newCall(request).isCanceled())
        scope.resume()
        val retry = factory.newCall(request)
        assertFalse(retry.isCanceled())
        scope.close()
        assertTrue(retry.isCanceled())
    }
}
