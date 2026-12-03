#!/usr/bin/env python3
"""Fusion 1.33: verified source overlay. Run only after v1.32 overlay."""
from pathlib import Path
import re
C=Path("composeApp/src/commonMain/kotlin/com/nuvio/app/features")
A=Path("composeApp/src/androidMain/kotlin/com/nuvio/app/features")
I=Path("composeApp/src/iosMain/kotlin/com/nuvio/app/features")
def edit(p,a,b,n=1):
    s=p.read_text()
    if s.count(a)!=n: raise SystemExit(f"{p}: anchor mismatch {s.count(a)} != {n}: {a[:100]}")
    p.write_text(s.replace(a,b))
def sub(p,pattern,replacement,n=1):
    s,k=re.subn(pattern,lambda _:replacement,p.read_text(),flags=re.S)
    if k!=n: raise SystemExit(f"{p}: regex mismatch {k} != {n}: {pattern[:100]}")
    p.write_text(s)
def add(p,s):
    if p.exists(): raise SystemExit(f"Refusing overwrite {p}")
    p.parent.mkdir(parents=True,exist_ok=True)
    p.write_text(s.lstrip("\n"))

edit(Path("gradle.properties"),"nuvio.app.versionName=1.32","nuvio.app.versionName=1.33")
edit(Path("iosApp/Configuration/Version.xcconfig"),"CURRENT_PROJECT_VERSION=320","CURRENT_PROJECT_VERSION=330")
edit(Path("iosApp/Configuration/Version.xcconfig"),"MARKETING_VERSION=1.32","MARKETING_VERSION=1.33")
edit(C/"player/FusionStudio.kt",'Text("FUSION / 1.32"','Text("FUSION / 1.33"')
# Remove player-wide shading. Leave individual control backgrounds and intentional letterboxing.
p=C/"player/PlayerControls.kt"
sub(p,r"\n        Box\(\n            modifier = Modifier\n                \.fillMaxWidth\(\)\n                \.height\(if \(useLegacyLayout\) 220\.dp else 260\.dp\).*?\n        \)\n","\n")
sub(p,r"\n        Box\(\n            modifier = Modifier\n                \.fillMaxWidth\(\)\n                \.height\(220\.dp\)\n                \.align\(Alignment\.BottomCenter\)\n                \.background\(\n                    Brush\.verticalGradient\(.*?\n        \)\n","\n")
sub(C/"player/PlayerOverlays.kt",r"modifier = modifier\n            \.background\(\n                Brush\.horizontalGradient\(.*?\n            \),","modifier = modifier,")
p=C/"player/PlayerOverlayScaffold.kt"
sub(p,r"                    \.drawWithCache \{.*?\n                    \}\n                    \.padding\(contentPadding\),","                    .padding(contentPadding),")
edit(p,"Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .72f))","Box(Modifier.fillMaxSize()")
# 300% software gain. +15 dB hard bound, rather than tripling the dB limit.
edit(C/"player/PlayerScreenSupport.kt","internal const val PlayerMaxVolumeBoost = 2f","internal const val PlayerMaxVolumeBoost = 3f")
p=A/"player/PlayerEngine.android.kt"
edit(p,".coerceIn(0f, 2f)",".coerceIn(0f, PlayerMaxVolumeBoost)",5)
edit(p,'mpv.setOptionString("volume-max", "200")','mpv.setOptionString("volume-max", "$LIBMPV_VOLUME_MAX")')
edit(p,"private const val LIBMPV_VOLUME_MAX = 200","private const val LIBMPV_VOLUME_MAX = 300")
edit(p,"return 10f.pow((clamped - 1f) * PLAYER_MAX_BOOST_DB / 20f)","""val db = if (clamped <= 2f) (clamped - 1f) * PLAYER_MAX_BOOST_DB
        else PLAYER_MAX_BOOST_DB + (clamped - 2f) * 3f
    return 10f.pow(db / 20f)""")
