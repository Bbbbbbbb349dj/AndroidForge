package com.nuvio.app.features.downloads

import android.content.Context
import android.net.Uri
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.work.*
import com.nuvio.app.core.diagnostics.DownloadEvidence
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.security.MessageDigest

private data class Report(val profile:Int,val message:String,val id:String?=null,val choices:List<VideoMember> = emptyList())
private val running = MutableStateFlow<Report?>(null)
private fun VideoMember.token() = MessageDigest.getInstance("SHA-256")
    .digest("$index:$size:$path".toByteArray()).joinToString("") { "%02x".format(it) }

class OfflineRepairWorker(ctx:Context,params:WorkerParameters): CoroutineWorker(ctx,params) {
    override suspend fun doWork():Result = withContext(Dispatchers.IO) {
        val profile=inputData.getInt("profile",-1)
        val single=inputData.getString("id")
        val series=inputData.getString("series")
        val repair=inputData.getBoolean("repair",false)
        val choice=inputData.getString("choice")
        val ctx=applicationContext
        val store=DownloadsPlatformDownloader.scheduler(ctx).store
        val rows=store.transfers.value.values.filter {
            it.ownerProfileId==profile && (it.item.status==DownloadStatus.Completed ||
                (it.item.status==DownloadStatus.Failed && it.archiveJournal!=null)) &&
                (single==null || it.item.id==single) && (series==null || it.item.parentMetaId==series)
        }
        var problems=0
        var fixed=0
        var archives=0
        var last="No matching downloads"
        var options=emptyList<VideoMember>()
        try {
            for ((i,row) in rows.withIndex()) {
                ensureActive()
                val item=row.item
                val prefix="${i+1}/${rows.size}"
                fun report(text:String) { running.value=Report(profile,"$prefix · $text") }
                report("Identifying file")
                try {
                    val pending=row.archiveJournal?.takeIf { item.status==DownloadStatus.Failed ||
                        (it.source==item.localFileUri && it.pending!=item.localFileUri) }
                    val uri=Uri.parse(pending?.source ?: item.localFileUri ?: throw LocalMediaProblem("Missing file"))
                    val bytes=ctx.contentResolver.openFileDescriptor(uri,"r")?.use { it.statSize }
                        ?: throw LocalMediaProblem("File missing or storage unavailable")
                    val identified=OfflineFinalizer.identify(ctx,item,uri,bytes)
                    val journal=pending?.takeIf { it.format==identified?.format && it.size==bytes } ?: identified
                    if (journal!=null && pending==null && item.totalBytes!=null && item.totalBytes!=bytes)
                        throw LocalMediaProblem("Archive size changed. Original retained.")
                    if (journal==null) {
                        if (item.status!=DownloadStatus.Completed) throw LocalMediaProblem("Archive source changed")
                        val facts=OfflineFinalizer.verify(ctx,uri,item)
                        val type=localPayload(ctx,uri)
                        last="Verified $type · ${facts.width ?: "?"} × ${facts.height ?: "?"}" +
                            if (item.totalBytes!=null && item.totalBytes!=bytes) " · size changed" else ""
                    } else {
                        archives++
                        last="${journal.format} archive · Repair Download required"
                        if (repair) {
                            val selected = if (single!=null) {
                                val videos=OfflineFinalizer.candidates(ctx,journal)
                                if (choice!=null) videos.singleOrNull { it.token()==choice }?.index
                                    ?: throw LocalMediaProblem("Archive changed. Choose again.")
                                else try {
                                    MemberPolicy.choose(videos,item.seasonNumber,item.episodeNumber).index
                                } catch (e:LocalMediaProblem) { options=videos; throw e }
                            } else null
                            val done=OfflineFinalizer.publish(ctx,store,row,journal,selected,::report)
                            PortableWorker.schedule(ctx,done)
                            withContext(Dispatchers.Main) {
                                if (profile==ProfileRepository.activeProfileId)
                                    DownloadsRepository.onPersistentTransfers(listOf(done.item))
                            }
                            fixed++
                            last="Repaired ${journal.format} · Original retained"
                        }
                    }
                    DownloadEvidence.event(item,"offline-check-complete",mapOf("bytes" to bytes),
                        code=journal?.format ?: "media",subsystem="file-validation")
                } catch (e:CancellationException) {
                    ensureActive()
                    problems++
                    last="Skipped a download changed during repair"
                } catch (e:Exception) {
                    problems++
                    last=localProblem(e)
                    DownloadEvidence.event(item,"offline-check-failed",severity="WARN",
                        code=e.javaClass.simpleName,subsystem="file-validation")
                }
            }
            val result=if (rows.size<=1) last else
                "${rows.size} checked · $archives archives · $fixed repaired · $problems need attention"
            running.value=Report(profile,result,single,options)
            com.nuvio.app.core.diagnostics.Observability.event("offline-playback","repair-summary",
                metrics=mapOf("checked" to rows.size.toLong(),"archives" to archives.toLong(),
                    "repaired" to fixed.toLong(),"unresolved" to problems.toLong()))
            Result.success(workDataOf("report" to result))
        } finally {
            if (!isActive) running.value=Report(profile,"Interrupted. Run repair again to continue.")
        }
    }
}

@Composable
internal fun RepairActions(item:DownloadItem?) {
    val ctx=LocalContext.current.applicationContext
    val profile=ProfileRepository.activeProfileId
    val name="offline-inspection-$profile"
    val manager=remember(ctx){ WorkManager.getInstance(ctx) }
    val info by remember(manager,name) { manager.getWorkInfosForUniqueWorkFlow(name) }.collectAsState(emptyList())
    val state by running.collectAsState()
    val busy=info.any { !it.state.isFinished }
    fun begin(repair:Boolean,series:Boolean=false,choice:String?=null) {
        val request=OneTimeWorkRequestBuilder<OfflineRepairWorker>().setInputData(workDataOf(
            "profile" to profile,"repair" to repair,"choice" to choice,
            "id" to item?.id?.takeUnless { series },"series" to item?.parentMetaId?.takeIf { series }
        )).build()
        manager.enqueueUniqueWork(name,ExistingWorkPolicy.KEEP,request)
    }
    if (busy) {
        TextButton({ manager.cancelUniqueWork(name) }) { Text("Cancel offline check") }
    } else {
        TextButton({begin(false)}) { Text(if(item==null) "Verify All Downloads" else "Verify Download") }
        TextButton({begin(true)}) { Text(if(item==null) "Repair Existing Downloads" else "Repair Download") }
        if (item?.episodeNumber!=null && item.parentMetaId.isNotBlank())
            TextButton({begin(true,true)}) { Text("Repair downloaded series") }
    }
    val report=state?.takeIf { it.profile==profile }
    val summary=report?.message ?: info.firstOrNull()?.outputData?.getString("report")
    if (summary!=null && (item==null || busy || report?.id==item.id)) Text(summary)
    if (!busy && item!=null && report?.id==item.id && report.choices.isNotEmpty()) {
        var page by remember(report) { mutableStateOf(0) }
        report.choices.drop(page).take(5).forEach { row ->
            TextButton({begin(true,choice=row.token())}) {
                Text("#${row.index} · ${row.path.substringAfterLast('/').take(120)} · ${row.format}")
            }
        }
        if(page>0) TextButton({page-=5}) { Text("Previous") }
        if(page+5<report.choices.size) TextButton({page+=5}) { Text("Next") }
    }
}
