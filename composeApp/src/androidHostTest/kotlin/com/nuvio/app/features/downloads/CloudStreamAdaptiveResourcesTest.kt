@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.downloads

import androidx.media3.common.MediaItem
import androidx.media3.common.StreamKey
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.*

/** Resource/cache routing checks only; decoded offline playability is a separate device gate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CloudStreamAdaptiveResourcesTest {
    @get:Rule val temporary = TemporaryFolder()
    @Test fun hlsRelativeManifestInitKeyAndSegmentsAreCachedForNetworkFreeExport() = checkResources(false)
    @Test fun dashVideoAndAudioInitializationAndSegmentsAreCachedForNetworkFreeExport() = checkResources(true)

    private fun checkResources(dash: Boolean): Unit = runBlocking {
        withTimeout(20_000) { MockWebServer().use { server ->
            val resources = if (dash) (listOf("v", "a").flatMap { id -> listOf("init-$id.mp4", "seg-$id-1.m4s", "seg-$id-2.m4s") })
                else listOf("init.mp4", "key.bin", "segment1.m4s", "segment2.m4s")
            val payloads = resources.associateWith { path -> ByteArray(if (path == "key.bin") 16 else 1000) { (it + path.hashCode()).toByte() } }
            val manifest = if (dash) """
                <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT8S" minBufferTime="PT1S">
                  <Period duration="PT8S">
                    <AdaptationSet mimeType="video/mp4" codecs="avc1.42c01e" contentType="video">
                      <SegmentTemplate timescale="1" duration="4" startNumber="1" initialization="init-${'$'}RepresentationID${'$'}.mp4" media="seg-${'$'}RepresentationID${'$'}-${'$'}Number${'$'}.m4s"/>
                      <Representation id="v" bandwidth="1000" width="320" height="180"/>
                    </AdaptationSet>
                    <AdaptationSet mimeType="audio/mp4" codecs="mp4a.40.2" contentType="audio" lang="en">
                      <SegmentTemplate timescale="1" duration="4" startNumber="1" initialization="init-${'$'}RepresentationID${'$'}.mp4" media="seg-${'$'}RepresentationID${'$'}-${'$'}Number${'$'}.m4s"/>
                      <Representation id="a" bandwidth="1000" audioSamplingRate="48000"/>
                    </AdaptationSet>
                  </Period>
                </MPD>
            """.trimIndent() else """
                #EXTM3U
                #EXT-X-VERSION:6
                #EXT-X-TARGETDURATION:4
                #EXT-X-MAP:URI="init.mp4"
                #EXT-X-KEY:METHOD=AES-128,URI="key.bin",IV=0x00000000000000000000000000000001
                #EXTINF:4,
                segment1.m4s
                #EXTINF:4,
                segment2.m4s
                #EXT-X-ENDLIST
            """.trimIndent()
            val path = if (dash) "manifest.mpd" else "media.m3u8"
            val attempts = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
            val flaky = resources.last()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val name = request.path.orEmpty().substringAfterLast('/')
                    val attempt = attempts.computeIfAbsent(name) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet()
                    return when {
                        name == flaky && attempt == 1 -> MockResponse().setResponseCode(503)
                        request.path == "/entry" -> MockResponse().setResponseCode(302).setHeader("Location", "/real/$path")
                        name == path -> MockResponse().setHeader("Content-Type", if (dash) "application/dash+xml" else "application/vnd.apple.mpegurl").setBody(manifest)
                        name in payloads -> MockResponse().setBody(Buffer().write(payloads.getValue(name)))
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val cache = SimpleCache(temporary.newFolder(), NoOpCacheEvictor())
            try {
                val keysFactory = DownloadCacheKeys(cache)
                val factory = CacheDataSource.Factory().setCache(cache)
                    .setCacheKeyFactory(keysFactory)
                    .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(downloadHttpClient.newBuilder()
                        .addNetworkInterceptor(cloudStreamHttpSafety()).build()))
                val keys = if (dash) listOf(StreamKey(0,0,0), StreamKey(0,1,0)) else emptyList()
                val item = DownloadItem(id = "adaptive", contentType = "movie", parentMetaId = "adaptive", parentMetaType = "movie",
                    videoId = "adaptive", title = "Fixture", streamTitle = "Fixture", providerName = "Fixture",
                    sourceUrl = server.url("/entry").toString(), fileName = "fixture.mp4", status = DownloadStatus.Downloading,
                    createdAtEpochMs = 1, updatedAtEpochMs = 1)
                val execution = DownloadExecution(item, FileDownloadSink(File(temporary.newFolder(), "result")),
                    null, downloadHttpClient, { _, _ -> }, { _, _ -> }, {})
                val mediaItem = MediaItem.Builder().setUri(item.sourceUrl).setStreamKeys(keys).build()
                downloadCloudStreamAdaptiveResources(execution, mediaItem, keys, dash, factory, cache)
                resources.forEach { assertEquals(if (it == flaky) 2 else 1, attempts[it]?.get()) }
                val requests = server.requestCount
                val cachedBytesRead = java.util.concurrent.atomic.AtomicLong()
                factory.setCacheReadDataSourceFactory {
                    val reader = androidx.media3.datasource.FileDataSource()
                    object : androidx.media3.datasource.DataSource by reader {
                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                            val count = reader.read(buffer, offset, length)
                            if (count > 0) cachedBytesRead.addAndGet(count.toLong())
                            return count
                        }
                    }
                }
                downloadCloudStreamAdaptiveResources(execution, mediaItem, keys, dash, factory, cache)
                assertEquals(requests, server.requestCount, "Completed resources must not be fetched again")
                assertTrue(cachedBytesRead.get() <= manifest.toByteArray().size,
                    "Only the small manifest may be parsed again; completed media bytes must not be reread")
                val offline = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(null)
                    .setCacheKeyFactory(keysFactory)
                payloads.forEach { (name, expected) ->
                    DataSourceInputStream(offline.createDataSource(), DataSpec.Builder().setUri(server.url("/real/$name").toString())
                        .setKey(if (dash) server.url("/real/$name").toString() else null).build()).use {
                        assertContentEquals(expected, it.readBytes(), name)
                    }
                }
                assertEquals(requests, server.requestCount)
            } finally { cache.release() }
        } }
    }
}