# Extend the studio brightness slider separately from system panel brightness.
edit(C/"player/FusionStudio.kt",'FusionSlider("Brightness", picture.brightness, { compare = false; onPicture(picture.copy(brightness = it)) })','''Text("Digital brightness: " + (100 + picture.brightness * 2) + "%", style = MaterialTheme.typography.labelLarge)
                        Slider(value = picture.brightness.toFloat().coerceIn(-50f, 100f),
                            onValueChange = { compare = false; onPicture(picture.copy(brightness = it.toInt())) },
                            valueRange = -50f..100f)
                        Text("Above 100% is software picture enhancement, not additional panel brightness.", style = MaterialTheme.typography.bodySmall)''')
edit(p,'val target = value.coerceIn(-30, 40)','val target = if (key == "brightness") value.coerceIn(-50, 100) else value.coerceIn(-30, 40)')
# Gesture UI uses the actual 3x ceiling. Individual supported engines may clamp.
p=C/"player/PlayerGestureOverlay.kt"
edit(p,"val maxLevel = if (isBrightness) 1f else 2f","val maxLevel = if (isBrightness) 1f else PlayerMaxVolumeBoost")
edit(p,"val boostLevel = (rawLevel - 1f).coerceIn(0f, 1f)","val boostLevel = ((rawLevel - 1f) / (maxLevel - 1f).coerceAtLeast(.001f)).coerceIn(0f, 1f)")
edit(C/"player/PlayerScreenSupport.kt","""        boostedLevel?.copy(
            fraction = normalized,
            isMuted = false,
        ) ?: systemLevel""","""        boostedLevel ?: systemLevel""")

