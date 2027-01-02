package com.nuvio.app.features.downloads

import androidx.compose.runtime.collectAsState
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.work.*
import com.nuvio.app.core.diagnostics.Observability
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import java.security.MessageDigest

// Only selected fields cross the private storage boundary. Never serialize a transfer.
@Serializable private data class ResumePoint(val version:Int,val video:String,val position:Long,val duration:Long,val watched:Boolean,val updated:Long)
@Serializable private data class Caption(val file:String,val language:String,val delay:Int?)
@Serializable private data class ArchiveRecord(
    val version:Int, val filename:String, val bytes:Long, val parent:String,val video:String,
    val type:String,val title:String,val season:Int?,val episode:Int?,val episodeTitle:String?,
    val created:Long,val provider:String?,val format:String?,val height:Int?,val audio:String?,
    val facts:OfflineMediaFacts?,val markers:OfflineSkipMetadata?,val tracks:List<Caption>,val artwork:Map<String,String> = emptyMap()
)

private fun ByteArray.digest()=MessageDigest.getInstance("SHA-256").digest(this).joinToString(""){"%02x".format(it)}
private fun String.safeId()=matches(Regex("[a-zA-Z0-9_.:-]{1,160}")) && !contains("..")
private fun String?.label()=this?.takeIf { it.length<=200 && it.none { c->c in "/?=&@%\\\n\r" } }
private val subtitleTypes=setOf("srt","ass","ssa","vtt","ttml")
private val artHttp by lazy {okhttp3.OkHttpClient.Builder().callTimeout(7,java.util.concurrent.TimeUnit.SECONDS)
    .followRedirects(false).retryOnConnectionFailure(false).build()}
private val serial=Semaphore(1)
private val codec=Json {ignoreUnknownKeys=true;encodeDefaults=true}

private fun Context.readLimited(uri:Uri,limit:Int):ByteArray =
    requireNotNull(contentResolver.openInputStream(uri)).use { stream ->
        val out=java.io.ByteArrayOutputStream()
        val buffer=ByteArray(16384)
        while(true) {
            val read=stream.read(buffer)
            if(read<0) break
            require(out.size()+read<=limit)
            out.write(buffer,0,read)
        }
        out.toByteArray()
    }

