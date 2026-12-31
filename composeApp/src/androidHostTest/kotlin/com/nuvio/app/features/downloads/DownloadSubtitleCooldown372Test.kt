package com.nuvio.app.features.downloads

import android.app.Application
import com.nuvio.app.features.streams.StreamSubtitle
import com.nuvio.app.features.player.skip.SkipInterval
import java.io.ByteArrayOutputStream
import java.io.File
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