# Real concurrent range fetching, strictly validated. Only used for explicitly
# progressive sources in Media3; other protocols and unknown lengths stay sequential.
add(A/"player/FusionParallelDataSource.kt",'''
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.Future
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

private const val CHUNK = 1024L * 1024L
private val rangePool = ThreadPoolExecutor(4, 4, 30L, TimeUnit.SECONDS,
    ArrayBlockingQueue<Runnable>(8), ThreadPoolExecutor.AbortPolicy()).apply { allowCoreThreadTimeOut(true) }

internal fun DataSource.Factory.withFusionParallelRanges(urls: Set<String>): DataSource.Factory {
    if (urls.isEmpty()) return this
    val upstream = this
    return DataSource.Factory { FusionParallelDataSource(upstream, urls) }
}

private class FusionParallelDataSource(
    private val factory: DataSource.Factory, private val urls: Set<String>,
) : BaseDataSource(true) {
    private data class Part(val start: Long, val data: ByteArray, val total: Long,
        val etag: String, val headers: Map<String, List<String>>, val uri: Uri?)
    private var original: DataSpec? = null
    private var sequential: DataSource? = null
    private var opened = false
    private var position = 0L
    private var end = 0L
    private var total = 0L
    private var next = 0L
    private var validator = ""
    private var part: Part? = null
    private var headers: Map<String, List<String>> = emptyMap()
    private var resolvedUri: Uri? = null
    private val pending = linkedMapOf<Long, Future<Part>>()
    private fun Map<String, List<String>>.firstHeader(name: String) =
        entries.firstOrNull { it.key.equals(name, true) }?.value?.firstOrNull()

    private fun fetch(spec: DataSpec, offset: Long, size: Long, tag: String?): Part {
        val source = factory.createDataSource()
        try {
            val extra = spec.httpRequestHeaders.filterKeys {
                !it.equals("Range", true) && !it.equals("If-Range", true) && !it.equals("Accept-Encoding", true)
            } + mapOf("Accept-Encoding" to "identity") + (tag?.let { mapOf("If-Range" to it) } ?: emptyMap())
            val request = spec.subrange(offset, size).buildUpon().setHttpRequestHeaders(extra).build()
            source.open(request)
            val h = source.responseHeaders
            val etag = h.firstHeader("ETag") ?: throw IOException("No strong validator")
            if (!etag.startsWith('"') || !etag.endsWith('"') || etag.startsWith("W/")) throw IOException("Weak validator")
            if (tag != null && tag != etag) throw IOException("Representation changed")
            if (h.firstHeader("Content-Encoding")?.equals("identity", true) == false) throw IOException("Compressed range")
            val cr = h.firstHeader("Content-Range") ?: throw IOException("Range not honored")
            val match = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)", RegexOption.IGNORE_CASE).matchEntire(cr)
                ?: throw IOException("Invalid range")
            val first = match.groupValues[1].toLong()
            val last = match.groupValues[2].toLong()
            val full = match.groupValues[3].toLong()
            val absolute = spec.position + offset
            if (first != absolute || full <= first || last != minOf(full - 1, absolute + size - 1)) throw IOException("Mismatched range")
            val bytes = ByteArray((last - first + 1).toInt())
            var done = 0
            while (done < bytes.size) {
                if (Thread.currentThread().isInterrupted) throw IOException("Range cancelled")
                val n = source.read(bytes, done, bytes.size - done)
                if (n <= 0) throw EOFException("Short range")
                done += n
            }
            return Part(first, bytes, full, etag, h, source.uri)
        } finally { source.close() }
    }

    override fun open(dataSpec: DataSpec): Long {
        original = dataSpec
        transferInitializing(dataSpec)
        position = dataSpec.position
        val useRanges = dataSpec.uri.toString() in urls &&
            dataSpec.uri.scheme in setOf("http", "https") &&
            dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET &&
            dataSpec.httpBody == null &&
            (dataSpec.length == C.LENGTH_UNSET.toLong() || dataSpec.length >= CHUNK * 2)
        val length = if (useRanges) {
            val first = try { fetch(dataSpec, 0L, CHUNK, null) } catch (_: Exception) { null }
            if (first == null) openSequential(dataSpec) else {
                part = first
                headers = first.headers
                resolvedUri = first.uri
                total = first.total
                validator = first.etag
                end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) total
                    else minOf(total, position + dataSpec.length)
                next = position + first.data.size
                schedule()
                end - position
            }
        } else openSequential(dataSpec)
        opened = true
        transferStarted(dataSpec)
        return length
    }

    private fun openSequential(spec: DataSpec): Long {
        val source = factory.createDataSource()
        sequential = source
        return source.open(spec).also { headers = source.responseHeaders; resolvedUri = source.uri }
    }

    private fun schedule() {
        val spec = original ?: return
        while (pending.size < 2 && next < end) {
            val start = next
            val count = minOf(CHUNK, end - start)
            val tag = validator
            val f = try { rangePool.submit(Callable { fetch(spec, start - spec.position, count, tag) }) }
                catch (_: java.util.concurrent.RejectedExecutionException) { return }
            pending[start] = f
            next += count
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        sequential?.let {
            val n = it.read(buffer, offset, length)
            if (n > 0) bytesTransferred(n)
            return n
        }
        if (position >= end) return C.RESULT_END_OF_INPUT
        var current = part
        if (current == null || position >= current.start + current.data.size) {
            val spec = checkNotNull(original)
            current = try {
                val result = pending.remove(position)?.get(50, TimeUnit.SECONDS)
                    ?: fetch(spec, position - spec.position, minOf(CHUNK, end - position), validator)
                if (result.start != position || result.total != total || result.etag != validator) throw IOException("Range changed")
                result
            } catch (e: Exception) {
                // Never concatenate bytes from a different representation.
                pending.values.forEach { it.cancel(true) }
                pending.clear()
                throw IOException("Parallel range failed; reopen the stream", e)
            }
            part = current
            next = maxOf(next, position + current.data.size)
            schedule()
        }
        val selected = checkNotNull(current)
        val from = (position - selected.start).toInt()
        val count = minOf(length, selected.data.size - from, (end - position).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        selected.data.copyInto(buffer, offset, from, from + count)
        position += count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = resolvedUri
    override fun getResponseHeaders(): Map<String, List<String>> = headers
    override fun close() {
        pending.values.forEach { it.cancel(true) }
        pending.clear()
        try { sequential?.close() } finally {
            sequential = null; original = null; part = null; headers = emptyMap(); resolvedUri = null
            if (opened) { opened = false; transferEnded() }
        }
    }
}
''')
# Reopen on transient parallel failure in sequential mode for the same factory.
p=A/"player/FusionParallelDataSource.kt"
edit(p,"return DataSource.Factory { FusionParallelDataSource(upstream, urls) }","""val disabled = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    return DataSource.Factory { FusionParallelDataSource(upstream, urls, disabled) }""")
edit(p,"private val factory: DataSource.Factory, private val urls: Set<String>,","private val factory: DataSource.Factory, private val urls: Set<String>, private val disabled: MutableSet<String>,")
edit(p,"val useRanges = dataSpec.uri.toString() in urls &&","val useRanges = dataSpec.uri.toString() in urls && dataSpec.uri.toString() !in disabled &&")
edit(p,"if (first == null) openSequential(dataSpec) else {","if (first == null) { disabled.add(dataSpec.uri.toString()); openSequential(dataSpec) } else {")
edit(p,'throw IOException("Parallel range failed; reopen the stream", e)','disabled.add(spec.uri.toString())\n                throw IOException("Parallel range failed; reopen the stream sequentially", e)')
p=A/"player/PlaybackBuffering.android.kt"
edit(p,"""    if (bufferedUrls.isEmpty() || (!settings.vodDiskCacheEnabled && !settings.exoNativeMemoryEnabled)) return this
    val plainFactory = this""","""    if (bufferedUrls.isEmpty()) return this
    val plainFactory = withFusionParallelRanges(bufferedUrls)
    if (!settings.vodDiskCacheEnabled && !settings.exoNativeMemoryEnabled) return plainFactory""")

