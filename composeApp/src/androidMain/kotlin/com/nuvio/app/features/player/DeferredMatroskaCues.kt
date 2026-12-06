@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.extractor.ChunkIndex
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import com.nuvio.app.core.logging.InAppLogger
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

/** Index IO starts after an actual frame/audio-playing callback, never on a timer. */
internal class MatroskaIndexGate : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor { work -> Thread(work, "mkv-cues").apply { isDaemon = true } }
    private val pending = mutableListOf<() -> Unit>()
    private val jobs = mutableListOf<Future<*>>()
    private val cancellations = mutableListOf<() -> Unit>()
    private var playing = false
    private var closed = false
    private var accepting = true

    @Synchronized fun register(cancel: () -> Unit = {}, work: () -> Unit) {
        if (closed || !accepting) { cancel(); return }
        cancellations.add(cancel)
        if (playing) jobs.add(executor.submit(Runnable(work))) else pending.add(work)
    }

    @Synchronized fun playbackEstablished() {
        if (closed || !accepting || playing) return
        playing = true
        pending.forEach { jobs.add(executor.submit(Runnable(it))) }
        pending.clear()
    }

    @Synchronized fun cancelActive() {
        accepting = false
        pending.clear()
        // Interrupting a Future alone does not reliably unblock socket IO. Cancel the
        // actual index-only OkHttp calls before joining/shutting down their executor.
        cancellations.forEach { it() }
        cancellations.clear()
        jobs.forEach { it.cancel(true) }
        jobs.clear()
    }

    @Synchronized fun resume() {
        if (!closed) { accepting = true; playing = false }
    }

    @Synchronized override fun close() {
        closed = true
        cancelActive()
        executor.shutdownNow()
    }
}

/**
 * Only defers a known, strongly versioned tail Cues request with Info+Tracks before the first
 * Cluster. The ordinary extractor builds the real index in the background; no guessed byte/time
 * map, manual Cues rewriting, or altered media samples. Until that map arrives seeking is honestly
 * unavailable; publishing it refreshes ProgressiveMediaPeriod's timeline, including after prepare.
 */
