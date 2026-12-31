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
import java.io.File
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

    @Test fun opaqueRangePlaylistUsesAdaptiveValidationInsteadOfSavingText(): Unit = runBlocking {
        assertEquals("hls", adaptiveDownloadFormat("application/vnd.apple.mpegurl; charset=utf-8", "https://fixture.invalid/load"))
        assertEquals("dash", adaptiveDownloadFormat("application/dash+xml", "https://fixture.invalid/load"))
        assertNull(adaptiveDownloadFormat(null, "https://fixture.invalid/video.mkv?next=index.m3u8"))
        MockWebServer().use { server ->
            val manifest = "#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10,\nclip.ts\n"
            val size = manifest.length
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-0/$size").setBody("#"))
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-${size-1}/$size").setBody(manifest))
            server.enqueue(MockResponse().setBody(manifest))
            server.enqueue(MockResponse().setResponseCode(500))
            val task = item(server.url("/index.php?key=example").toString())
            val output = temporary.newFile()
            val error = assertFailsWith<DownloadResumeException> {
                CloudStreamDownloadBackend(RuntimeEnvironment.getApplication(), temporary.newFolder()).transfer(
                    DownloadExecution(task, FileDownloadSink(output), null, downloadHttpClient, { _, _ -> }, { _, _ -> }, {}))
            }
            assertTrue(error.message.orEmpty().contains("Live or incomplete HLS"))
            assertEquals(0L, output.length())
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun stalledHttpBodyRetriesInsideOneWorkerAndReleasesItsSocket(): Unit = runBlocking {
        val clip = android.util.Base64.decode(MOVIE, 0)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(clip)).setBodyDelay(3, java.util.concurrent.TimeUnit.SECONDS))
            server.enqueue(MockResponse().setBody(Buffer().write(clip)))
            val client = downloadHttpClient.newBuilder()
                .addInterceptor(downloadIdleInterceptor(800, 20) { System.nanoTime() / 1_000_000L })
                .build()
            AndroidDownloadStore(temporary.newFolder(), { it }, { it }).use { store ->
                val task = item(server.url("/stalled").toString()).copy(fileName = "stalled.mp4",
                    recoveryFilters = BatchDownloadFilters(saveSubtitles = false, saveSkipMarkers = false))
                val scheduler = AndroidDownloadScheduler(RuntimeEnvironment.getApplication(), transferClient = client,
                    transferStore = store, networkAllowed = { true }, prepareSubtitles = { _, _ -> },
                    queuePolicy = { DownloadQueuePolicy(2, 2, 1, true) })
                withTimeout(20_000) { scheduler.executeUntilSettled(store.begin(task)) { } }
                val row = assertNotNull(store.get(task.fileName))
                assertEquals(DownloadStatus.Completed, row.item.status, row.item.errorMessage)
                assertEquals(1L, row.workerStarts)
                assertEquals(2L, row.transferAttempts)
                assertEquals(1, row.retryCount)
                assertFalse(row.item.recoveryAttempted)
                assertEquals(2, server.requestCount)
                assertContentEquals(clip, File(scheduler.directory, task.fileName).readBytes())
            }
        }
    }

    @Test fun boundedWindowKeepsOneOrderedWriterAcrossUnevenTail(): Unit = runBlocking {
        for (lanes in 1..10) {
        val buffered = ConcurrentHashMap<Long, Long>()
        var offset = 7L
        transferRangeWindow(offset, 332L, 10L, lanes, load = { start, count ->
            if (start == 17L) delay(20)
            buffered[start] = count
            assertTrue(buffered.size <= lanes)
        }, drain = { start, count, local ->
            assertEquals(offset, start)
            if (local) assertEquals(count, buffered.remove(start))
            offset += count
        })
        assertEquals(332L, offset)
        assertTrue(buffered.isEmpty())
        }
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

    @Test fun rejectedProbeContinuesAtRealOffsetAndPreservesPartial(): Unit = runBlocking {
        for (mode in listOf("range", "plain", "changed")) {
            MockWebServer().use { server ->
                val bytes = ByteArray(222_333) { (it % 233).toByte() }
                val kept = 123_456
                val task = item(server.url("/file").toString()).copy(downloadedBytes = kept.toLong())
                val output = temporary.newFile().apply { writeBytes(bytes.copyOf(kept)) }
                val root = temporary.newFolder()
                val identity = downloadDigest(listOf(task.id, task.videoId, task.providerName,
                    task.streamTitle, task.selectedVideoRepresentation, task.selectedVideoHeight,
                    task.selectedAudioLanguage, task.audioVariant, task.providerAddonId, task.sourceProfileId,
                    task.sourceAccountId).joinToString("\u0000"))
                val journal = Media3DownloadJournal(File(root, downloadDigest(task.fileName)), identity)
                journal.update { it.copy(validator = "\"v1\"", total = bytes.size.toLong(), sourceIdentity = downloadDigest(task.sourceUrl)) }
                server.enqueue(MockResponse().setResponseCode(403))
                if (mode == "range") {
                    server.enqueue(MockResponse().setResponseCode(206).setHeader("ETag", "\"v1\"")
                        .setHeader("Content-Range", "bytes $kept-${bytes.lastIndex}/${bytes.size}")
                        .setBody(Buffer().write(bytes, kept, bytes.size - kept)))
                } else {
                    server.enqueue(MockResponse().setResponseCode(416))
                    val copy = bytes.copyOf()
                    if (mode == "changed") copy[kept - 1] = (copy[kept - 1] + 1).toByte()
                    server.enqueue(MockResponse().setHeader("ETag", "\"v1\"").setBody(Buffer().write(copy)))
                }
                val backend = CloudStreamDownloadBackend(RuntimeEnvironment.getApplication(), root)
                val request = DownloadExecution(task, FileDownloadSink(output), "\"v1\"", downloadHttpClient, { _, _ -> }, { _, _ -> }, {})
                if (mode == "changed") {
                    assertFailsWith<DownloadResumeException> { backend.transfer(request) }
                    assertContentEquals(bytes.copyOf(kept), output.readBytes())
                } else {
                    backend.transfer(request)
                    assertContentEquals(bytes, output.readBytes())
                }
                assertEquals("bytes=0-0", server.takeRequest().getHeader("Range"))
                assertEquals("bytes=$kept-", server.takeRequest().getHeader("Range"))
            }
        }
    }

    @Test fun rateLimitIsSharedBySiblingFilesUntilHostCooldownExpires() {
        MockWebServer().use { server ->
            var now = 500L
            val budget = DownloadOriginBudget(2) { now }
            val client = downloadHttpClient.newBuilder().addNetworkInterceptor(budget)
                .addNetworkInterceptor(cloudStreamHttpSafety()).build()
            fun fetch(path: String) = client.newCall(buildDownloadRequest(server.url(path).toString(), emptyMap()))
                .execute().use { it.body?.string() }
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "5"))
            server.enqueue(MockResponse().setBody("available"))
            assertEquals(429, assertFailsWith<DownloadHttpException> { fetch("/first") }.statusCode)
            now += 1000
            assertEquals(4000L, assertFailsWith<DownloadHttpException> { fetch("/second") }.retryAfterMs)
            assertEquals(1, server.requestCount)
            now += 4000
            assertEquals("available", fetch("/second"))
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun interruptedExportRewritesOnlyTheUnsyncedTail(): Unit = runBlocking {
        val data = ByteArray(24_999) { (it % 251).toByte() }
        val output = temporary.newFile().apply { writeBytes(data.copyOf(10_000) + ByteArray(1_234)) }
        val journal = Media3DownloadJournal(temporary.newFolder(), "release")
        journal.update { it.copy(complete = true, copiedBytes = 10_000, copyIdentity = "source") }
        val r = DownloadExecution(item(), FileDownloadSink(output), null, downloadHttpClient, { _, _ -> }, { _, _ -> }, {})
        copyManagedDownloadOutput(r, journal, data.size.toLong(), "source") { offset ->
            assertEquals(10_000L, offset)
            data.inputStream(offset.toInt(), data.size - offset.toInt())
        }
        assertContentEquals(data, output.readBytes())
    }

    @Test fun offlineTitleRequiresReadableVideoAndAudioSamples() {
        val app = RuntimeEnvironment.getApplication()
        val movie = temporary.newFile("title.mp4").apply { writeBytes(android.util.Base64.decode(MOVIE, 0)) }
        val facts = inspectDownloadedTitle(app, Uri.fromFile(movie), item())
        assertTrue(facts.videoMime.orEmpty().startsWith("video/"))
        assertTrue(facts.audioMime.orEmpty().startsWith("audio/"))
        val silent = temporary.newFile("no-audio.mp4").apply { writeBytes(android.util.Base64.decode(VIDEO_ONLY, 0)) }
        assertFailsWith<DownloadResumeException> { inspectDownloadedTitle(app, Uri.fromFile(silent), item()) }
    }

    // Synthetic, one-second 32x32 H.264 color frame. The first copy also has a silent
    // 8 kHz mono AAC track. No remote media, device files or network needed.
    internal companion object {
        const val MOVIE = "AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAAVWbW9vdgAAAGxtdmhkAAAAAAAAAAAAAAAAAAAD6AAAA+gAAQAAAQAA" +
            "AAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAwAA" +
            "Alh0cmFrAAAAXHRraGQAAAADAAAAAAAAAAAAAAABAAAAAAAAA+gAAAAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAA" +
            "AAAAAAAAAAAAAABAAAAAACAAAAAgAAAAAAAkZWR0cwAAABxlbHN0AAAAAAAAAAEAAAPoAAAAAAABAAAAAAHQbWRpYQAAACBtZGhk" +
            "AAAAAAAAAAAAAAAAAABAAAAAQABVxAAAAAAALWhkbHIAAAAAAAAAAHZpZGUAAAAAAAAAAAAAAABWaWRlb0hhbmRsZXIAAAABe21p" +
            "bmYAAAAUdm1oZAAAAAEAAAAAAAAAAAAAACRkaW5mAAAAHGRyZWYAAAAAAAAAAQAAAAx1cmwgAAAAAQAAATtzdGJsAAAAt3N0c2QA" +
            "AAAAAAAAAQAAAKdhdmMxAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAACAAIABIAAAASAAAAAAAAAABDExhdmMgbGlieDI2NAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAGP//AAAALWF2Y0MBQsAK/+EAFmdCwAraJbARAAADAAEAAAMABA8SJqABAARozg/IAAAAEHBhc3AAAAAB" +
            "AAAAAQAAABRidHJ0AAAAAAAAE8gAAAAAAAAAGHN0dHMAAAAAAAAAAQAAAAIAACAAAAAAFHN0c3MAAAAAAAAAAQAAAAEAAAAcc3Rz" +
            "YwAAAAAAAAABAAAAAQAAAAEAAAABAAAAHHN0c3oAAAAAAAAAAAAAAAIAAAJvAAAACgAAABhzdGNvAAAAAAAAAAIAAAWKAAAICQAA" +
            "Ak10cmFrAAAAXHRraGQAAAADAAAAAAAAAAAAAAACAAAAAAAAA+gAAAAAAAAAAAAAAAEBAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAA" +
            "AAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAkZWR0cwAAABxlbHN0AAAAAAAAAAEAAAPoAAAEAAABAAAAAAHFbWRpYQAAACBtZGhk" +
            "AAAAAAAAAAAAAAAAAAAfQAAAI0BVxAAAAAAALWhkbHIAAAAAAAAAAHNvdW4AAAAAAAAAAAAAAABTb3VuZEhhbmRsZXIAAAABcG1p" +
            "bmYAAAAQc21oZAAAAAAAAAAAAAAAJGRpbmYAAAAcZHJlZgAAAAAAAAABAAAADHVybCAAAAABAAABNHN0YmwAAAB+c3RzZAAAAAAA" +
            "AAABAAAAbm1wNGEAAAAAAAAAAQAAAAAAAAAAAAEAEAAAAAAfQAAAAAAANmVzZHMAAAAAA4CAgCUAAgAEgICAF0AVAAAAAAC7gAAA" +
            "AP8FgICABRWIVuUABoCAgAECAAAAFGJ0cnQAAAAAAAC7gAAAAP8AAAAgc3R0cwAAAAAAAAACAAAACAAABAAAAAABAAADQAAAAChz" +
            "dHNjAAAAAAAAAAIAAAABAAAAAQAAAAEAAAACAAAABAAAAAEAAAAUc3RzegAAAAAAAAAEAAAACQAAABxzdGNvAAAAAAAAAAMAAAWG" +
            "AAAH+QAACBMAAAAac2dwZAEAAAByb2xsAAAAAgAAAAH//wAAABxzYmdwAAAAAHJvbGwAAAABAAAACQAAAAEAAAA9dWR0YQAAADVt" +
            "ZXRhAAAAAAAAACFoZGxyAAAAAAAAAABtZGlyYXBwbAAAAAAAAAAAAAAAAAhpbHN0AAAACGZyZWUAAAKlbWRhdAEYIAcAAAJTBgX/" +
            "/0/cRem95tlIt5Ys2CDZI+7veDI2NCAtIGNvcmUgMTY0IHIzMTA4IDMxZTE5ZjkgLSBILjI2NC9NUEVHLTQgQVZDIGNvZGVjIC0g" +
            "Q29weWxlZnQgMjAwMy0yMDIzIC0gaHR0cDovL3d3dy52aWRlb2xhbi5vcmcveDI2NC5odG1sIC0gb3B0aW9uczogY2FiYWM9MCBy" +
            "ZWY9MSBkZWJsb2NrPTA6MDowIGFuYWx5c2U9MDowIG1lPWRpYSBzdWJtZT0wIHBzeT0xIHBzeV9yZD0xLjAwOjAuMDAgbWl4ZWRf" +
            "cmVmPTAgbWVfcmFuZ2U9MTYgY2hyb21hX21lPTEgdHJlbGxpcz0wIDh4OGRjdD0wIGNxbT0wIGRlYWR6b25lPTIxLDExIGZhc3Rf" +
            "cHNraXA9MSBjaHJvbWFfcXBfb2Zmc2V0PTAgdGhyZWFkcz0xIGxvb2thaGVhZF90aHJlYWRzPTEgc2xpY2VkX3RocmVhZHM9MCBu" +
            "cj0wIGRlY2ltYXRlPTEgaW50ZXJsYWNlZD0wIGJsdXJheV9jb21wYXQ9MCBjb25zdHJhaW5lZF9pbnRyYT0wIGJmcmFtZXM9MCB3" +
            "ZWlnaHRwPTAga2V5aW50PTI1MCBrZXlpbnRfbWluPTIgc2NlbmVjdXQ9MCBpbnRyYV9yZWZyZXNoPTAgcmM9Y3JmIG1idHJlZT0w" +
            "IGNyZj0yMy4wIHFjb21wPTAuNjAgcXBtaW49MCBxcG1heD02OSBxcHN0ZXA9NCBpcF9yYXRpbz0xLjQwIGFxPTAAgAAAABRliIQ6" +
            "EYoAAjixwABBojgAFZOuvAEYIAcBGCAHARggBwEYIAcAAAAGQZogEqLAARggBwEYIAcBGCAHARggBw=="
        const val VIDEO_ONLY = "AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAAMpbW9vdgAAAGxtdmhkAAAAAAAAAAAAAAAAAAAD6AAAA+gAAQAAAQAA" +
            "AAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAA" +
            "AlR0cmFrAAAAXHRraGQAAAADAAAAAAAAAAAAAAABAAAAAAAAA+gAAAAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAA" +
            "AAAAAAAAAAAAAABAAAAAACAAAAAgAAAAAAAkZWR0cwAAABxlbHN0AAAAAAAAAAEAAAPoAAAAAAABAAAAAAHMbWRpYQAAACBtZGhk" +
            "AAAAAAAAAAAAAAAAAABAAAAAQABVxAAAAAAALWhkbHIAAAAAAAAAAHZpZGUAAAAAAAAAAAAAAABWaWRlb0hhbmRsZXIAAAABd21p" +
            "bmYAAAAUdm1oZAAAAAEAAAAAAAAAAAAAACRkaW5mAAAAHGRyZWYAAAAAAAAAAQAAAAx1cmwgAAAAAQAAATdzdGJsAAAAt3N0c2QA" +
            "AAAAAAAAAQAAAKdhdmMxAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAACAAIABIAAAASAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAGP//AAAALWF2Y0MBQsAK/+EAFmdCwAraJbARAAADAAEAAAMABA8SJqABAARozg/IAAAAEHBhc3AAAAAB" +
            "AAAAAQAAABRidHJ0AAAAAAAAE8gAABPIAAAAGHN0dHMAAAAAAAAAAQAAAAIAACAAAAAAFHN0c3MAAAAAAAAAAQAAAAEAAAAcc3Rz" +
            "YwAAAAAAAAABAAAAAQAAAAIAAAABAAAAHHN0c3oAAAAAAAAAAAAAAAIAAAJvAAAACgAAABRzdGNvAAAAAAAAAAEAAANZAAAAYXVk" +
            "dGEAAABZbWV0YQAAAAAAAAAhaGRscgAAAAAAAAAAbWRpcmFwcGwAAAAAAAAAAAAAAAAsaWxzdAAAACSpdG9vAAAAHGRhdGEAAAAB" +
            "AAAAAExhdmY2MS43LjEwMwAAAAhmcmVlAAACgW1kYXQAAAJTBgX//0/cRem95tlIt5Ys2CDZI+7veDI2NCAtIGNvcmUgMTY0IHIz" +
            "MTA4IDMxZTE5ZjkgLSBILjI2NC9NUEVHLTQgQVZDIGNvZGVjIC0gQ29weWxlZnQgMjAwMy0yMDIzIC0gaHR0cDovL3d3dy52aWRl" +
            "b2xhbi5vcmcveDI2NC5odG1sIC0gb3B0aW9uczogY2FiYWM9MCByZWY9MSBkZWJsb2NrPTA6MDowIGFuYWx5c2U9MDowIG1lPWRp" +
            "YSBzdWJtZT0wIHBzeT0xIHBzeV9yZD0xLjAwOjAuMDAgbWl4ZWRfcmVmPTAgbWVfcmFuZ2U9MTYgY2hyb21hX21lPTEgdHJlbGxp" +
            "cz0wIDh4OGRjdD0wIGNxbT0wIGRlYWR6b25lPTIxLDExIGZhc3RfcHNraXA9MSBjaHJvbWFfcXBfb2Zmc2V0PTAgdGhyZWFkcz0x" +
            "IGxvb2thaGVhZF90aHJlYWRzPTEgc2xpY2VkX3RocmVhZHM9MCBucj0wIGRlY2ltYXRlPTEgaW50ZXJsYWNlZD0wIGJsdXJheV9j" +
            "b21wYXQ9MCBjb25zdHJhaW5lZF9pbnRyYT0wIGJmcmFtZXM9MCB3ZWlnaHRwPTAga2V5aW50PTI1MCBrZXlpbnRfbWluPTIgc2Nl" +
            "bmVjdXQ9MCBpbnRyYV9yZWZyZXNoPTAgcmM9Y3JmIG1idHJlZT0wIGNyZj0yMy4wIHFjb21wPTAuNjAgcXBtaW49MCBxcG1heD02" +
            "OSBxcHN0ZXA9NCBpcF9yYXRpbz0xLjQwIGFxPTAAgAAAABRliIQ6EYoAAjixwABBojgAFZOuvAAAAAZBmiASosA="
    }
}
