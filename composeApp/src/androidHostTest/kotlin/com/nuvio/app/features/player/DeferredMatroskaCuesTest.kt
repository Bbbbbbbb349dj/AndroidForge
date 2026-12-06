@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.app.Application
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Actual bundled extractor + HTTP transport. Sample readiness is NOT a rendered first-frame metric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DeferredMatroskaCuesTest {
    private class Output : ExtractorOutput {
        @Volatile var map: SeekMap? = null
        val indexed = CountDownLatch(1)
        var firstVideoUs: Long? = null
        override fun endTracks() = Unit
        override fun seekMap(seekMap: SeekMap) {
            map = seekMap
            if (seekMap.isSeekable) indexed.countDown()
        }
        override fun track(id: Int, type: Int): TrackOutput = object : TrackOutput by DiscardingTrackOutput() {
            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                if (type == C.TRACK_TYPE_VIDEO && firstVideoUs == null) firstVideoUs = timeUs
            }
        }
    }

    private class Reader(private val factory: DataSource.Factory, private val uri: Uri) : AutoCloseable {
        var source = factory.createDataSource()
        lateinit var input: DefaultExtractorInput
        fun open(position: Long = 0L) {
            source.close()
            source = factory.createDataSource()
            val remaining = source.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
            input = DefaultExtractorInput(source, position, if (remaining < 0L) C.LENGTH_UNSET.toLong() else position + remaining)
        }
        fun sample(extractor: Extractor, output: Output) {
            val requested = PositionHolder()
            var calls = 0
            while (output.firstVideoUs == null) {
                assertTrue(++calls < 50_000, "Extractor must make bounded progress")
                when (extractor.read(input, requested)) {
                    Extractor.RESULT_SEEK -> open(requested.position)
                    Extractor.RESULT_END_OF_INPUT -> error("No video sample")
                }
            }
        }
        override fun close() = source.close()
    }

    @Test fun delayedTailDoesNotBlockSamplesAndTheRealCueMapStillSeeks() {
        val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, "qa/media_fixture_server.py").isFile }
        val fixtureRoot = File(root, ".cache/playback-fixtures")
        if (!File(fixtureRoot, "large-tail-cues.mkv").isFile) {
            val generator = ProcessBuilder("python3", "qa/generate_playback_fixtures.py")
                .directory(root).inheritIO().start()
            assertTrue(generator.waitFor(120, TimeUnit.SECONDS), "Fixture generation timeout")
            assertEquals(0, generator.exitValue(), "Fixture generation requires real FFmpeg")
        }
        val server = ProcessBuilder("python3", "qa/media_fixture_server.py", "--port", "0")
            .directory(root).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
        val port = requireNotNull(server.inputStream.bufferedReader().readLine()).substringAfterLast(':').trim().toInt()
        val serverUrl = "http://127.0.0.1:$port"
        assertTrue(File(fixtureRoot, "large-tail-cues.mkv").length() > 4_294_967_296L)
        val uri = Uri.parse("$serverUrl/media/large-tail-cues.mkv?tail_delay_ms=17000")
        val factory = PlayerPlaybackNetworking.createHttpDataSourceFactory()
        val baseline = MatroskaExtractor()
        val baselineOutput = Output()
        var baselineMs: Long
        Reader(factory, uri).use { reader ->
            val start = System.nanoTime()
            reader.open()
            assertTrue(baseline.sniff(reader.input))
            reader.input.resetPeekPosition()
            baseline.init(baselineOutput)
            reader.sample(baseline, baselineOutput)
            baselineMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        }
        baseline.release()
        assertTrue(baselineMs >= 17_000L, "Baseline must actually hit the delayed Cues request")
        val gate = MatroskaIndexGate()
        try {
            Reader(factory, uri).use { reader ->
                val start = System.nanoTime()
                reader.open()
                val extractor = DeferredMatroskaExtractor({ flags -> MatroskaExtractor(flags) }, uri,
                    reader.source.responseHeaders, { calls -> PlayerPlaybackNetworking.createHttpDataSourceFactory(callScope = calls) }, gate)
                try {
                    val output = Output()
                    assertTrue(extractor.sniff(reader.input))
                    reader.input.resetPeekPosition()
                    extractor.init(output)
                    reader.sample(extractor, output)
                    val updatedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                    assertTrue(updatedMs < 5_000L, "Samples must not wait on the seventeen-second tail")
                    assertEquals(baselineOutput.firstVideoUs, output.firstVideoUs)
                    assertFalse(requireNotNull(output.map).isSeekable, "Do not advertise the fork's estimated map as Cues")
                    gate.playbackEstablished() // Explicit fixture driver; app uses actual renderer/audio callbacks.
                    assertTrue(output.indexed.await(30, TimeUnit.SECONDS), "Real tail Cues must publish a seekable map")
                    val point = requireNotNull(output.map).getSeekPoints(1_000_000L).first
                    val expected = requireNotNull(baselineOutput.map).getSeekPoints(1_000_000L).first
                    assertEquals(expected.position, point.position)
                    assertEquals(expected.timeUs, point.timeUs)
                    reader.open(point.position)
                    extractor.seek(point.position, point.timeUs)
                    output.firstVideoUs = null
                    reader.sample(extractor, output)
                    assertTrue(requireNotNull(output.firstVideoUs) >= point.timeUs)
                    println("MKV extractor fixture: baselineSamplesMs=$baselineMs deferredSamplesMs=$updatedMs window=open-through-first-sample cuePosition=${point.position}; NOT first-frame timing")
                } finally { extractor.release() }
            }
        } finally { gate.close() }
        } finally {
            server.destroy()
            if (!server.waitFor(5, TimeUnit.SECONDS)) server.destroyForcibly()
        }
    }
}