# Durable Android execution: replace process-local fallback with persistent
# WorkManager, keep OS user-initiated jobs as first choice.
p=A/"downloads/AndroidDownloadScheduler.kt"
edit(p,"""                Log.w(TAG, "JobScheduler refused the download job; running in the foreground pool", error)
                launchInForegroundPool(transfer)""","""                Log.w(TAG, "JobScheduler refused the download job; enqueuing persistent WorkManager fallback", error)
                enqueuePersistentFallback(transfer)""")
edit(p,"    private fun launchInForegroundPool(transfer: AndroidDownloadTransfer) {","""    private fun enqueuePersistentFallback(transfer: AndroidDownloadTransfer) {
        if (!isActive(transfer)) return
        val work = OneTimeWorkRequestBuilder<DownloadsTransferWorker>()
            .setInputData(workDataOf(FILE_NAME to transfer.item.fileName, GENERATION to transfer.generation))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(
                if (mobileDataAllowed()) NetworkType.CONNECTED else NetworkType.UNMETERED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        val operation = WorkManager.getInstance(context).enqueueUniqueWork(workName(transfer), ExistingWorkPolicy.KEEP, work)
        operation.result.addListener({
            try { operation.result.get() }
            catch (error: Exception) { fail(transfer, error); notifyCurrent(transfer.item.fileName) }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun launchInForegroundPool(transfer: AndroidDownloadTransfer) {""")
edit(p,"if (Build.VERSION.SDK_INT >= 34) launchInForegroundPool(transfer)\n            else pause(fileName)","enqueuePersistentFallback(transfer)")
edit(p,"        else WorkManager.getInstance(context).cancelUniqueWork(workName(transfer))","        WorkManager.getInstance(context).cancelUniqueWork(workName(transfer))")
# Keep queue records when mobile data is disabled. Scheduling already enforces Wi-Fi.
p=C/"downloads/DownloadsRepository.kt"
edit(p,"""        if (!isDownloadNetworkAllowed()) {
            return DownloadEnqueueResult.RequiresWifi
        }

        updateOfflineMetadata(""","""        // Accept a durable queue entry even when Wi-Fi is unavailable.
        // advanceDownloadQueue enforces the selected network rule before any bytes transfer.
        updateOfflineMetadata(""")
# Stable serializable source-resolution intent DTO. Preserve direct and debrid metadata.
p=C/"streams/StreamModels.kt"
for name in ["StreamBehaviorHints","StreamProxyHeaders","StreamClientResolve","StreamClientResolveStream","StreamClientResolveRaw","StreamClientResolveParsed"]:
    edit(p,"data class "+name+"(","@Serializable\ndata class "+name+"(")
