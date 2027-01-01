package com.nuvio.app.features.downloads

import android.app.Application
import com.nuvio.app.features.streams.StreamSubtitle
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.player.skip.SkipInterval
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withTimeout
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DownloadSubtitleCooldown372Test {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun duplicateBodiesKeepDistinctTimingAndLanguage():Unit=runBlocking {
        val item=DownloadItem(id="tracks",contentType="movie",parentMetaId="fixture",parentMetaType="movie",
            videoId="fixture",title="Fixture",streamTitle="Local",providerName="Fixture",
            sourceUrl="https://fixture.invalid/video",fileName="video.mkv",status=DownloadStatus.Completed,
            createdAtEpochMs=1,updatedAtEpochMs=1,
            recoveryFilters=BatchDownloadFilters(subtitleLanguages=setOf("all")),
            sourceSubtitles=listOf("en","en","hi","en").mapIndexed {i,language->
                StreamSubtitle("https://fixture.invalid/$i.srt",language,delayMs=if(i==3) 400 else 0)
            })
        val uri=File(temporary.root,item.fileName).toURI().toString()
        DownloadSubtitles.prepare(item,uri) {"1\n00:00:01,000 --> 00:00:03,000\nHello\n\n"}
        val tracks=DownloadSubtitles.localSubtitles(uri)
        assertEquals(3,tracks.size)
        assertEquals(1,tracks.count {it.language=="hi"})
        assertEquals(1,tracks.count {it.delayMs==400})
    }

    @Test fun failingSubtitleDoesNotFetchAgainOnImmediateWorkerRestart(): Unit = runBlocking {
        com.nuvio.app.features.player.SubtitleFileCache.initialize(RuntimeEnvironment.getApplication())
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("<html>invalid subtitle</html>"))
            val item = DownloadItem(
                id = "subtitle-372", contentType = "movie", parentMetaId = "fixture", parentMetaType = "movie",
                videoId = "fixture", title = "Fixture", streamTitle = "Fixture source", providerName = "Fixture",
                sourceUrl = server.url("/video").toString(), fileName = "fixture.mkv", status = DownloadStatus.Downloading,
                createdAtEpochMs = 1, updatedAtEpochMs = 1,
                sourceSubtitles = listOf(StreamSubtitle(server.url("/subtitle.srt").toString(), "en")),
            )
            val uri = File(temporary.root, item.fileName).toURI().toString()
            DownloadSubtitles.prepare(item, uri, ::readOfflineTrack)
            assertEquals(1, server.requestCount)
            val manifest = DownloadSubtitleStorage(uri).read("manifest.json").orEmpty()
            assertTrue(manifest.contains("failedAtMs"))
            assertTrue(DownloadSubtitles.localSubtitles(uri).isEmpty())
            repeat(5) { DownloadSubtitles.prepare(item, uri, ::readOfflineTrack) }
            assertEquals(1, server.requestCount)
            // A changed discovery fingerprint bypasses the discovery cooldown, but
            // previously failed URLs remain individually cooled down.
            server.enqueue(MockResponse().setBody("1\n00:00:01,000 --> 00:00:02,000\nHello\n"))
            val refreshed = item.copy(sourceSubtitles = item.sourceSubtitles +
                StreamSubtitle(server.url("/new.srt").toString(), "en"))
            DownloadSubtitles.prepare(refreshed, uri, ::readOfflineTrack)
            assertEquals(2, server.requestCount)
            assertEquals(1, DownloadSubtitles.localSubtitles(uri).size)
        }
    }

    @Test fun refreshedSourcesMustHonorSavedLanguageQualityAndProvider() {
        val renewed = StreamItem(name = "Fixture 1080p Hindi", sourceName = "Host", addonId = "fixture",
            addonName = "Fixture", url = "https://example.invalid/renewed.mp4")
        val original = DownloadItem(
            id = "filters", contentType = "series", videoId = "show:1:1", parentMetaId = "show", parentMetaType = "series",
            title = "Fixture", seasonNumber = 1, episodeNumber = 1, providerName = "Fixture", streamTitle = renewed.streamLabel,
            sourceUrl = "https://example.invalid/old.mp4", fileName = "show.mp4",
            status = DownloadStatus.Downloading, createdAtEpochMs = 1L, updatedAtEpochMs = 1L,
            downloadedBytes = 123L, sourceRefreshPreference = BatchSourcePreference.from(renewed),
            recoveryFilters = BatchDownloadFilters(quality = "1080p", languageCode = "hi", sourceKey = renewed.batchFilterSourceKey()),
        )
        val unsuitable = listOf(renewed.copy(url = original.sourceUrl), renewed.copy(name = "Fixture 720p Hindi"),
            renewed.copy(name = "Fixture 1080p Japanese"), renewed.copy(addonId = "unselected"))
        assertNull(recoveryDownloadSource(original, unsuitable, 2L))
        val chosen = assertNotNull(recoveryDownloadSource(original, unsuitable + renewed, 3L))
        assertEquals(renewed.url, chosen.sourceUrl)
        assertEquals(123L, chosen.downloadedBytes)
        assertEquals(original.videoId, chosen.videoId)
    }

    @Test fun tenHttpEpisodesFinalizeWithOneExpiredLinkAndAMissingSubtitle(): Unit = runBatch(10)
    @Test fun twentyHttpEpisodes() = runBatch(20)
    @Test fun thirtyHttpEpisodes() = runBatch(30)

    private fun runBatch(count: Int): Unit = runBlocking {
        val clip = android.util.Base64.decode(DownloadPipeline372Test.MOVIE, 0)
        val app = RuntimeEnvironment.getApplication()
        val db = temporary.newFolder()
        val queue = DownloadQueuePolicy(2, 2, 1, true)
        val searches = AtomicInteger()
        MockWebServer().use { server ->
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    return when {
                        path == "/old/3" -> MockResponse().setResponseCode(403)
                        path == "/subs/7.srt" -> MockResponse().setResponseCode(404)
                        path.startsWith("/subs/") -> MockResponse().setBody("1\n00:00:00,050 --> 00:00:00,800\nHello\n")
                        path.startsWith("/old/") || path == "/renewed/3" ->
                            MockResponse().setHeader("Content-Type", "video/mp4").setBody(okio.Buffer().write(clip))
                        else -> MockResponse().setResponseCode(400)
                    }
                }
            }
            fun source(episode: Int, renewed: Boolean) = StreamItem(name = "Fixture", sourceName = "Host",
                addonName = "Host", addonId = "fixture", url = server.url(if (renewed) "/renewed/$episode" else "/old/$episode").toString(),
                externalSubtitles = listOf(StreamSubtitle(server.url("/subs/$episode.srt").toString(), "en")))
            val batch = (1..count).map { episode ->
                val id = "offline-372-$episode"
                val marker = SkipInterval(0.1, 0.6, "op", "chapters", 1000L)
                DownloadItem(
                    id = id, contentType = "series", videoId = id, parentMetaId = "series", parentMetaType = "series",
                    title = "Fixture", seasonNumber = 1, episodeNumber = episode, providerName = "Host",
                    streamTitle = "Fixture", sourceUrl = server.url("/old/$episode").toString(), fileName = "$id.mp4",
                    status = DownloadStatus.Queued, createdAtEpochMs = episode.toLong(), updatedAtEpochMs = 1,
                    sourceSubtitles = source(episode, false).externalSubtitles,
                    sourceRefreshPreference = BatchSourcePreference.from(source(episode, false)),
                    offlineSkip = OfflineSkipMetadata(id, "series", 1, episode, "$id.mp4", 1000L, listOf(marker)),
                    downloadBatchId = "http-fixture",
                )
            }
            AndroidDownloadStore(db, { it }, { it }).use { store ->
                store.importQueue(batch, 1, null)
                val scheduler = AndroidDownloadScheduler(app, transferStore = store, networkAllowed = { true },
                    queuePolicy = { queue }, recoverSource = { old ->
                        searches.incrementAndGet()
                        recoveryDownloadSource(old, listOf(source(requireNotNull(old.episodeNumber), true)), System.currentTimeMillis())
                    })
                withTimeout(60_000) {
                    repeat(count / 2) {
                        val next = queue.itemsToStart(store.transfers.value.values.map { it.item })
                        assertEquals(2, next.size)
                        next.map { task ->
                            val row = assertNotNull(store.claimQueued(assertNotNull(store.get(task.fileName))))
                            async { scheduler.executeUntilSettled(row) { } }
                        }.awaitAll()
                    }
                }
            }
            // Recreate the background asset owner from the durable completion rows.
            AndroidDownloadStore(db, { it }, { it }).use { store ->
                val assets = AndroidDownloadScheduler(app, transferStore = store).assets
                val rows = store.transfers.value.values.toList()
                assertTrue(rows.all { it.hasPendingAssets })
                withTimeout(30_000) {
                    rows.map { row -> async { assets.process(row.item.fileName, row.generation) } }.awaitAll()
                }
                assertTrue(store.transfers.value.values.none { it.hasPendingAssets })
            }
        }
        // Reopen after shutting down HTTP. Only stored files may satisfy these assertions.
        assertEquals(1, searches.get())
        AndroidDownloadStore(db, { it }, { it }).use { store ->
            val rows = store.transfers.value.values
            assertEquals(count, rows.size)
            assertEquals(count.toLong(), rows.sumOf { it.workerStarts })
            assertEquals(count + 1L, rows.sumOf { it.transferAttempts })
            for (row in rows) {
                val task = row.item
                assertEquals(DownloadStatus.Completed, task.status, task.errorMessage)
                val uri = assertNotNull(task.localFileUri)
                assertContentEquals(clip, File(URI(uri)).readBytes())
                assertNotNull(task.verifiedMedia?.videoMime)
                assertNotNull(task.verifiedMedia?.audioMime)
                assertEquals(if (task.episodeNumber == 7) 0 else 1, DownloadSubtitles.localSubtitles(uri).size)
                val restored = task.copy(offlineSkip = null).restoreOfflineSkipCompanion()
                assertEquals("op", assertNotNull(restored.offlineSkip).forPlayback(restored, 1000L).single().type)
            }
        }
    }

    @Test fun offlineSubtitleHttpFailureRetainsTheProviderStatus(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403))
            val error = assertFailsWith<OfflineSubtitleFailure> {
                readOfflineTrack(StreamSubtitle(server.url("/denied.srt").toString(), "en"))
            }
            assertEquals("http", error.category)
            assertEquals(403, error.status)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun offlineSubtitleArchivesAreDecodedWithoutGuessingEpisodes() {
        val cues = "1\n00:00:01,000 --> 00:00:02,000\nHello\n"
        val gzip = ByteArrayOutputStream()
        GZIPOutputStream(gzip).use { it.write(cues.toByteArray()) }
        assertEquals(cues, decodeOfflineTrack(gzip.toByteArray().inputStream()))
        fun archive(entries: Int) = ByteArrayOutputStream().also { buffer ->
            ZipOutputStream(buffer).use { out ->
                repeat(entries) {
                    out.putNextEntry(ZipEntry("episode-$it.srt"))
                    out.write(cues.toByteArray())
                    out.closeEntry()
                }
            }
        }.toByteArray().inputStream()
        assertEquals(cues, decodeOfflineTrack(archive(1)))
        val error = assertFailsWith<OfflineSubtitleFailure> { decodeOfflineTrack(archive(2)) }
        assertEquals("multi-track-archive", error.category)
    }

    @Test fun offlineMarkersSurviveRestartAndRequireSameEpisodeAndDuration() {
        val uri = temporary.newFile("sample.mp4").toURI().toString()
        val segments = listOf("recap", "intro", "op", "ed", "outro", "movie-credits", "post-credits")
            .mapIndexed { index, type -> SkipInterval(index * 7.0, index * 7.0 + 4.0, type, "fixture", 60_000L) }
        val metadata = OfflineSkipMetadata("episode-1", "series", 1, 1, "sample.mp4", 60_000L, segments)
        val item = DownloadItem(
            id = "markers-372", contentType = "series", parentMetaId = "series", parentMetaType = "series",
            videoId = "episode-1", seasonNumber = 1, episodeNumber = 1, title = "Fixture",
            streamTitle = "Fixture source", providerName = "Fixture", sourceUrl = "https://example.invalid/video",
            fileName = "sample.mp4", status = DownloadStatus.Completed, localFileUri = uri,
            createdAtEpochMs = 1, updatedAtEpochMs = 2, offlineSkip = metadata,
        )
        item.saveOfflineSkipCompanion()
        val reloaded = item.copy(offlineSkip = null).restoreOfflineSkipCompanion()
        val saved = requireNotNull(reloaded.offlineSkip)
        assertEquals(segments, saved.forPlayback(reloaded, 60_000L))
        assertTrue(saved.forPlayback(reloaded, 80_000L).isEmpty())
        assertNull(reloaded.copy(offlineSkip = null, episodeNumber = 2).restoreOfflineSkipCompanion().offlineSkip)
    }
}
