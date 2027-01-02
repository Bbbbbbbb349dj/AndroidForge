package com.nuvio.app.features.downloads

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import com.nuvio.app.core.diagnostics.DownloadEvidence
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.util.UUID

@Serializable
internal data class ArchiveJournal(
    val source:String, val size:Long, val format:String,
    val member:Int?=null, val pending:String?=null, val verifiedBytes:Long?=null
)

internal fun localPayload(context:Context,uri:Uri):Payload {
    if (uri.scheme!="content" && uri.scheme!="file") throw LocalMediaProblem("Not a local download")
    return context.contentResolver.openInputStream(uri)?.use { Payload.probe(it) }
        ?: throw LocalMediaProblem("Downloaded file missing or permission revoked")
}


internal fun localProblem(error:Exception):String = when {
    error is LocalMediaProblem -> error.message.orEmpty()
    error is SecurityException -> "Storage permission required. Reauthorize the folder."
    error is java.io.FileNotFoundException -> "File missing or storage unavailable"
    error.message?.contains("ENOSPC")==true -> "Insufficient storage for extraction"
    else -> "Local verification or extraction failed. Original retained."
}

internal object OfflineFinalizer {
    private val writer = Mutex()
    private val scanLock = Mutex()

    private fun <T> archive(context:Context, journal:ArchiveJournal, check:()->Unit,
                                   action:(ArchiveReader)->T):T {
        val afd = context.contentResolver.openAssetFileDescriptor(Uri.parse(journal.source),"r")
            ?: throw LocalMediaProblem("Cannot open archive")
        return afd.use {
            val pfd = it.parcelFileDescriptor
            if (it.startOffset!=0L || pfd.statSize!=journal.size ||
                (it.declaredLength>=0 && it.declaredLength!=journal.size))
                throw LocalMediaProblem("Archive is incomplete or not a seekable whole file")
            Os.lseek(pfd.fileDescriptor,0L,OsConstants.SEEK_SET)
            action(ArchiveReader(pfd.fd,Payload.valueOf(journal.format),journal.size,check))
        }
    }

    suspend fun identify(context:Context, item:DownloadItem, uri:Uri, bytes:Long):ArchiveJournal? {
        val type = localPayload(context,uri)
        DownloadEvidence.event(item,"payload-identified",mapOf("bytes" to bytes),
            code=type.name,subsystem="file-validation")
        if (!type.archive) { type.requireVideoInput(); return null }
        return ArchiveJournal(uri.toString(),bytes,type.name)
    }

    suspend fun candidates(context:Context,journal:ArchiveJournal):List<VideoMember> {
        val job=currentCoroutineContext()
        return writer.withLock { archive(context,journal,{job.ensureActive()}) { it.scan() } }
    }

    suspend fun verify(context:Context,uri:Uri,item:DownloadItem):OfflineMediaFacts =
        scanLock.withLock {
            localPayload(context,uri).requireVideoInput()
            inspectDownloadedTitle(context,uri,item)
        }