add(C/"downloads/FusionBatchJournal.kt",'''
package com.nuvio.app.features.downloads
import com.nuvio.app.features.streams.*
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import kotlinx.serialization.Serializable

@Serializable
internal data class FusionBatchIntent(
    val parentId: String, val parentType: String, val title: String,
    val logo: String?, val poster: String?, val background: String?,
    val season: Int?, val episode: Int?, val videoId: String, val episodeTitle: String,
    val thumbnail: String?, val overview: String?,
    val name: String?, val streamTitle: String?, val description: String?,
    val url: String?, val hash: String?, val fileIdx: Int?, val sources: List<String>,
    val addonName: String, val addonId: String, val hints: StreamBehaviorHints,
    val resolver: StreamClientResolve?, val subtitles: List<StreamSubtitle>,
    val debridResolved: Boolean, val error: String? = null,
) {
    val key: String get() = listOf(parentId, season, episode, videoId, addonId, url, hash, fileIdx, resolver?.service, resolver?.filename).joinToString("|")
    fun stream() = StreamItem(name = name, title = streamTitle, description = description, url = url,
        infoHash = hash, fileIdx = fileIdx, sources = sources, addonName = addonName, addonId = addonId,
        behaviorHints = hints, clientResolve = resolver, externalSubtitles = subtitles, debridResolved = debridResolved)
    fun meta() = MetaDetails(id = parentId, type = parentType, name = title, logo = logo, poster = poster,
        background = background, videos = listOf(video()))
    fun video() = MetaVideo(id = videoId, title = episodeTitle, thumbnail = thumbnail, season = season, episode = episode, overview = overview)
    fun target() = BatchEpisodeTarget(season, episode, videoId)
    companion object {
        fun create(meta: MetaDetails, item: BatchQueueItem): FusionBatchIntent {
            val t = meta.batchTargetFor(item.episode, item.season)
            val s = item.stream
            return FusionBatchIntent(meta.id, meta.type, meta.name, meta.logo, meta.poster, meta.background,
                t.season, t.episode, t.streamVideoId, item.episode.title, item.episode.thumbnail, item.episode.overview,
                s.name, s.title, s.description, s.url, s.infoHash, s.fileIdx, s.sources, s.addonName, s.addonId,
                s.behaviorHints, s.clientResolve, s.externalSubtitles, s.debridResolved)
        }
    }
}
''')
p=C/"downloads/DownloadsStorage.kt"
edit(p,"    fun loadPayload(): String?","    fun loadBatchJournal(profileId: Int): String?\n    fun saveBatchJournal(profileId: Int, payload: String): Boolean\n    fun loadPayload(): String?")
p=A/"downloads/DownloadsStorage.android.kt"
edit(p,"    actual fun loadPayload(): String? =","""    actual fun loadBatchJournal(profileId: Int): String? =
        preferences?.getString(ProfileScopedKey.of("fusion_batch_journal", profileId), null)

    actual fun saveBatchJournal(profileId: Int, payload: String): Boolean =
        preferences?.edit()?.putString(ProfileScopedKey.of("fusion_batch_journal", profileId), payload)?.commit() == true

    actual fun loadPayload(): String? =""")
edit(p,"            ?.putString(ProfileScopedKey.of(payloadKey), payload)\n            ?.apply()","            ?.putString(ProfileScopedKey.of(payloadKey), payload)\n            ?.commit()")
edit(p,"        (1..MAX_PROFILES).forEach { profileId ->","        (1..MAX_PROFILES).forEach { profileId ->\n            prefs.edit().remove(ProfileScopedKey.of(\"fusion_batch_journal\", profileId)).commit()")
p=I/"downloads/DownloadsStorage.ios.kt"
edit(p,"    actual fun loadPayload(): String? =","""    actual fun loadBatchJournal(profileId: Int): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of("fusion_batch_journal", profileId))

    actual fun saveBatchJournal(profileId: Int, payload: String): Boolean {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = ProfileScopedKey.of("fusion_batch_journal", profileId))
        return true
    }

    actual fun loadPayload(): String? =""")
