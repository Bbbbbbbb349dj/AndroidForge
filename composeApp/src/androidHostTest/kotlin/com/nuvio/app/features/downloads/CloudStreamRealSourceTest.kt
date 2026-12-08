package com.nuvio.app.features.downloads

import com.nuvio.app.core.logging.InAppLogger
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Opt-in, real upstream sockets through the exact integrated backend. Never embed a user URL. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CloudStreamRealSourceTest {
    private class SampleComplete : RuntimeException("Bounded real-source sample complete")
    @Test fun realSourceAdaptiveAndPlainGetSamples(): Unit = runBlocking {
        val url = System.getenv("NUVIO_TEST_SOURCE_URL")
        assumeTrue("Encrypted real-source handoff not requested", !url.isNullOrBlank())
        val reportDir = File(requireNotNull(System.getenv("NUVIO_SOURCE_RESULT_DIR"))).apply { mkdirs() }
        val results = mutableListOf<JsonObject>()
        val roots = listOf("plain-get", "adaptive").associateWith {
            java.nio.file.Files.createTempDirectory("nuvio-source-sample").toFile()
        }
        try { for (mode in listOf("plain-get", "adaptive", "adaptive-resume")) {
            val root = roots.getValue(if (mode == "adaptive-resume") "adaptive" else mode)
            val output = File(root, "sample")
            val startOffset = output.takeIf { it.exists() }?.length() ?: 0L
            if (mode == "adaptive-resume") delay(2_000L)
            val started = System.nanoTime()
            var bytes = 0L
            var total: Long? = null
            var outcome = "not-started"
            var errorKind: String? = null
            val startLog = InAppLogger.entries.value.size
            try {
                val client = downloadHttpClient.newBuilder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
                    .apply { if (mode == "plain-get") addInterceptor { chain ->
                        chain.proceed(chain.request().newBuilder().removeHeader("Range").removeHeader("If-Range").build())
                    } }.build()
                val item = DownloadItem(id = "private-real-source-sample", contentType = "movie", parentMetaId = "sample",
                    parentMetaType = "movie", videoId = "sample", title = "Private sample", streamTitle = "Private sample",
                    providerName = "Private sample", sourceUrl = requireNotNull(url), fileName = "sample.mp4",
                    status = DownloadStatus.Downloading, createdAtEpochMs = 1, updatedAtEpochMs = 1)
                withTimeout(60_000) {
                    CloudStreamDownloadBackend(RuntimeEnvironment.getApplication(), File(root, "engine")).transfer(
                        DownloadExecution(item, FileDownloadSink(output), null, client,
                            onHeaders = { size, _ -> total = size }, onProgress = { received, _ ->
                                bytes = received
                                if (received - startOffset >= 4 * 1024 * 1024L) throw SampleComplete()
                            }, onPhase = {}))
                }
                outcome = "complete"
            } catch (_: SampleComplete) { outcome = "sample-limit-reached" }
            catch (_: TimeoutCancellationException) { outcome = "time-limit-reached" }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                outcome = "failed"
                val causes = generateSequence<Throwable>(error) { it.cause }.toList()
                errorKind = causes.filterIsInstance<DownloadHttpException>().firstOrNull()?.let { "HTTP_${it.statusCode}" }
                    ?: error.javaClass.simpleName
            } finally {
                bytes = maxOf(bytes, output.takeIf { it.exists() }?.length() ?: 0L)
                results += buildJsonObject {
                    put("mode", mode); put("outcome", outcome); put("bytes", bytes); put("startOffset", startOffset)
                    put("elapsedMs", (System.nanoTime() - started) / 1_000_000)
                    total?.let { put("total", it) }; errorKind?.let { put("errorKind", it) }
                    putJsonArray("exchanges") {
                        InAppLogger.entries.value.drop(startLog).filter { it.tag == "DownloadHTTP" }.forEach { add(it.message) }
                    }
                }
            }
        } } finally {
            // Disposable probe staging only, never application/user storage.
            roots.values.forEach { it.deleteRecursively() }
            File(reportDir, "integrated.json").writeText(JsonArray(results).toString())
        }
    }
}