private class Archive(private val ctx:Context,tree:String) {
    private val root=requireNotNull(DocumentFile.fromTreeUri(ctx,Uri.parse(tree)))
    private var companionDir=root.findFile(".nuvio") ?: root.findFile("Nuvio Assets")
    private val folders by lazy { companionDir?.listFiles().orEmpty().associateBy {it.name}.toMutableMap() }
    private fun folder(name:String,create:Boolean):DocumentFile? {
        if(create && companionDir==null) companionDir=runCatching {root.createDirectory(".nuvio")}.getOrNull()
            ?: root.createDirectory("Nuvio Assets")
        val base=companionDir ?: return null
        val key=name.encodeToByteArray().digest()
        return folders[key] ?: if(create) base.createDirectory(key)?.also {folders[key]=it} else null
    }
    // Immutable content-addressed files. An interrupted write cannot replace the last readable revision.
    private fun put(dir:DocumentFile,bytes:ByteArray,ext:String):String {
        val hash=bytes.digest()
        val name=hash+"."+ext
        val old=dir.findFile(name)
        if(old!=null && old.length()==bytes.size.toLong() && ctx.readLimited(old.uri,bytes.size).digest()==hash) return name
        val doc=requireNotNull(dir.createFile("application/octet-stream",name))
        requireNotNull(ctx.contentResolver.openOutputStream(doc.uri)).use {it.write(bytes)}
        check(ctx.readLimited(doc.uri,bytes.size).digest()==hash)
        return requireNotNull(doc.name).also {require(it.startsWith(hash) && it.endsWith("."+ext))}
    }
    private fun artwork(url:String):String? {
        if(!url.startsWith("https://") || !DownloadQueueCoordinator.networkAllowed(ctx)) return null
        val bucket=folder("artwork",true) ?: return null
        val key=url.encodeToByteArray().digest()
        val previous=bucket.findFile(key+".img")
        if(previous!=null && previous.length() in 1L..2097152L) return previous.name
        val request=okhttp3.Request.Builder().url(url).build()
        val bytes=artHttp.newCall(request).execute().use { response ->
            if(!response.isSuccessful) return null
            val source=requireNotNull(response.body).source()
            if(source.request(2097153)) return null
            source.readByteArray()
        }
        val opts=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
        android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
        if(opts.outWidth !in 1..4096 || opts.outHeight !in 1..4096) return null
        val doc=bucket.createFile("application/octet-stream",key+".img") ?: return null
        requireNotNull(ctx.contentResolver.openOutputStream(doc.uri)).use {it.write(bytes)}
        return doc.name
    }
    fun save(item:DownloadItem,name:String,bytes:Long) {
        val uri=item.localFileUri ?: return
        require(item.parentMetaId.safeId() && item.videoId.safeId() && bytes>0)
        val dir=requireNotNull(folder(name,true))
        val tracks=DownloadSubtitles.localSubtitles(uri).take(192).mapNotNull { track ->
            runCatching {
                val source=Uri.parse(track.url)
                val ext=source.lastPathSegment.orEmpty().substringAfterLast('.').lowercase()
                require(ext in subtitleTypes && source.scheme=="file")
                val body=ctx.readLimited(source,4194304)
                Caption(put(dir,body,ext),track.language.label() ?: "und",track.delayMs)
            }.getOrNull()
        }
        val art=mapOf("poster" to item.poster,"background" to item.background,"episode" to item.episodeThumbnail)
            .mapNotNull {(kind,url)->url?.let {runCatching {artwork(it)}.getOrNull()}?.let {kind to it}}.toMap()
        val record=ArchiveRecord(1,name,bytes,item.parentMetaId,item.videoId,item.parentMetaType,
            item.title.label() ?: return,item.seasonNumber,item.episodeNumber,item.episodeTitle.label(),
            item.createdAtEpochMs,item.providerName.label(),item.streamFormat.label(),item.selectedVideoHeight,
            item.selectedAudioLanguage.label(),item.verifiedMedia,item.offlineSkip?.copy(releaseIdentity=name),tracks,art)
        put(dir,codec.encodeToString(record).encodeToByteArray(),"json")
        Observability.event("portable","saved",metrics=mapOf("tracks" to tracks.size.toLong()))
    }
    fun writePoint(name:String,entry:WatchProgressEntry) {
        val dir=folder(name,false) ?: return
        val data=ResumePoint(1,entry.videoId,entry.lastPositionMs,entry.durationMs,entry.isCompleted,entry.lastUpdatedEpochMs)
        val bytes=codec.encodeToString(data).encodeToByteArray()
        put(dir,bytes,"resume")
    }

