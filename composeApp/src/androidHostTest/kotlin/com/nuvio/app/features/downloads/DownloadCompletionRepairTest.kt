package com.nuvio.app.features.downloads

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class DownloadCompletionRepairTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun shorterReplacementCannotOverwriteKnownCompleteLength(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("half"))
            val item = downloadItem(server.url("/video").toString()).copy(totalBytes = 1000L)
            assertFailsWith<IOException> {
                transferAndroidDownload(item, temporary.newFolder(), null, { _, _ -> }, { _, _ -> })
            }
        }
    }
    @Test fun unknownLengthEofCannotCertifyTheWholeMovie(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("only half").removeHeader("Content-Length")
                .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END))
            assertFailsWith<IOException> {
                transferAndroidDownload(downloadItem(server.url("/video").toString()), temporary.newFolder(), null, { _, _ -> }, { _, _ -> })
            }
        }
    }
    @Test fun completeChunkFramingCertifiesAnUnknownLengthResponse(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setChunkedBody("whole framed response", 3))
            val result = transferAndroidDownload(downloadItem(server.url("/video").toString()), temporary.newFolder(), null, { _, _ -> }, { _, _ -> })
            assertEquals("whole framed response", result.readText())
        }
    }
    @Test fun truncatedChunkFramingCannotCertifyCompletion(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setChunkedBody("incomplete framed response".repeat(100), 32)
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
            assertFailsWith<IOException> {
                transferAndroidDownload(downloadItem(server.url("/video").toString()), temporary.newFolder(), null, { _, _ -> }, { _, _ -> })
            }
        }
    }
    @Test fun successfulWebErrorPagesCannotBecomeCompletedVideos(): Unit = runBlocking {
        for (mime in listOf("text/html", "application/json")) MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", mime).setBody("not a movie"))
            assertFailsWith<IOException> {
                transferAndroidDownload(downloadItem(server.url("/video").toString()), temporary.newFolder(), null, { _, _ -> }, { _, _ -> })
            }
        }
    }
    @Test fun endedPlaylistWithMissingMediaCannotBeCompleted(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("#EXTM3U\n#EXTINF:10,\n#EXT-X-GAP\nmissing.ts\n#EXT-X-ENDLIST\n"))
            assertFailsWith<IOException> {
                transferAndroidDownload(downloadItem(server.url("/video.m3u8").toString()), temporary.newFolder(), null, { _, _ -> }, { _, _ -> })
            }
        }
    }

    @Test fun chunkedDisguisedHlsStillUsesSegmentValidation(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "text/plain")
                .setChunkedBody("#EXTM3U\n#EXTINF:1,\nseg.ts\n#EXT-X-ENDLIST\n", 8))
            server.enqueue(MockResponse().setBody("segment"))
            val result = transferAndroidDownload(downloadItem(server.url("/opaque").toString()), temporary.newFolder(), null, { _, _ -> }, { _, _ -> })
            assertEquals("segment", result.readText())
        }
    }

}
