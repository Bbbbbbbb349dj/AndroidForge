package com.nuvio.app.features.downloads

import android.content.Context
import android.util.AtomicFile
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.work.*
import com.nuvio.app.core.diagnostics.Observability
import com.nuvio.app.core.storage.PlaybackPrivateStorage
import com.nuvio.app.features.details.*
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable private data class EpisodeTask(val key:String,val season:Int,val number:Int?,
    val id:String,val title:String,val imdb:String?,val imdbSeason:Int?,val imdbEpisode:Int?) {
    fun episode()=MetaVideo(id,title,season=season,episode=number,imdbId=imdb,imdbSeason=imdbSeason,imdbEpisode=imdbEpisode)
}
@Serializable private data class DiscoverySpec(val token:String,val profile:Int,val id:String,val type:String,
    val name:String,val imdb:String?,val poster:String?,val tasks:List<EpisodeTask>,val criteria:Criteria,
    val subtitles:Set<String>,val saveSubs:Boolean,val saveSkip:Boolean,val completion:Int,
    val failures:Map<String,String> = emptyMap(),val submitted:Boolean=false)

private data class Progress(val token:String,val profile:Int,val id:String,val status:String,
    val picks:Map<String,StreamItem> = emptyMap(),val errors:Map<String,String> = emptyMap())
private val updates=MutableStateFlow<Progress?>(null)
private const val NAME="batch-discovery-372"
private fun checkpoint(profile:Int)=AtomicFile(PlaybackPrivateStorage.file("discovery-$profile"))
private fun save(spec:DiscoverySpec) {
    val file=checkpoint(spec.profile)
    val raw=PlaybackPrivateStorage.encrypt(Json.encodeToString(spec)).encodeToByteArray()
    require(raw.size<=1048576)
    val out=file.startWrite()
    try {out.write(raw);file.finishWrite(out)}catch(t:Throwable){file.failWrite(out);throw t}
}
private fun load(profile:Int):DiscoverySpec? {
    val file=checkpoint(profile)
    if(!file.baseFile.exists() || file.baseFile.length()>1048576) return null
    return Json.decodeFromString<DiscoverySpec>(PlaybackPrivateStorage.decrypt(file.readFully().decodeToString()))
}

@Composable
internal actual fun DiscoveryWork(plan:BatchDownloadPlan,rows:List<RailEpisode>,session:BatchSession,controls:Boolean) {
    val ctx=LocalContext.current.applicationContext
    val profile=ProfileRepository.activeProfileId
    val state by updates.collectAsState()
    val progress=state?.takeIf { it.id==plan.meta.id && it.profile==profile }
    val scope=rememberCoroutineScope()
    if(!controls) {
        LaunchedEffect(progress,plan.meta.id) {
            progress ?: return@LaunchedEffect
            for(row in rows) {
                if(row.key in session.picks) continue
                progress.picks[row.key]?.let {session.choose(row.key,it,false)}
                progress.errors[row.key]?.let {session.rejected[row.key]=it}
            }
        }
        return
    }
    var mode by remember(plan.meta.id){mutableIntStateOf(0)}
    var error by remember {mutableStateOf("")}
    var pending by remember {mutableStateOf<DiscoverySpec?>(null)}
    LaunchedEffect(progress?.status,plan.meta.id) {
        pending=withContext(Dispatchers.IO){runCatching {load(profile)}.getOrNull()?.takeIf {
            it.id==plan.meta.id && !it.submitted && it.profile==profile
        }}
    }
    fun schedule(spec:DiscoverySpec) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val manager=WorkManager.getInstance(ctx)
                    val name=NAME+profile
                    check(manager.getWorkInfosForUniqueWork(name).get().none { !it.state.isFinished })
                    save(spec)
                    val request=OneTimeWorkRequestBuilder<DiscoveryWorker>().setInputData(workDataOf(
                        "profile" to profile,"token" to spec.token)).setConstraints(
                        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
                    updates.value=Progress(spec.token,profile,spec.id,"Waiting for network")
                    manager.enqueueUniqueWork(name,ExistingWorkPolicy.KEEP,request).result.get()
                }
                error=""
            } catch(e:CancellationException){throw e} catch(_:Exception){error="Check current discovery job and storage."}
        }
    }
    Text("Background discovery")
    val active=progress?.status in listOf("Waiting for network","Searching")
    if(!active) {
        listOf("Review matches","Download matched episodes","Download only if all match").forEachIndexed { i,label ->
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                RadioButton(mode==i,{mode=i})
                Text(label)
            }
        }
        val todo=rows.filter {it.key !in session.picks}
        Button({
            val episodes=todo.map { EpisodeTask(it.key,it.season,it.video.episode,it.video.id,it.video.title,it.video.imdbId,it.video.imdbSeason,it.video.imdbEpisode) }
            schedule(DiscoverySpec(UUID.randomUUID().toString(),profile,plan.meta.id,plan.meta.type,plan.meta.name,
                plan.meta.imdbId,plan.meta.poster,episodes,session.prefs,session.subtitles.split(',').map {it.trim()}.filter {it.isNotEmpty()}.toSet(),
                session.saveSubs,session.saveSkip,mode))
        },enabled=todo.size in 1..200 && !session.matching && (mode==0 || todo.size==rows.size)) {
            Text(if(mode==0)"Find remaining in background" else "Find and download")
        }
        if(mode!=0 && todo.size!=rows.size) Text("Use Review for batches with existing picks.")
        pending?.let { old ->
            if(old.tasks.all {task->rows.any {it.key==task.key}} && progress?.status!="Finished")
                TextButton({schedule(old.copy(completion=0))}){Text("Resume saved search for review")}
        }
    } else Row {
        for(pause in listOf(true,false)) TextButton({
            scope.launch(Dispatchers.IO) {
                WorkManager.getInstance(ctx).cancelUniqueWork(NAME+profile).result.get()
                if(!pause) checkpoint(profile).delete()
                updates.value=progress?.copy(status=if(pause)"Paused" else "Cancelled")
            }
        }){Text(if(pause)"Pause" else "Cancel")}
    }
    progress?.let {Text(it.status+" · "+it.picks.size+" matched · "+it.errors.size+" unavailable")}
    if(error.isNotBlank()) Text(error)
}

