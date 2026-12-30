package com.nuvio.app.features.downloads

import android.app.Application
import com.nuvio.app.features.streams.StreamSubtitle
import java.io.File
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
            DownloadSubtitles.prepare(item, uri)
            assertEquals(1, server.requestCount)
            val manifest = DownloadSubtitleStorage(uri).read("manifest.json").orEmpty()
            assertTrue(manifest.contains("failedAtMs"))
            assertTrue(DownloadSubtitles.localSubtitles(uri).isEmpty())
            repeat(5) { DownloadSubtitles.prepare(item, uri) }
            assertEquals(1, server.requestCount)
            // A changed discovery fingerprint bypasses the discovery cooldown, but
            // previously failed URLs remain individually cooled down.
            server.enqueue(MockResponse().setBody("1\n00:00:01,000 --> 00:00:02,000\nHello\n"))
            val refreshed = item.copy(sourceSubtitles = item.sourceSubtitles +
                StreamSubtitle(server.url("/new.srt").toString(), "en"))
            DownloadSubtitles.prepare(refreshed, uri)
            assertEquals(2, server.requestCount)
            assertEquals(1, DownloadSubtitles.localSubtitles(uri).size)
        }
    }
}
