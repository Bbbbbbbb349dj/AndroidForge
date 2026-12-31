package com.nuvio.app.features.downloads

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.app.core.diagnostics.Observability
import com.nuvio.app.features.details.*
import com.nuvio.app.features.streams.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.time.TimeSource

internal data class RailEpisode(val season: Int, val video: MetaVideo) {
    val key = video.batchKey(season)
    val label = video.episode?.let { "S$season · E$it" } ?: video.title
}

internal data class Pick(val stream: StreamItem, val manual: Boolean, val size: SourceSize?)
internal data class ProviderState(val name: String, val status: String)
internal data class Results(
    val streams: List<StreamItem> = emptyList(),
    val providers: Map<String,ProviderState> = emptyMap(),
    val loading: Boolean = true,
    val stamp: kotlin.time.TimeMark = TimeSource.Monotonic.markNow()
)
internal fun StreamItem.sizeHint() = StreamSourcePrefillSelector.sizeBytes(this)?.takeIf { it > 0 }?.let { SourceSize(it,true) }
internal fun StreamItem.attributes(): Map<String,List<String>> {
    val smart = SmartStreamQuality.cached(this)
    val format = (behaviorHints.filename ?: url)?.substringBefore('?')?.substringAfterLast('.', "")?.uppercase()
    return mapOf(
        "Quality" to listOfNotNull(batchSourceQuality(this) ?: behaviorHints.selectedVideoHeight?.let { "$it" + "p" }),
        "Audio" to batchFilterLanguages().toList(),
        "Extension" to listOf(addonId),
        "Provider" to listOfNotNull(sourceName),
        "Protocol" to listOf(adaptiveDownloadFormat(streamType,url.orEmpty())?.uppercase() ?: "Direct"),
        "Format" to listOfNotNull(format?.takeIf { it in setOf("MP4","WEBM","MKV","AVI","MOV","TS","M4V") }),
        "Sub/dub" to listOfNotNull(StreamBadgePresentation.audioVariantOf(this)),
        "Subtitles" to listOf(if (externalSubtitles.isEmpty()) "Unlisted" else "Listed"),
        "Subtitle language" to externalSubtitles.map { it.language }.distinct(),
        "Codec" to listOfNotNull(smart.codec?.name),
        "Dynamic range" to listOfNotNull(smart.hdr?.name ?: "SDR".takeIf { matchesBatchSearchQuery("sdr") })
    )
}

@kotlinx.serialization.Serializable
internal data class Criteria(
    val fields: Map<String,String> = emptyMap(),
    val flexible: Set<String> = emptySet(),
    val order: String = "Default",
    val minMb: Long? = null,
    val maxMb: Long? = null
) {
    fun set(key: String, value: String?) = copy(fields = if (value == null) fields - key else fields + (key to value))
    fun ranked(input: List<StreamItem>, sizes: (StreamItem) -> Long? = { it.sizeHint()?.bytes }): List<StreamItem> {
        val matches = input.mapNotNull { s ->
            val bytes = sizes(s)
            if (minMb != null && (bytes == null || bytes < minMb * 1_000_000)) return@mapNotNull null
            if (maxMb != null && bytes != null && bytes > maxMb * 1_000_000) return@mapNotNull null
            val attrs = s.attributes()
            val missed = fields.filter { (key,value) -> value !in attrs[key].orEmpty() }
            if (missed.keys.any { it !in flexible }) return@mapNotNull null
            val height = batchQualityHeight(attrs["Quality"]?.firstOrNull())?.toLong()
            val score = when(order) {
                "Highest quality" -> height?.unaryMinus()
                "Lowest quality" -> height
                "Smallest size" -> bytes
                "Largest size" -> bytes?.unaryMinus()
                "Balanced" -> bytes?.let { it / (height ?: 1L).coerceAtLeast(1) }
                else -> 0L
            }
            Triple(s,missed.size,score ?: Long.MAX_VALUE)
        }
        return matches.sortedWith(compareBy({ it.second },{ it.third })).map { it.first }
    }
}

internal class BatchSession : ViewModel() {
    var active by mutableStateOf("")
    var page by mutableStateOf("Sources")
    var query by mutableStateOf("")
    var filters by mutableStateOf(Criteria())
    var prefs by mutableStateOf(Criteria())
    var subtitles by mutableStateOf("")
    var saveSubs by mutableStateOf(true)
    var saveSkip by mutableStateOf(true)
    val picks = mutableStateMapOf<String,Pick>()
    val results = mutableStateMapOf<String,Results>()
    val rejected = mutableStateMapOf<String,String>()
    private val inflight = mutableMapOf<String,Deferred<List<StreamItem>>>()
    private val slots = Semaphore(2)
    private val probes = Semaphore(2)
    private val measuring = mutableMapOf<String,Job>()
    private var session = Observability.newOperationId()
    private var matchingJob: Job? = null
    var matching by mutableStateOf(false)
    fun log(event: String, n: Int = 1) = Observability.event("batch",event,metrics=mapOf("count" to n.toLong()),correlation=session)

    fun start(plan: BatchDownloadPlan) {
        session = Observability.newOperationId()
        log("session")
        plan.seasonPlans.forEach { (season,rows) ->
            rows.episodes.forEach { row ->
                val key = row.episode.batchKey(season)
                results[key] = Results(row.allAvailableStreams,loading=false)
                row.streamCandidate?.let { picks[key] = Pick(it,row.userOverridden,it.sizeHint()) }
            }
        }
    }