class DiscoveryWorker(ctx:Context,params:WorkerParameters):CoroutineWorker(ctx,params) {
    override suspend fun doWork():Result=withContext(Dispatchers.IO) {
        val profile=inputData.getInt("profile",-1)
        val token=inputData.getString("token") ?: return@withContext Result.failure()
        var spec=load(profile)?.takeIf {it.token==token && !it.submitted} ?: return@withContext Result.success()
        val episodes=spec.tasks.map {it.episode()}
        val meta=MetaDetails(spec.id,spec.type,spec.name,imdbId=spec.imdb,poster=spec.poster,videos=episodes)
        // Native extractor handles and temporary URLs cannot safely survive a process boundary.
        val picks=updates.value?.takeIf {it.token==token}?.picks.orEmpty().toMutableMap()
        val failures=spec.failures.toMutableMap()
        fun publish(status:String) {
            updates.value=Progress(token,profile,spec.id,status,picks.toMap(),failures.toMap())
        }
        publish("Searching")
        try {
            for((i,task) in spec.tasks.withIndex()) {
                currentCoroutineContext().ensureActive()
                if(profile!=ProfileRepository.activeProfileId) {publish("Paused");return@withContext Result.success()}
                if(task.key in picks || task.key in failures) continue
                val target=meta.batchTargetFor(episodes[i],task.season)
                try {
                    val best=withTimeoutOrNull(100000L) {
                        val candidates=StreamSourceLoader.loadStreams(meta.type,target.streamVideoId,target.season,target.episode,
                            meta.findEmbeddedStreams(target.streamVideoId),90000L,meta=meta,includeOtherSourcesWithEmbedded=true)
                        spec.criteria.ranked(candidates.asSequence().filter {StreamSourcePrefillSelector.isDownloadCapable(it)}
                            .distinct().take(250).toList()).firstOrNull()
                    }
                    if(best==null) failures[task.key]="No match or timeout" else picks[task.key]=best
                } catch(e:CancellationException){throw e} catch(_:Exception){failures[task.key]="Discovery failed"}
                currentCoroutineContext().ensureActive()
                spec=spec.copy(failures=failures.toMap())
                save(spec)
                publish("Searching")
                setProgress(workDataOf("done" to i+1,"total" to episodes.size))
            }
            if(profile==ProfileRepository.activeProfileId && picks.isNotEmpty() &&
                (spec.completion==1 || spec.completion==2 && picks.size==episodes.size)) {
                val queue=withContext(Dispatchers.Main) {
                    DownloadsRepository.ensureLoaded()
                    spec.tasks.mapIndexedNotNull { i,t ->
                        val stream=picks[t.key] ?: return@mapIndexedNotNull null
                        if(findEpisodeDownload(DownloadsRepository.uiState.value.items,meta.id,episodes[i],t.season)!=null) null
                        else BatchQueueItem(t.season,episodes[i],stream)
                    }
                }
                currentCoroutineContext().ensureActive()
                save(spec.copy(submitted=true))
                withContext(Dispatchers.Main) {
                    if(profile==ProfileRepository.activeProfileId) BatchDownloadQueuer.queue(meta,queue,BatchDownloadFilters(
                        maximumSizeMb=spec.criteria.maxMb,minimumSizeMb=spec.criteria.minMb,priority=spec.criteria.order,
                        recoveryFields=spec.criteria.fields,flexibleFields=spec.criteria.flexible,enforceSizeDuringTransfer=true,
                        saveSubtitles=spec.saveSubs,saveSkipMarkers=spec.saveSkip,subtitleLanguages=spec.subtitles))
                }
            }
            publish("Finished")
            Observability.event("batch","background-finished",metrics=mapOf("matched" to picks.size.toLong(),"failed" to failures.size.toLong()))
            Result.success()
        } catch(e:CancellationException){throw e} catch(_:Exception){publish("Stopped");Result.failure()}
    }
}
