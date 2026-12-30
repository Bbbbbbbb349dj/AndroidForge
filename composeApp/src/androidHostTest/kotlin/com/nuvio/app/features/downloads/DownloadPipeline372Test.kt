@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.downloads

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import java.io.EOFException
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.*
import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DownloadPipeline372Test {
    @get:Rule val temporary = TemporaryFolder()
    private fun item(url: String = "https://fixture.invalid/opaque") = DownloadItem(
        id = "window", contentType = "movie", parentMetaId = "movie", parentMetaType = "movie",
        videoId = "movie", title = "Fixture", streamTitle = "Fixture", providerName = "Fixture",
        sourceUrl = url, fileName = "offline.mp4", status = DownloadStatus.Downloading,
        createdAtEpochMs = 1, updatedAtEpochMs = 1,
    )

    @Test fun boundedWindowKeepsOneOrderedWriterAcrossUnevenTail(): Unit = runBlocking {
        val buffered = ConcurrentHashMap<Long, Long>()
        var offset = 7L
        transferRangeWindow(offset, 332L, 10L, 3, load = { start, count ->
            if (start == 17L) delay(20)
            buffered[start] = count
            assertTrue(buffered.size <= 3)
        }, drain = { start, count, local ->
            assertEquals(offset, start)
            if (local) assertEquals(count, buffered.remove(start))
            offset += count
        })
        assertEquals(332L, offset)
        assertTrue(buffered.isEmpty())
        assertFailsWith<EOFException> { copyDownloadStream(byteArrayOf(1, 2).inputStream(), null, 100, 3) }
        assertEquals(1, DownloadResourceBudget.transferLanes(80, false))
        assertEquals(1, DownloadResourceBudget.transferLanes(20, true))
        assertEquals(3, DownloadResourceBudget.transferLanes(20, false))
    }

    @Test fun ignoredRangeAndChunkedBodyUseOneRequestEvenAfterReopen(): Unit = runBlocking {
        MockWebServer().use { server ->
            val body = ByteArray(333_333) { (it % 211).toByte() }
            server.enqueue(MockResponse().setChunkedBody(Buffer().write(body), 8192))
            server.enqueue(MockResponse().setResponseCode(500))
            val task = item(server.url("/opaque").toString())
            val output = temporary.newFile()
            val root = temporary.newFolder()
            repeat(2) {
                CloudStreamDownloadBackend(RuntimeEnvironment.getApplication(), root).transfer(
                    DownloadExecution(task, FileDownloadSink(output), null, downloadHttpClient, { _, _ -> }, { _, _ -> }, {}))
            }
            assertContentEquals(body, output.readBytes())
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun freshSnapshotAndOfflineReadShareOneRedirectedManifest(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/real/master.m3u8"))
            server.enqueue(MockResponse().setBody("#EXTM3U\n#first long manifest"))
            server.enqueue(MockResponse().setBody("#EXTM3U\n#new"))
            val cache = SimpleCache(temporary.newFolder(), NoOpCacheEvictor())
            try {
                val uri = Uri.parse(server.url("/entry").toString())
                val keys = DownloadCacheKeys(cache)
                fun factory() = CacheDataSource.Factory().setCache(cache).setCacheKeyFactory(keys)
                val upstream = factory().setUpstreamDataSourceFactory(OkHttpDataSource.Factory(downloadHttpClient))
                val offline = factory().setUpstreamDataSourceFactory(null)
                val first = cachedAdaptiveManifest(uri, upstream, cache)
                val reread = cachedAdaptiveManifest(uri, offline)
                assertEquals("/real/master.m3u8", first.first.path)
                assertEquals(first.first, reread.first)
                assertContentEquals(first.second, reread.second)
                assertEquals(2, server.requestCount)
                assertEquals("#EXTM3U\n#new", cachedAdaptiveManifest(uri, upstream, cache).second.decodeToString())
                assertEquals("/entry", cachedAdaptiveManifest(uri, offline).first.path)
                assertEquals(3, server.requestCount)
            } finally { cache.release() }
        }
    }

    @Test fun multipleTracksRespectExplicitQualityLanguageAndNoDowngrade() {
        fun video(height: Int, bitrate: Int, role: Int = 0) = Format.Builder().setHeight(height)
            .setAverageBitrate(bitrate).setRoleFlags(role).build()
        val tracks = listOf(video(720, 2000), video(1080, 2500), video(1080, 4000), video(2160, 8000, C.ROLE_FLAG_TRICK_PLAY))
        assertEquals(4000, item().selectAdaptiveVideo(tracks) { it }.bitrate)
        assertEquals(720, item().copy(selectedVideoHeight = 720).selectAdaptiveVideo(tracks) { it }.height)
        assertFailsWith<DownloadResumeException> { item().copy(selectedVideoHeight = 2160).selectAdaptiveVideo(tracks) { it } }
        val audio = listOf(Format.Builder().setLanguage("hi").build(),
            Format.Builder().setLanguage("en").setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build())
        assertEquals("en", item().selectAdaptiveAudio(audio) { it }?.language)
        assertEquals("hi", item().copy(selectedAudioLanguage = "hi").selectAdaptiveAudio(audio) { it }?.language)
        assertFailsWith<DownloadResumeException> { item().copy(selectedAudioLanguage = "ja").selectAdaptiveAudio(audio) { it } }
    }
}
