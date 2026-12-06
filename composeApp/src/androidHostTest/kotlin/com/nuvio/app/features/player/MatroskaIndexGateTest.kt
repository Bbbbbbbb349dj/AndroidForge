@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.app.Application
import android.net.Uri
import androidx.media3.datasource.DataSpec
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MatroskaIndexGateTest {
    @Test fun disposingQueuedIndexCancelsWithoutStartingItAndRejectsLateRegistration() {
        val gate = MatroskaIndexGate()
        val ran = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)
        gate.register(cancel = { cancelled.set(true) }) { ran.set(true) }
        gate.close()
        gate.playbackEstablished()
        assertTrue(cancelled.get())
        assertFalse(ran.get())
        val lateCancelled = AtomicBoolean(false)
        gate.register(cancel = { lateCancelled.set(true) }) { error("Disposed gate started late index") }
        assertTrue(lateCancelled.get())
        gate.resume()
        gate.register(cancel = { lateCancelled.set(false) }) { error("Closed gate resumed") }
        assertFalse(lateCancelled.get())
    }

    @Test fun indexCancellationUnblocksActualMedia3HeadersButLeavesMediaRequestsWorking() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            server.enqueue(MockResponse().setBody("healthy media"))
            val gate = MatroskaIndexGate()
            val indexCalls = PlaybackCallScope()
            val mediaCalls = PlaybackCallScope()
            val index = PlayerPlaybackNetworking.createHttpDataSourceFactory(callScope = indexCalls).createDataSource()
            val media = PlayerPlaybackNetworking.createHttpDataSourceFactory(callScope = mediaCalls).createDataSource()
            val done = CountDownLatch(1)
            val failed = AtomicBoolean(false)
            try {
                gate.register(cancel = indexCalls::close) {
                    try {
                        index.open(DataSpec.Builder().setUri(Uri.parse(server.url("/cues").toString())).setPosition(4_999_999_932L).setLength(61_440L).build())
                    } catch (expected: IOException) {
                        failed.set(true)
                    } finally {
                        index.close()
                        done.countDown()
                    }
                }
                gate.playbackEstablished()
                val request = server.takeRequest(5, TimeUnit.SECONDS)
                assertEquals("/cues", request?.path)
                assertEquals("bytes=4999999932-5000061371", request?.getHeader("Range"))
                val started = System.nanoTime()
                gate.cancelActive()
                assertTrue(done.await(2, TimeUnit.SECONDS), "Cancel actual socket IO, not just an executor Future")
                assertTrue(failed.get())
                assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 2_000L)
                val lateCancelled = AtomicBoolean(false)
                gate.register(cancel = { lateCancelled.set(true) }) { error("Aborted gate accepted work") }
                assertTrue(lateCancelled.get())
                // Same shared transport/pool, unrelated P0 scope: an actual open/read must succeed.
                media.open(DataSpec(Uri.parse(server.url("/media").toString())))
                val buffer = ByteArray(13)
                var size = 0
                while (size < buffer.size) {
                    val read = media.read(buffer, size, buffer.size - size)
                    if (read < 0) break
                    size += read
                }
                assertEquals("healthy media", buffer.copyOf(size).toString(Charsets.UTF_8))
            } finally {
                gate.close()
                indexCalls.close()
                mediaCalls.close()
                media.close()
            }
        }
    }

    @Test fun onlyExplicitRetryResumesAnAbortedButNotDisposedGate() {
        val gate = MatroskaIndexGate()
        try {
            gate.cancelActive()
            gate.resume()
            val ran = CountDownLatch(1)
            gate.register { ran.countDown() }
            gate.playbackEstablished()
            assertTrue(ran.await(2, TimeUnit.SECONDS))
        } finally { gate.close() }
    }
}