    suspend fun recover(file:LocalVideoFileItem,profile:Int,inputs:MutableMap<String,ArchiveJournal>):DownloadItem? {
        if(file.filename.any {it=='/' || it=='\\' || it.isISOControl()} || file.filename.length>255) return null
        val dir=folder(file.filename,false)
        val docs=dir?.listFiles().orEmpty().associateBy {it.name}
        val record=docs.values.filter {it.name?.endsWith(".json")==true}.sortedByDescending {it.lastModified()}
            .take(12).firstNotNullOfOrNull { doc -> runCatching {
                val data=ctx.readLimited(doc.uri,131072)
                require(doc.name?.startsWith(data.digest())==true)
                codec.decodeFromString<ArchiveRecord>(data.decodeToString()).also {
                    require(it.version==1 && it.filename==file.filename && it.bytes==file.sizeBytes &&
                        it.parent.safeId() && it.video.safeId() && it.type in listOf("movie","series","anime","tv") &&
                        it.title.isNotBlank() && it.tracks.size<=192)
                }
            }.getOrNull() }
        if(record==null && docs.isNotEmpty()) return null
        val parent=record?.parent ?: file.resolvedMetaId?.takeIf {it.matches(Regex("tt[0-9]+"))} ?: return null
        val season=if(record!=null) record.season else file.seasonNumber
        val episode=if(record!=null) record.episode else file.episodeNumber
        if(file.sizeBytes<=0 || (record==null && file.isSeries && (season==null || episode==null))) return null
        val type=record?.type ?: if(file.isSeries) "series" else "movie"
        val video=record?.video ?: if(episode==null) parent else "$parent:$season:$episode"
        val kind = localPayload(ctx,Uri.parse(file.uri))
        val id="portable-"+("$profile|$video|"+file.filename+"|"+file.sizeBytes).encodeToByteArray().digest()
        val facts = if (kind.archive) {
            inputs[id]=ArchiveJournal(file.uri,file.sizeBytes,kind.name)
            null
        } else {
            kind.requireVideoInput()
            runCatching {verifyOfflineContainer(ctx,Uri.parse(file.uri))}.getOrNull()
        }
        if (!kind.archive && record==null && facts==null) return null
        val artDir=if(record?.artwork.isNullOrEmpty()) null else folder("artwork",false)
        fun image(role:String):String? {
            val name=record?.artwork?.get(role)?.takeIf { it.matches(Regex("[0-9a-f]{64}[.]img")) } ?: return null
            return artDir?.findFile(name)?.takeIf {it.isFile && it.length() in 1L..2097152L}?.uri?.toString()
        }
        val item=DownloadItem(id=id,contentType=type,parentMetaType=type,parentMetaId=parent,videoId=video,
            title=record?.title ?: file.title,seasonNumber=season,episodeNumber=episode,episodeTitle=record?.episodeTitle ?: file.episodeTitle,
            poster=image("poster") ?: file.posterUrl,background=image("background") ?: file.backgroundUrl,episodeThumbnail=image("episode") ?: file.episodeThumbnailUrl,
            providerName=record?.provider ?: "Imported local media",streamTitle=file.filename,sourceUrl="",
            streamFormat=record?.format,selectedVideoHeight=record?.height,selectedAudioLanguage=record?.audio,
            fileName=id+"."+file.filename.substringAfterLast('.').take(8),localFileUri=file.uri,
            status=if(kind.archive) DownloadStatus.Failed else DownloadStatus.Completed,
            errorMessage=if(kind.archive) "${kind.name} archive · Repair Download" else null,
            downloadedBytes=file.sizeBytes,totalBytes=file.sizeBytes,storedBytes=file.sizeBytes,
            verifiedMedia=record?.facts,createdAtEpochMs=record?.created ?: file.lastModifiedMs,updatedAtEpochMs=file.lastModifiedMs)
        suspend fun copy(uri:Uri,ext:String,language:String,delay:Int?,digest:String?) {
            currentCoroutineContext().ensureActive()
            try {
                require(ext in subtitleTypes)
                val bytes=ctx.readLimited(uri,4194304)
                require(digest==null || digest.startsWith(bytes.digest()))
                DownloadSubtitles.restore(file.uri,video,bytes.digest()+"."+ext,language,delay,bytes.decodeToString(throwOnInvalidSequence=true))
            } catch(e:CancellationException){throw e} catch(_:Exception){Observability.event("portable","subtitle-missing")}
        }
        for(track in record?.tracks.orEmpty()) docs[track.file]?.let {
            copy(it.uri,track.file.substringAfterLast('.'),track.language,track.delay,track.file)
        }
        for(track in file.sidecarSubtitles.take(32)) {
            val uri=Uri.parse(track.uri)
            val ext=DocumentFile.fromSingleUri(ctx,uri)?.name?.substringAfterLast('.')?.lowercase() ?: continue
            copy(uri,ext,track.language,null,null)
        }
        if(record!=null && progressEnabled(ctx,profile)) {
            val point=docs.values.filter {it.name?.endsWith(".resume")==true}.sortedByDescending {it.lastModified()}
                .take(4).firstNotNullOfOrNull {doc->runCatching {
                    val data=ctx.readLimited(doc.uri,4096)
                    require(doc.name==data.digest()+".resume")
                    codec.decodeFromString<ResumePoint>(data.decodeToString()).also {
                        require(it.version==1 && it.video==video && it.duration in 1..604800000L && it.position in 0..it.duration &&
                            it.updated in 1..System.currentTimeMillis()+60000L)
                    }
                }.getOrNull()}
            if(point!=null) withContext(Dispatchers.Main) {
                if(profile==ProfileRepository.activeProfileId) WatchProgressRepository.applyExternalProgress(listOf(
                    WatchProgressEntry(type,parent,type,video,item.title,poster=item.poster,background=item.background,
                        seasonNumber=season,episodeNumber=episode,episodeTitle=item.episodeTitle,episodeThumbnail=item.episodeThumbnail,
                        lastPositionMs=point.position,durationMs=point.duration,lastUpdatedEpochMs=point.updated,isCompleted=point.watched)
                ))
            }
        }
        return item.copy(verifiedMedia=facts ?: item.verifiedMedia,offlineSkip=record?.markers?.takeIf {it.releaseIdentity==file.filename}?.copy(releaseIdentity=item.fileName))
    }
}

class PortableWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result=withContext(Dispatchers.IO) {
        serial.withPermit {
            val row=DownloadsPlatformDownloader.scheduler(applicationContext).store.get(inputData.getString("name").orEmpty())
            if(row==null || row.generation!=inputData.getString("generation") || !row.item.isPlayable) return@withPermit Result.success()
            try {
                val uri=Uri.parse(requireNotNull(row.item.localFileUri))
                val doc=requireNotNull(DocumentFile.fromSingleUri(applicationContext,uri))
                Archive(applicationContext,requireNotNull(row.exportTreeUri)).save(row.item,requireNotNull(doc.name),doc.length())
                Result.success()
            } catch(e:CancellationException){throw e} catch(_:Exception){
                Observability.event("portable","save-failed")
                if(runAttemptCount<2) Result.retry() else Result.failure()
            }
        }
    }
    internal companion object {
        fun schedule(ctx:Context,row:AndroidDownloadTransfer) {
            if(row.exportTreeUri==null || row.item.localFileUri?.startsWith("content:")!=true) return
            runCatching {
                val work=OneTimeWorkRequestBuilder<PortableWorker>().setInputData(workDataOf("name" to row.item.fileName,"generation" to row.generation)).build()
                WorkManager.getInstance(ctx).enqueueUniqueWork("portable-"+row.generation,ExistingWorkPolicy.APPEND_OR_REPLACE,work)
            }.onFailure { Observability.event("portable","schedule-failed") }
        }
    }
}

internal suspend fun recoverFolder(ctx:Context,tree:String,files:List<LocalVideoFileItem>,profile:Int,migrate:Boolean):Int {
    val archive=Archive(ctx,tree)
    val store=DownloadsPlatformDownloader.scheduler(ctx).store
    var restored=0
    val seen=mutableSetOf<String>()
    val ambiguous=files.groupingBy {it.filename}.eachCount().filterValues {it>1}.keys
    // Process generated videos before their retained source archives, including across chunks.
    for(chunk in files.sortedByDescending { "-repaired-" in it.filename }.chunked(16)) {
        val inputs=mutableMapOf<String,ArchiveJournal>()
        currentCoroutineContext().ensureActive()
        if(profile!=ProfileRepository.activeProfileId) break
        val rows=chunk.mapNotNull { file ->
            try {
                if(file.filename in ambiguous) return@mapNotNull null
                val row=archive.recover(file,profile,inputs) ?: return@mapNotNull null
                if(!seen.add(row.id)) return@mapNotNull null
                if(migrate && row.isPlayable && row.providerName=="Imported local media") runCatching {
                    archive.save(row,file.filename,file.sizeBytes)
                }.onFailure {Observability.event("portable","migration-write-failed")}
                row
            } catch(e:CancellationException){throw e} catch(_:Exception){Observability.event("portable","read-failed");null}
        }
        val fresh=withContext(Dispatchers.Main) {
            DownloadsRepository.ensureLoaded()
            val current=DownloadsRepository.uiState.value.items
            rows.filter { row ->
                val superseded = row.id in inputs && (current.asSequence()+rows.asSequence()).any {
                    it.isPlayable && it.videoId==row.videoId && it.parentMetaId==row.parentMetaId &&
                        it.seasonNumber==row.seasonNumber && it.episodeNumber==row.episodeNumber
                }
                !superseded && current.none { it.localFileUri==row.localFileUri }
            }
        }
        if(fresh.isNotEmpty() && profile==ProfileRepository.activeProfileId) {
            val changed=fresh.filter {row->
                val old=store.get(row.fileName)
                if(old==null) true else if(old.ownerProfileId==profile && old.item.id==row.id && old.item.isPlayable &&
                    !AndroidDownloadExport.exists(old.item.localFileUri.orEmpty())) {
                    store.update(row.fileName,old.generation){it.copy(item=row,exportTreeUri=tree,archiveJournal=inputs[row.id])}!=null
                } else false
            }
            store.importQueue(changed,profile,tree,inputs)
            withContext(Dispatchers.Main) {
                if(profile==ProfileRepository.activeProfileId) DownloadsRepository.importRecovered(changed)
            }
            restored+=changed.size
        }
    }
    Observability.event("portable","scan-end",metrics=mapOf("restored" to restored.toLong(),"scanned" to files.size.toLong()))
    return restored
}

