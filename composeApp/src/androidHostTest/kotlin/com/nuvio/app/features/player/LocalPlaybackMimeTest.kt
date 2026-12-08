package com.nuvio.app.features.player

import android.app.Application
import androidx.media3.common.MimeTypes
import java.io.File
import java.util.concurrent.Executors
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LocalPlaybackMimeTest {
    @Test fun actualLocalMkvWinsOverOriginalAdaptiveHintsAndWrongExtension() {
        val file = File.createTempFile("local-container-", ".mp4")
        val executor = Executors.newSingleThreadExecutor()
        try {
            file.writeBytes(byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte()) + ByteArray(60))
            val url = file.toURI().toString()
            val item = executor.submit<androidx.media3.common.MediaItem> {
                playbackMediaItemFromUrl(url, mapOf("Content-Type" to "application/vnd.apple.mpegurl"), "hls")
            }.get()
            assertEquals(MimeTypes.VIDEO_MATROSKA, item.localConfiguration?.mimeType)
            assertEquals(MimeTypes.VIDEO_MATROSKA, playbackMediaItemFromUrl(url, streamType = "dash").localConfiguration?.mimeType)
        } finally { file.delete(); executor.shutdownNow() }
    }
}
