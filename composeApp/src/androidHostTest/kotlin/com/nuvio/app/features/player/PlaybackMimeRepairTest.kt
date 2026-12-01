package com.nuvio.app.features.player

import android.app.Application
import androidx.media3.common.MimeTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlaybackMimeRepairTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun localSniffRunsOffThreadAndCachesMislabelledContainer(): Unit = runBlocking {
        val file = temporary.newFile("mislabelled.mp4")
        file.writeBytes(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) + ByteArray(400))
        val url = file.toURI().toString()
        // UI-thread MediaItem construction uses cheap metadata, never opens providers.
        assertEquals(MimeTypes.VIDEO_MP4, playbackMediaItemFromUrl(url).localConfiguration?.mimeType)
        val warmed = withContext(Dispatchers.IO) { playbackMediaItemFromUrl(url) }
        assertEquals(MimeTypes.VIDEO_MATROSKA, warmed.localConfiguration?.mimeType)
        assertEquals(MimeTypes.VIDEO_MATROSKA, playbackMediaItemFromUrl(url).localConfiguration?.mimeType)
    }

    @Test fun extensionStreamTypeRemainsAuthoritative() {
        assertEquals(MimeTypes.APPLICATION_M3U8, playbackMediaItemFromUrl("https://cdn.example/play?token=opaque", streamType = "hls").localConfiguration?.mimeType)
        assertEquals(MimeTypes.APPLICATION_MPD, playbackMediaItemFromUrl("https://cdn.example/play", streamType = "dash").localConfiguration?.mimeType)
    }
}