@androidx.compose.runtime.Composable
internal actual fun PortableSettings() {
    val ctx=androidx.compose.ui.platform.LocalContext.current.applicationContext
    val profile=ProfileRepository.activeProfileId
    val enabled=androidx.compose.runtime.remember(profile){androidx.compose.runtime.mutableStateOf(progressEnabled(ctx,profile))}
    val status=androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    val state=LocalFolderVideosPlatform.state.collectAsState().value
    androidx.compose.foundation.layout.Column {
        androidx.compose.material3.Text("Portable downloads & recovery")
        RepairActions(null)
        androidx.compose.material3.TextButton({LocalFolderVideosPlatform.registerPortable()}) {androidx.compose.material3.Text("Register existing folder")}
        androidx.compose.material3.TextButton({
            enabled.value=!enabled.value
            ctx.getSharedPreferences("portable",Context.MODE_PRIVATE).edit().putBoolean("progress-$profile",enabled.value).apply()
        }) {androidx.compose.material3.Text(if(enabled.value) "Playback progress shared with folder · Disable" else "Opt in to shared playback progress")}
        for(folder in state.folders) {
            androidx.compose.material3.Text(folder.displayName)
            for(migrate in listOf(false,true)) androidx.compose.material3.TextButton({
                LocalFolderVideosPlatform.restore(folder.treeUri,migrate){ status.value=it }
            },enabled=!state.isScanning) {
                androidx.compose.material3.Text(if(migrate) "Import identified videos and save companions" else "Restore download index")
            }
        }
        if(state.isScanning) androidx.compose.material3.Text("Scanning folders…")
        if(status.value.isNotEmpty()) {
            androidx.compose.material3.Text(status.value)
            if(status.value=="Restoring…") androidx.compose.material3.TextButton({LocalFolderVideosPlatform.stopRestore()}) {
                androidx.compose.material3.Text("Cancel recovery")
            }
        }
    }
}

private fun progressEnabled(ctx:Context,profile:Int)=ctx.getSharedPreferences("portable",Context.MODE_PRIVATE)
    .getBoolean("progress-$profile",false)

internal object PortableProgress {
    private var observer:Job?=null
    @OptIn(FlowPreview::class)
    @Synchronized fun observe(ctx:Context,scheduler:AndroidDownloadScheduler) {
        if(observer?.isActive==true) return
        observer=CoroutineScope(Dispatchers.IO+SupervisorJob()).launch {
            val last=mutableMapOf<String,Long>()
            WatchProgressRepository.uiState.drop(1).debounce(5000).collect { state->
                val profile=ProfileRepository.activeProfileId
                if(!progressEnabled(ctx,profile)) return@collect
                val entry=state.entries.maxByOrNull {it.lastUpdatedEpochMs} ?: return@collect
                if(entry.durationMs<=0 || System.currentTimeMillis()-entry.lastUpdatedEpochMs !in 0L..60000L) return@collect
                val row=scheduler.store.transfers.value.values.singleOrNull {
                    it.ownerProfileId==profile && it.item.isPlayable && it.item.videoId==entry.videoId &&
                        it.item.parentMetaId==entry.parentMetaId
                } ?: return@collect
                val tree=row.exportTreeUri ?: return@collect
                if(entry.lastUpdatedEpochMs-(last[row.generation] ?: 0L)<60000L && !entry.isCompleted) return@collect
                try {
                    val name=DocumentFile.fromSingleUri(ctx,Uri.parse(row.item.localFileUri))?.name ?: return@collect
                    Archive(ctx,tree).writePoint(name,entry)
                    if(last.size>=64) last.clear()
                    last[row.generation]=entry.lastUpdatedEpochMs
                } catch(e:CancellationException){throw e} catch(_:Exception){Observability.event("portable","progress-unavailable")}
            }
        }
    }
}
@androidx.compose.runtime.Composable internal actual fun DownloadRepairActions(item:DownloadItem) = RepairActions(item)
internal actual suspend fun openVerifiedDownload(item:DownloadItem,url:String):String = com.nuvio.app.features.player.ExternalPlayerPlatform.openDownload(item,url).orEmpty()