internal class DeferredMatroskaExtractor(
    private val create: (Int) -> Extractor,
    private val uri: Uri,
    private val responseHeaders: Map<String, List<String>>,
    private val indexSource: (PlaybackCallScope) -> DataSource.Factory,
    private val gate: MatroskaIndexGate,
    private val requestUri: Uri = uri,
    private val resolvedUri: Uri = uri,
) : Extractor {
    private var delegate = create(0)
    private var plan: MatroskaStartupPlan? = null
    private var length = C.LENGTH_UNSET.toLong()
    private var output: ExtractorOutput? = null
    private val released = AtomicBoolean(false)
    private val indexCalls = PlaybackCallScope(com.nuvio.app.core.network.MediaPriority.INITIALIZATION)
    private val indexCancelled = AtomicBoolean(false)
    private val indexReady = AtomicBoolean(false)
    private var indexRequested = false
    private var hasRead = false
    private val etag = responseHeaders.entries.firstOrNull { it.key.equals("ETag", true) }
        ?.value?.firstOrNull()?.takeIf { it.startsWith('"') && it.endsWith('"') }

    override fun sniff(input: ExtractorInput): Boolean {
        if (!delegate.sniff(input)) return false
        input.resetPeekPosition()
        // No validator, unknown length, local/non-HTTP, or unusual layout: preserve original path.
        if (etag == null || uri.scheme !in setOf("http", "https") || input.length <= HEAD_BYTES) return true
        val head = try { readMatroskaStartupHead { bytes, offset, size -> input.peekFully(bytes, offset, size) } }
        catch (truncated: EOFException) { null }
        finally { input.resetPeekPosition() }
        val candidate = head?.let { MatroskaStartupPlan.inspect(it, input.length) } ?: return true
        delegate.release()
        delegate = create(MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES)
        plan = candidate
        length = input.length
        return true
    }

    override fun init(output: ExtractorOutput) {
        this.output = output
        delegate.init(object : ExtractorOutput by output {
            override fun seekMap(seekMap: SeekMap) {
                val layout = plan
                if (layout == null) output.seekMap(seekMap)
                else {
                    // The bundled fork's estimated map is not an accurate replacement for Cues.
                    if (!indexReady.get()) output.seekMap(SeekMap.Unseekable(seekMap.durationUs, layout.firstCluster))
                    if (!indexRequested) {
                        indexRequested = true
                        gate.register(cancel = { indexCancelled.set(true); indexCalls.close() }) { loadIndex() }
                    }
                }
            }
        })
    }

    private fun loadIndex() {
        val extractor = MatroskaExtractor(DefaultSubtitleParserFactory(), 0)
        val source = indexSource(indexCalls).createDataSource()
        var remaining = MAX_INDEX_BYTES
        var resultMap: ChunkIndex? = null
        try {
            extractor.init(object : ExtractorOutput {
                override fun track(id: Int, type: Int): TrackOutput = DiscardingTrackOutput()
                override fun endTracks() = Unit
                override fun seekMap(seekMap: SeekMap) { if (seekMap is ChunkIndex) resultMap = seekMap }
            })
            var position = 0L
            val seek = PositionHolder()
            for (request in 0 until MAX_REQUESTS) {
                checkActive()
                val requested = minOf(remaining, length - position)
                if (position < 0L || requested <= 0L) throw IOException("Invalid Matroska index request")
                val spec = DataSpec.Builder().setUri(requestUri).setPosition(position).setLength(requested)
                    .setHttpRequestHeaders(mapOf("If-Match" to requireNotNull(etag))).build()
                source.open(spec)
                val actualEtag = source.responseHeaders.entries.firstOrNull { it.key.equals("ETag", true) }?.value?.firstOrNull()
                if (actualEtag != etag || source.uri != resolvedUri) throw IOException("Matroska resource identity changed")
                val reader = DataReader { buffer, offset, size ->
                    checkActive()
                    if (remaining <= 0L) throw IOException("Matroska index exceeds inspection budget")
                    source.read(buffer, offset, minOf(size.toLong(), remaining).toInt()).also {
                        if (it > 0) remaining -= it
                    }
                }
                val input = DefaultExtractorInput(reader, position, length)
                var result = Extractor.RESULT_CONTINUE
                while (result == Extractor.RESULT_CONTINUE && resultMap == null) {
                    checkActive()
                    result = extractor.read(input, seek)
                }
                source.close()
                val map = resultMap
                if (map != null) {
                    if (map.offsets.isEmpty() || map.offsets.any { it < 0L || it >= length } ||
                        !monotonicTimes(map.timesUs)) {
                        throw IOException("Invalid Matroska Cues map")
                    }
                    synchronized(this) {
                        if (!released.get() && !indexCancelled.get()) {
                            indexReady.set(true)
                            output?.seekMap(map)
                        }
                    }
                    return
                }
                if (result != Extractor.RESULT_SEEK) break
                position = seek.position
            }
            throw IOException("No bounded Matroska Cues index")
        } catch (error: IOException) {
            // Do not expose URL/headers/exception messages, and never turn index failure into a
            // decoder retry. Original startup without deferral would have waited on this same IO.
            if (!released.get()) InAppLogger.warn("Player/MatroskaIndex", "Deferred index unavailable type=${error.javaClass.simpleName}")
        } finally {
            runCatching { source.close() }
            indexCalls.close()
            extractor.release()
        }
    }

    private fun monotonicTimes(times: LongArray): Boolean {
        for (i in times.indices) if (times[i] < 0L || (i > 0 && times[i] < times[i - 1])) return false
        return true
    }

    private fun checkActive() {
        if (released.get() || indexCancelled.get() || Thread.currentThread().isInterrupted) throw InterruptedIOException("Matroska index cancelled")
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        hasRead = true
        return delegate.read(input, seekPosition)
    }
    override fun seek(position: Long, timeUs: Long) {
        if (!hasRead && timeUs > 0L && plan != null) {
            // Resume is not a zero-position startup: obtain the ordinary index before seeking.
            delegate.release()
            delegate = create(0)
            plan = null
            delegate.init(requireNotNull(output))
        }
        delegate.seek(position, timeUs)
    }
    @Synchronized override fun release() {
        released.set(true)
        indexCancelled.set(true)
        indexCalls.close()
        output = null
        delegate.release()
    }
    // This wrapper is itself the replacement unit, so renderer-specific factories can replace both
    // delegates together without silently dropping ASS handling from just the sequential delegate.
    override fun getUnderlyingImplementation(): Extractor = this

    companion object {
        private const val HEAD_BYTES = 64 * 1024
        private const val MAX_INDEX_BYTES = 16L * 1024 * 1024
        private const val MAX_REQUESTS = 8
    }
}

internal fun ExtractorsFactory.withDeferredMatroskaCues(
    indexSource: (PlaybackCallScope) -> DataSource.Factory,
    gate: MatroskaIndexGate?,
    requestUri: Uri? = null,
    identity: PlaybackResourceIdentity? = null,
): ExtractorsFactory {
    if (gate == null) return this
    val base = this
    return object : ExtractorsFactory {
        private var subtitles: androidx.media3.extractor.text.SubtitleParser.Factory = DefaultSubtitleParserFactory()
        private var subtitleFlags = 0
        override fun setSubtitleParserFactory(subtitleParserFactory: androidx.media3.extractor.text.SubtitleParser.Factory): ExtractorsFactory {
            subtitles = subtitleParserFactory
            base.setSubtitleParserFactory(subtitleParserFactory)
            return this
        }
        override fun experimentalSetTextTrackTranscodingEnabled(enabled: Boolean): ExtractorsFactory {
            subtitleFlags = if (enabled) 0 else MatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA
            base.experimentalSetTextTrackTranscodingEnabled(enabled)
            return this
        }
        override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecs: Int): ExtractorsFactory {
            base.experimentalSetCodecsToParseWithinGopSampleDependencies(codecs)
            return this
        }
        override fun createExtractors(): Array<Extractor> = base.createExtractors()
        override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
            base.createExtractors(uri, responseHeaders).map { extractor ->
                if (extractor.underlyingImplementation.javaClass == MatroskaExtractor::class.java) extractor.replaceInnermostExtractor(
                    DeferredMatroskaExtractor({ flags -> MatroskaExtractor(subtitles, flags or subtitleFlags) }, uri, responseHeaders, indexSource, gate, requestUri ?: uri, identity?.resolvedUri(uri) ?: uri),
                ) else extractor
            }.toTypedArray()
    }
}
