package com.nuvio.app.features.downloads

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
            server.enqueue(MockResponse().setChunkedBody("only half", 3))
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
}