edit(p,"        (1..MAX_PROFILES).forEach { profileId ->","        (1..MAX_PROFILES).forEach { profileId ->\n            defaults.removeObjectForKey(ProfileScopedKey.of(\"fusion_batch_journal\", profileId))")
p=C/"downloads/BatchDownloadQueuer.kt"
sub(p,r"    fun queue\(meta: MetaDetails, items: List<BatchQueueItem>\) \{.*?\n    private fun enqueue\(","""    private val journalJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val _pending = kotlinx.coroutines.flow.MutableStateFlow<List<FusionBatchIntent>>(emptyList())
    val pending: kotlinx.coroutines.flow.StateFlow<List<FusionBatchIntent>> = _pending
    private var loadedProfile: Int? = null
    private var drainJob: kotlinx.coroutines.Job? = null

    fun restorePending() {
        val profile = ProfileRepository.activeProfileId
        if (loadedProfile == profile) return
        clearLocalState()
        loadedProfile = profile
        val stored = DownloadsStorage.loadBatchJournal(profile)
        _pending.value = if (stored.isNullOrBlank()) emptyList() else try {
            journalJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(FusionBatchIntent.serializer()), stored)
        } catch (error: Exception) {
            InAppLogger.warn("Downloads/Batch", "Pending batch journal could not be read")
            return
        }
        drain()
    }

    private fun persist(next: List<FusionBatchIntent>): Boolean {
        val profile = loadedProfile ?: return false
        if (profile != ProfileRepository.activeProfileId) return false
        val payload = journalJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(FusionBatchIntent.serializer()), next)
        if (!DownloadsStorage.saveBatchJournal(profile, payload)) {
            NuvioToastController.show("Could not save the download queue. Free storage and retry.")
            return false
        }
        _pending.value = next
        return true
    }

    fun queue(meta: MetaDetails, items: List<BatchQueueItem>) {
        if (items.isEmpty()) return
        restorePending()
        val intents = items.map { FusionBatchIntent.create(meta, it) }
        if (persist((_pending.value + intents).distinctBy { it.key })) drain()
    }

    fun retryPending() { restorePending(); drain() }
    fun discardPending() {
        drainJob?.cancel()
        drainJob = null
        persist(emptyList())
    }

    private fun drain() {
        val profile = loadedProfile ?: return
        if (drainJob?.isActive == true) return
        drainJob = scope.launch(queueJob) {
            val attempted = mutableSetOf<String>()
            // A maximum of three resolution attempts per entry per run; failed
            // entries stay visible and can be retried, never disappear silently.
            while (ProfileRepository.activeProfileId == profile) {
                val next = _pending.value.firstOrNull { it.key !in attempted } ?: break
                attempted.add(next.key)
                val result = withContext(Dispatchers.Default) {
                    try { resolveWithRetry(next.stream(), next.target()) }
                    catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) { StreamCandidateResolution.Failed("Source resolution failed") }
                }
                if (ProfileRepository.activeProfileId != profile) break
                val error = when (result) {
                    is StreamCandidateResolution.Success -> {
                        val queued = enqueue(next.meta(), next.video(), next.target(), result.stream)
                        if (queued.isSuccess) null else queued.toastMessage()
                    }
                    StreamCandidateResolution.MissingApiKey -> "Resolver API key required"
                    is StreamCandidateResolution.Failed -> result.reason
                }
                if (!persist(_pending.value.mapNotNull {
                        if (it.key != next.key) it else error?.let { reason -> it.copy(error = reason) }
                    })) break
            }
            if (_pending.value.isNotEmpty() && ProfileRepository.activeProfileId == profile)
                NuvioToastController.show("Some sources could not be queued. Retry them in Downloads.")
        }
    }

    fun clearLocalState() {
        drainJob?.cancel()
        drainJob = null
        queueJob.cancel()
        queueJob = SupervisorJob()
        loadedProfile = null
        _pending.value = emptyList()
    }

    private fun enqueue(""")