    // The input descriptor is never opened writable. Only generated output names are used.
    suspend fun publish(context:Context,store:AndroidDownloadStore,row:AndroidDownloadTransfer,
                        input:ArchiveJournal, choice:Int?=null, progress:(String)->Unit = {}):AndroidDownloadTransfer =
        writer.withLock {
            val item=row.item
            val automatic=item.status==DownloadStatus.Downloading
            val job=currentCoroutineContext()
            val began=SystemClock.elapsedRealtime()
            fun active(current:AndroidDownloadTransfer?) {
                job.ensureActive()
                if (current==null || current.generation!=row.generation || current.item.id!=item.id ||
                    current.item.status!=item.status || current.item.localFileUri!=item.localFileUri)
                    throw CancellationException("Download changed during finalization")
            }
            fun check() = active(store.get(item.fileName))
            fun checkpoint(j:ArchiveJournal) {
                store.update(item.fileName,row.generation) { active(it); it.copy(archiveJournal=j) }
                    ?: throw CancellationException("Stale repair")
            }
            check()
            checkpoint(input)
            progress("Scanning ${input.format} archive")
            val captions=mutableListOf<VideoMember>()
            val members = archive(context,input,::check) { it.scan(captions) }
            val target = MemberPolicy.choose(members,item.seasonNumber,item.episodeNumber,choice ?: input.member)
            DownloadEvidence.event(item,"archive-selection",mapOf("candidates" to members.size.toLong(),
                "entry" to target.index.toLong(),"expectedBytes" to target.size),code=input.format,subsystem="file-validation")
            val folder = row.exportTreeUri?.let {
                AndroidDownloadExport.writableFolder(it) ?: throw LocalMediaProblem("Reauthorize the download folder for writing")
            }
            if (folder==null && input.source.startsWith("content:"))
                throw LocalMediaProblem("Register the original folder before repair")
            val stem = item.fileName.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} ._-]"),"_").take(70)
            val name = "$stem-repaired-${UUID.randomUUID()}.${target.format.extension}"
            val root = File(context.filesDir,"downloads").apply { mkdirs() }
            val resolver=context.contentResolver
            var j=input.copy(member=target.index)
            var output:Uri
            val reusable=input.pending?.takeIf { input.member==target.index && input.verifiedBytes!=null }
            if (reusable!=null) {
                output=Uri.parse(reusable)
            } else {
                val staging = if (folder!=null) {
                    val doc = AndroidDownloadExport.createPartial(folder,name)
                        ?: throw LocalMediaProblem("Cannot create temporary file. Check storage permission and free space.")
                    doc
                } else {
                    val f=File(root,"$name.part")
                    if (!f.createNewFile()) throw IOException("Temporary file conflict")
                    Uri.fromFile(f)
                }
                var keep=false
                try {
                    checkpoint(j.copy(pending=staging.toString(),verifiedBytes=null))
                    val count = resolver.openFileDescriptor(staging,"w")?.use { fd ->
                        val available = runCatching { Os.fstatvfs(fd.fileDescriptor).let { it.f_bavail*it.f_frsize } }.getOrNull()
                        if (available!=null && available < target.size.coerceAtLeast(0)+16L*1024*1024)
                            throw LocalMediaProblem("Insufficient storage. Free space for the extracted video.")
                        var last=0L
                        java.io.FileOutputStream(fd.fileDescriptor).use { out ->
                            archive(context,input,::check) { reader ->
                                reader.extract(target,out) { bytes ->
                                    val now=SystemClock.elapsedRealtime()
                                    if (now-last>=1000) {
                                        last=now
                                        progress("Extracting ${bytes/1048576} MiB" +
                                            if(target.size>0) " / ${target.size/1048576} MiB" else "")
                                    }
                                }.also { out.flush(); fd.fileDescriptor.sync() }
                            }
                        }
                    } ?: throw IOException("Cannot open output")
                    check()
                    if (localPayload(context,staging)!=target.format) throw LocalMediaProblem("Extracted header mismatch")
                    progress("Verifying extracted media")
                    verify(context,staging,item)
                    check()
                    output = if (folder!=null) {
                        try { AndroidDownloadExport.finalizePartial(staging.toString(),name) }
                        catch (e:IOException) {
                            if (!AndroidDownloadExport.exists(staging.toString())) throw e
                            val committed=folder.createFile(target.format.mime,name)
                                ?: throw LocalMediaProblem("Cannot publish video")
                            try {
                                checkpoint(j.copy(pending=committed.uri.toString(),verifiedBytes=null))
                                requireNotNull(resolver.openInputStream(staging)).use { source ->
                                    requireNotNull(resolver.openOutputStream(committed.uri,"w")).use { out ->
                                        val buf=ByteArray(128*1024)
                                        while (true) {
                                            check()
                                            val n=source.read(buf)
                                            if(n<0) break
                                            out.write(buf,0,n)
                                        }
                                    }
                                }
                                committed.uri
                            } catch (failure:Exception) { committed.delete(); throw failure }
                        }
                    } else {
                        val dest=File(root,name)
                        if (dest.exists() || !File(requireNotNull(staging.path)).renameTo(dest))
                            throw LocalMediaProblem("Could not publish the extracted file")
                        Uri.fromFile(dest)
                    }
                    keep=output==staging
                    j=j.copy(pending=output.toString(),verifiedBytes=count)
                    checkpoint(j)
                } finally {
                    if (!keep) runCatching {
                        if (folder==null) File(requireNotNull(staging.path)).delete()
                        else if (AndroidDownloadExport.exists(staging.toString())) AndroidDownloadExport.delete(staging.toString())
                    }
                }
            }
            val size=requireNotNull(j.verifiedBytes)
            if (resolver.openFileDescriptor(output,"r")?.use { it.statSize }!=size ||
                localPayload(context,output)!=target.format) throw LocalMediaProblem("Published file failed validation")
            val facts=if (automatic) verifyDownloadMedia(item) { inspectDownloadedTitle(context,output,item) }
                else verify(context,output,item)
            val source=item.localFileUri ?: File(if(row.isolatedReplacement) File(root,"replacements") else root,item.fileName).toURI().toString()
            try {
                preserveSidecars(source,output.toString(),::check)
            } catch (e:CancellationException) { throw e }
            catch (_:IOException) {
                DownloadEvidence.event(item,"sidecar-copy-incomplete",severity="WARN",subsystem="media-assets")
            }
            check()
            val result=store.update(item.fileName,row.generation) {
                active(it)
                it.copy(archiveJournal=j,partialDocumentUri=null,recoveryEligible=false,
                    subtitlesPending=it.subtitlesPending || (automatic && item.recoveryFilters.saveSubtitles),
                    markersPending=it.markersPending || (automatic && item.recoveryFilters.saveSkipMarkers),
                    item=it.item.copy(localFileUri=output.toString(),status=DownloadStatus.Completed,
                        totalBytes=size,downloadedBytes=size,storedBytes=size,verifiedMedia=facts,
                        errorMessage=null,transferMessage=null,updatedAtEpochMs=System.currentTimeMillis()))
            } ?: throw CancellationException("Transfer removed")
            DownloadEvidence.event(item,"archive-published",mapOf("extractedBytes" to size,
                "transferBytes" to input.size,"elapsedMs" to SystemClock.elapsedRealtime()-began),
                code=target.format.name,subsystem="file-validation")
            if (item.recoveryFilters.saveSubtitles && captions.isNotEmpty()) {
                val base=target.path.substringBeforeLast('.')+"."
                val matches=captions.filter { it.path.startsWith(base,true) &&
                    '/' !in it.path.drop(base.length) }.take(16)
                if (matches.isNotEmpty()) try {
                    val texts=mutableListOf<Pair<VideoMember,ByteArray>>()
                    archive(context,input,{ job.ensureActive() }) { reader ->
                        reader.captions(matches) { entry,body -> texts.add(entry to body) }
                    }
                    for ((entry,bytes) in texts) {
                        job.ensureActive()
                        if (store.get(item.fileName)?.item?.localFileUri!=output.toString()) break
                        val body=runCatching { bytes.decodeToString(throwOnInvalidSequence=true) }.getOrNull() ?: continue
                        val ext=entry.path.substringAfterLast('.').lowercase()
                        if (body.isBlank() || '\u0000' in body || !(body.contains("-->") ||
                            body.contains("Dialogue:",true) || body.contains("<tt",true))) continue
                        val lang=entry.path.drop(base.length).substringBefore('.', "")
                            .takeIf { it.matches(Regex("[A-Za-z]{2,3}")) } ?: "und"
                        val digest=com.nuvio.app.features.cloudstream.sha256Hex(bytes)
                        DownloadSubtitles.restore(output.toString(),item.videoId.ifBlank { item.fileName },
                            "$digest.$ext",lang,null,body)
                    }
                } catch(e:CancellationException) { throw e }
                catch(_:Exception) {
                    DownloadEvidence.event(item,"archive-caption-unavailable",severity="WARN",subsystem="media-assets")
                }
            }
            result
        }

    private fun preserveSidecars(old:String,new:String,check:()->Unit) {
        fun directory(value:String) = if (value.startsWith("content:")) AndroidDownloadExport.subtitleDirectory(value)
            else File(requireNotNull(Uri.parse(value).path)+".subtitles")
        val from=directory(old)
        if (!from.isDirectory) return
        val to=directory(new)
        if (!to.isDirectory && !to.mkdirs()) throw IOException("Cannot preserve subtitle directory")
        from.listFiles()?.forEach { file ->
            check()
            if (file.isFile && file.canonicalFile.parentFile==from.canonicalFile) {
                val dest=File(to,file.name)
                if (!dest.exists()) {
                    val tmp=File.createTempFile("sidecar-", ".part",to)
                    try {
                        file.copyTo(tmp,overwrite=true)
                        if (!tmp.renameTo(dest)) throw IOException("Could not publish sidecar")
                    } finally { tmp.delete() }
                }
            }
        }
    }
}