    fun choose(key: String, stream: StreamItem?, manual: Boolean = true) {
        measuring.remove(key)?.cancel()
        rejected.remove(key)
        if (stream == null) { picks.remove(key); log("remove"); return }
        val pick = Pick(stream,manual,stream.sizeHint())
        picks[key] = pick
        log(if (manual) "manual" else "automatic")
        if (pick.size != null && adaptiveDownloadFormat(stream.streamType,stream.url.orEmpty()) == null) return
        measuring[key] = viewModelScope.launch {
            val size = probes.withPermit {
                try { probeBatchSize(stream) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            }
            if (picks[key] === pick && size != null) picks[key] = pick.copy(size=size)
            log(if (size == null) "size-unknown" else "size-measured")
        }
    }

    suspend fun discover(plan: BatchDownloadPlan, ep: RailEpisode, refresh: Boolean = false): List<StreamItem> {
        val key = ep.key
        inflight[key]?.let { return it.await() }
        results[key]?.takeIf { !refresh && !it.loading && it.stamp.elapsedNow().inWholeSeconds < 120 }?.let {
            log("cache-hit"); return it.streams
        }
        if (!matching) inflight.keys.toList().filter { it != key }.forEach { inflight.remove(it)?.cancel(); results.remove(it) }
        val request = viewModelScope.async(start=CoroutineStart.LAZY) {
            slots.withPermit {
                log("discovery-start")
                val start = TimeSource.Monotonic.markNow()
                results[key] = Results()
                val target = plan.meta.batchTargetFor(ep.video,ep.season)
                fun eligible(items: List<StreamItem>) = items.asSequence()
                    .filter { StreamSourcePrefillSelector.isDownloadCapable(it) }.distinct().take(250).toList()
                try {
                    val list = withContext(Dispatchers.Default) {
                        eligible(StreamSourceLoader.loadStreams(plan.meta.type,target.streamVideoId,target.season,target.episode,
                            plan.meta.findEmbeddedStreams(target.streamVideoId),90_000L,meta=plan.meta,
                            includeOtherSourcesWithEmbedded=true,forceRefresh=refresh,
                            onProgress={ items ->
                                val filtered = eligible(items)
                                launch(Dispatchers.Main.immediate) { results[key]?.let { results[key] = it.copy(streams=filtered) } }
                            },batchStatus={ id,name,state ->
                                launch(Dispatchers.Main.immediate) {
                                    results[key]?.let { results[key] = it.copy(providers=it.providers + (id to ProviderState(name,state))) }
                                    log("extension-" + state.lowercase().replace(" ","-"))
                                }
                            }))
                    }
                    val providers = results[key]?.providers.orEmpty().mapValues { (_,v) ->
                        if (v.status == "Searching") v.copy(status="Timed out") else v
                    }
                    results[key] = Results(list,providers,false)
                    if (list.isEmpty()) rejected[key] = "No downloadable source" else rejected.remove(key)
                    log("discovery-complete",list.size)
                    list
                } catch (e: CancellationException) {
                    if (inflight[key]?.isCancelled == true) results.remove(key)
                    throw e
                } catch (_: Exception) {
                    rejected[key] = "Discovery failed"
                    results[key] = Results(loading=false)
                    emptyList()
                } finally {
                    log("picker-ms",start.elapsedNow().inWholeMilliseconds.toInt())
                    while (results.size > 12) {
                        val oldest = results.keys.filter { it != active && it !in inflight }
                            .maxByOrNull { results.getValue(it).stamp.elapsedNow() } ?: break
                        results.remove(oldest)
                    }
                }
            }
        }
        inflight[key] = request
        request.invokeOnCompletion { viewModelScope.launch { if (inflight[key] === request) inflight.remove(key) } }
        return request.await()
    }

    fun match(plan: BatchDownloadPlan, rows: List<RailEpisode>, rule: Criteria = prefs) {
        if (matching) return
        matching = true
        matchingJob = viewModelScope.launch {
            try {
                coroutineScope {
                    repeat(2) { lane -> launch {
                        for (i in lane until rows.size step 2) {
                            val row = rows[i]
                            if (row.key in picks) continue
                            val choices = discover(plan,row)
                            val best = withContext(Dispatchers.Default) { rule.ranked(choices).firstOrNull() }
                            if (row.key in picks) continue
                            if (best != null) {
                                choose(row.key,best,false)
                                if (rule.fields.any { (k,v) -> v !in best.attributes()[k].orEmpty() }) log("fallback")
                            } else if (choices.isNotEmpty()) {
                                rejected[row.key] = "No preference match"
                                log("strict-rejection")
                            }
                        }
                    } }
                }
            } finally { matching = false }
        }
    }

    fun stop() {
        matchingJob?.cancel()
        inflight.keys.toList().filter { it != active }.forEach { inflight.remove(it)?.cancel(); results.remove(it) }
        log("cancel-match")
    }

    fun reset() {
        viewModelScope.coroutineContext.cancelChildren()
        inflight.clear(); measuring.clear(); results.clear(); rejected.clear(); picks.clear()
        active=""; page="Sources"; query=""; filters=Criteria(); prefs=Criteria()
        subtitles=""; saveSkip=true; saveSubs=true; matching=false
    }
}