p=C/"downloads/DownloadsRepository.kt"
edit(p,"        observeInputs()\n    }","        observeInputs()\n        BatchDownloadQueuer.restorePending()\n    }")
edit(p,"    fun onProfileChanged() {\n        loadFromDisk()\n    }","    fun onProfileChanged() {\n        loadFromDisk()\n        BatchDownloadQueuer.restorePending()\n    }")
p=C/"downloads/DownloadsScreen.kt"
edit(p,"    val watchProgressState by remember {","    val pendingBatch by BatchDownloadQueuer.pending.collectAsStateWithLifecycle()\n    val watchProgressState by remember {")
edit(p,"        val showId = selectedShowId","""        if (selectedShowId == null && activeLocalSeries == null && pendingBatch.isNotEmpty()) {
            item(key = "fusion-pending-batch") {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Pending source resolution · ${pendingBatch.size}", style = MaterialTheme.typography.titleMedium)
                    pendingBatch.take(10).forEach { entry ->
                        Text(entry.title + " · " + (entry.episodeTitle.ifBlank { "Movie" }) +
                            " · " + (entry.error ?: "Resolving"), style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.Button(onClick = { BatchDownloadQueuer.retryPending() }) { Text("Retry pending") }
                        androidx.compose.material3.TextButton(onClick = { BatchDownloadQueuer.discardPending() }) { Text("Cancel pending") }
                    }
                }
            }
        }
        val showId = selectedShowId""")


# Respect the configured gain ceiling. Default users move from the previous
# 200% limit to 300%; an explicitly lower custom limit stays intact.
p=C/"settings/NuvioEnhancedSettingsRepository.kt"
edit(p,"val maxVolumeBoostPercent: Int = 200,","val maxVolumeBoostPercent: Int = 300,",2)
edit(p,"percent.coerceIn(100, 200)","percent.coerceIn(100, 300)")
edit(p,"maxVolumeBoostPercent = stored.maxVolumeBoostPercent,","maxVolumeBoostPercent = (if (stored.maxVolumeBoostPercent == 200) 300 else stored.maxVolumeBoostPercent).coerceIn(100, 300),")
p=Path("composeApp/src/commonMain/composeResources/values/strings.xml")
edit(p,"Volume Boost (Up to 200%)","Volume Boost (Up to 300%)")
edit(p,"Boost audio loudness up to 200% via swipe gestures and hardware loudness enhancer for quiet dialogues.","Raise software volume up to 300% on supported engines. Start low to protect your hearing and avoid distortion.")
p=A/"player/PlayerAudioBoostBridge.kt"
edit(p,"(maxPercent - 100).coerceIn(0, 100)","(maxPercent - 100).coerceIn(0, 200)")
edit(p,"val targetGainMb = (fraction * 1200f).toInt().coerceIn(0, 1500)","val targetGainMb = ((if (fraction <= 1f) fraction * 12f else 12f + (fraction - 1f) * 3f) * 100f).toInt().coerceIn(0, 1500)")
edit(p,"val targetMpvVolume = (1.0 + boostFraction.toDouble()) * 100.0","val targetMpvVolume = 100.0 * Math.pow(playerBoostLinearGain(1f + boostFraction).toDouble(), 1.0 / 3.0)")
p=C/"player/PlayerScreenSupport.kt"
edit(p,"    val normalized = target.coerceIn(0f, PlayerMaxVolumeBoost)","""    if (!target.isFinite()) return null
    val boost = com.nuvio.app.features.settings.NuvioEnhancedSettingsRepository.uiState.value
    val limit = if (boost.volumeBoostEnabled) (boost.maxVolumeBoostPercent / 100f).coerceIn(1f, PlayerMaxVolumeBoost) else 1f
    val normalized = target.coerceIn(0f, limit)""")
