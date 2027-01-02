package com.nuvio.app.features.downloads

import me.zhanghai.android.libarchive.Archive as Native
import me.zhanghai.android.libarchive.ArchiveEntry as Entry
import me.zhanghai.android.libarchive.ArchiveException
import java.io.OutputStream
import java.nio.ByteBuffer

/** Borrow one read-only, whole-file descriptor. Never invoke archive_write_disk or use member paths for output. */
internal class ArchiveReader(
    private val fd:Int, private val outer:Payload, private val compressed:Long,
    private val checkActive:()->Unit
) {
    private inline fun <T> read(block:(Long)->T):T {
        try {
            val reader = Native.readNew()
            try {
                when (outer) {
                    Payload.ZIP -> Native.readSupportFormatZip(reader)
                    Payload.RAR4 -> Native.readSupportFormatRar(reader)
                    Payload.RAR5 -> Native.readSupportFormatRar5(reader)
                    Payload.TAR -> Native.readSupportFormatTar(reader)
                    Payload.SEVEN_Z -> Native.readSupportFormat7zip(reader)
                    Payload.GZIP -> {
                        Native.readSupportFilterGzip(reader)
                        Native.readSupportFormatTar(reader)
                        Native.readSupportFormatRaw(reader)
                    }
                    else -> throw LocalMediaProblem("Unsupported archive")
                }
                Native.readOpenFd(reader,fd,65536L)
                return block(reader)
            } finally { Native.free(reader) }
        } catch (e:ArchiveException) {
            val text = e.message.orEmpty().lowercase()
            throw LocalMediaProblem(if ("encrypt" in text || "passphrase" in text || "password" in text)
                "Password-protected archive" else "Archive unreadable, incomplete or unsupported")
        } catch (_:LinkageError) {
            throw LocalMediaProblem("Archive reader unavailable on this device")
        }
    }

    private fun member(entry:Long,index:Int):VideoMember? {
        if (index>MemberPolicy.MAX_COUNT) throw LocalMediaProblem("Too many archive entries")
        if (Entry.isEncrypted(entry)) throw LocalMediaProblem("Password-protected archive")
        val path = Entry.pathname(entry)?.toString(Charsets.UTF_8) ?: throw LocalMediaProblem("Missing archive name")
        MemberPolicy.checkPath(path)
        if (Entry.filetype(entry)==Entry.AE_IFDIR) return null
        if (Entry.filetype(entry)!=Entry.AE_IFREG || Entry.hardlink(entry)!=null || Entry.symlink(entry)!=null)
            throw LocalMediaProblem("Archive contains unsafe links or special files")
        val size = if (Entry.sizeIsSet(entry)) Entry.size(entry) else -1L
        if (size != -1L) MemberPolicy.limit(size,compressed)
        return VideoMember(index,path,size,Payload.UNKNOWN)
    }

    fun scan(sidecars:MutableList<VideoMember>?=null):List<VideoMember> = read { reader ->
        val rows = mutableListOf<VideoMember>()
        val prefix = ByteBuffer.allocateDirect(Payload.PROBE)
        val bytes = ByteArray(Payload.PROBE)
        var index=0
        var declared=0L
        while (true) {
            checkActive()
            val entry = Native.readNextHeader(reader)
            if (entry==0L) break
            val row = member(entry,++index) ?: continue
            declared += row.size.coerceAtLeast(0)
            MemberPolicy.limit(declared,compressed)
            prefix.clear()
            Native.readData(reader,prefix)
            val n = prefix.position()
            prefix.flip()
            prefix.get(bytes,0,n)
            val kind = Payload.identify(bytes,n)
            if (kind.archive) throw LocalMediaProblem("Nested archive blocked")
            if (kind.mime.isNotEmpty()) rows += row.copy(format=kind)
            else if (row.size in 1L..2097152L && row.path.substringAfterLast('.').lowercase() in
                setOf("vtt","srt","ass","ssa","ttml")) sidecars?.add(row)
            Native.readDataSkip(reader)
        }
        rows
    }

    // Optional matched text only. A second pass never opens a destination named by an entry.
    fun captions(rows:List<VideoMember>,save:(VideoMember,ByteArray)->Unit) = read { reader ->
        val byIndex=rows.associateBy { it.index }
        val buffer=ByteBuffer.allocateDirect(65536)
        var remaining=8L*1024*1024
        for (index in 1..(byIndex.keys.maxOrNull() ?: 0)) {
            checkActive()
            val entry=Native.readNextHeader(reader)
            if (entry==0L) break
            val expected=byIndex[index] ?: continue
            if (member(entry,index)!=expected || expected.size !in 1L..minOf(2097152L,remaining)) continue
            val bytes=ByteArray(expected.size.toInt())
            var offset=0
            while (true) {
                checkActive()
                buffer.clear()
                Native.readData(reader,buffer)
                val n=buffer.position()
                if (n==0) break
                if (offset+n>bytes.size) throw LocalMediaProblem("Caption size mismatch")
                buffer.flip()
                buffer.get(bytes,offset,n)
                offset+=n
            }
            remaining-=offset
            if(offset==bytes.size) save(expected,bytes)
        }
    }

    fun extract(target:VideoMember,out:OutputStream,progress:(Long)->Unit):Long = read { reader ->
        for (index in 1..target.index) {
            checkActive()
            val entry = Native.readNextHeader(reader)
            if (entry==0L) throw LocalMediaProblem("Missing archive member")
            val row = member(entry,index)
            if (index==target.index && row != target.copy(format=Payload.UNKNOWN))
                throw LocalMediaProblem("Archive changed during repair")
        }
        val data = ByteBuffer.allocateDirect(128*1024)
        val bytes = ByteArray(data.capacity())
        var total = 0L
        while (true) {
            checkActive()
            data.clear()
            Native.readData(reader,data)
            val n = data.position()
            if (n==0) break
            total+=n
            MemberPolicy.limit(total,compressed)
            if (target.size>=0 && total>target.size) throw LocalMediaProblem("Archive size mismatch")
            data.flip()
            data.get(bytes,0,n)
            out.write(bytes,0,n)
            progress(total)
        }
        if (total==0L || (target.size>=0 && total!=target.size)) throw LocalMediaProblem("Incomplete archive member")
        total
    }
}
