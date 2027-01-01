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
import kotlin.test.assertTrue
import kotlin.test.assertFalse

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LocalPlaybackMimeTest {
    @Test fun downloadsProviderAndRawPathsUseTheSameLocalPipeline() {
        for (url in listOf("content://com.android.providers.downloads.documents/document/msf%3A1",
            "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fvideo.mkv",
            "file:///storage/emulated/0/Download/video.mkv", "/storage/emulated/0/Download/video.mkv")) {
            assertTrue(androidx.media3.common.MediaItem.fromUri(url).isLocalFileSource())
        }
        assertFalse(androidx.media3.common.MediaItem.fromUri("https://fixture.invalid/video.mkv").isLocalFileSource())
    }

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

    @Test fun shippedContainersReachMedia3ExtractorsAndKeepTheirBytes() {
        for ((resource,mime) in listOf("video_srt.mkv" to MimeTypes.VIDEO_MATROSKA,
            "video_tx3g.mp4" to MimeTypes.VIDEO_MP4)) {
            val bytes=requireNotNull(javaClass.getResourceAsStream("/autosync/"+resource)).use {it.readBytes()}
            val video=File.createTempFile("offline-test-", ".bin")
            val executor=Executors.newSingleThreadExecutor()
            try {
                video.writeBytes(bytes)
                val item=executor.submit<androidx.media3.common.MediaItem> {
                    playbackMediaItemFromUrl(video.toURI().toString(),streamType="hls")
                }.get()
                assertEquals(mime,item.localConfiguration?.mimeType)
                val context=org.robolectric.RuntimeEnvironment.getApplication()
                val source=androidx.media3.datasource.DefaultDataSource.Factory(context).createDataSource()
                val spec=androidx.media3.datasource.DataSpec(android.net.Uri.fromFile(video))
                val extractor=if(resource.endsWith("mkv")) androidx.media3.extractor.mkv.MatroskaExtractor()
                    else androidx.media3.extractor.mp4.Mp4Extractor()
                try {
                    val length=source.open(spec)
                    val input=androidx.media3.extractor.DefaultExtractorInput(source,0L,length)
                    assertTrue(extractor.sniff(input))
                } finally {extractor.release();source.close()}
                assertTrue(video.readBytes().contentEquals(bytes))
            } finally {video.delete();executor.shutdownNow()}
        }
    }
}