# Disable window dim while the live adjustment dialog is showing.
p=C/"player/FusionStudio.kt"
edit(p,"    Dialog(onDismissRequest = onDismiss) {\n        Surface","    Dialog(onDismissRequest = onDismiss) {\n        DisableFusionStudioWindowDim()\n        Surface")
add(C/"player/FusionStudioWindow.kt",'''
package com.nuvio.app.features.player
import androidx.compose.runtime.Composable
@Composable internal expect fun DisableFusionStudioWindowDim()
''')
add(A/"player/FusionStudioWindow.android.kt",'''
package com.nuvio.app.features.player
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
@Composable internal actual fun DisableFusionStudioWindowDim() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    DisposableEffect(window) {
        window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window?.setDimAmount(0f)
        onDispose {}
    }
}
''')
add(I/"player/FusionStudioWindow.ios.kt",'''
package com.nuvio.app.features.player
import androidx.compose.runtime.Composable
@Composable internal actual fun DisableFusionStudioWindowDim() = Unit
''')
# Remember the strong representation identity for the whole source factory.
# Retry a failed range sequentially only against the same bytes.
p=A/"player/FusionParallelDataSource.kt"
edit(p,"return DataSource.Factory { FusionParallelDataSource(upstream, urls, disabled) }","""val validators = java.util.concurrent.ConcurrentHashMap<String, String>()
    return DataSource.Factory { FusionParallelDataSource(upstream, urls, disabled, validators) }""")
edit(p,"private val disabled: MutableSet<String>,","private val disabled: MutableSet<String>, private val validators: MutableMap<String, String>,")
edit(p,"val first = try { fetch(dataSpec, 0L, CHUNK, null) }","val first = try { fetch(dataSpec, 0L, CHUNK / 4, validators[dataSpec.uri.toString()]) }")
edit(p,"                validator = first.etag","                validator = first.etag\n                val previous = validators.putIfAbsent(dataSpec.uri.toString(), validator)\n                if (previous != null && previous != validator) throw IOException(\"Representation changed\")")
edit(p,"        return source.open(spec).also { headers = source.responseHeaders; resolvedUri = source.uri }","""        val tag = validators[spec.uri.toString()]
        val request = if (tag == null) spec else spec.buildUpon().setHttpRequestHeaders(
            spec.httpRequestHeaders.filterKeys { !it.equals("If-Range", true) } + mapOf("If-Range" to tag)
        ).build()
        return source.open(request).also {
            headers = source.responseHeaders
            if (tag != null && headers.firstHeader("ETag") != tag)
                throw IOException("Source changed; a fresh playback session is required")
            resolvedUri = source.uri
        }""")
# Use a bounded concurrent implementation, no second unbounded prefetch layer.
# Direct stream resolution must not leave a successful queue item unpersisted.
# Existing transfer store remains the source of truth for file bytes.
add(Path("docs/fusion33/STATUS.md"),'''
# Fusion 1.33
- Player-wide black fades removed from regular, locked, and pause overlays and overlay scaffold. Control backgrounds, deliberate letterboxes, and artwork are retained.
- Volume gesture/player ceiling increased to 300% on supported MPV and Media3 pipelines; gain bounded to +15 dB. MPV digital brightness slider extends to a nominal 300% (not screen luminance). System brightness gestures still use the hardware limit.
- Media3 progressive parallel reads use a small first chunk and two ahead-of-read workers, restricted to valid byte ranges with strong ETag identity. Unvalidated hosts remain sequential. HLS/DASH, live, and MPV paths do not use this wrapper.
- Persistent profile-scoped pending batch journal, retry/cancel UI, persistent Android WorkManager fallback for OS job quota, retained existing file integrity and checkpoints. Existing architecture reused, not an exhaustive replacement. Source resolution is resumed when the app opens; no promise to resolve sources while the app is killed.
- Android on-device FFmpeg HLS conversion for a compatible readable file URI with an early playback error. Actual encoder benchmark, bounded storage, no unsupported encrypted/HDR/multi-track conversion, automatic offline fallback. No remote transcoding. No universal real-time guarantee, no remote-stream input conversion, no arbitrary unconverted seek.
- Compilation and signature verification do not establish physical-device performance or universal Dolby Vision/Atmos/DTS:X support.
''')

print("Fusion 1.33 transport and download overlay applied")
