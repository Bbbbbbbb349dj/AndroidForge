package com.nuvio.app.features.downloads

import java.io.IOException
import java.io.InputStream

internal class LocalMediaProblem(message: String) : IOException(message)

internal enum class Payload(val extension: String = "", val mime: String = "", val archive: Boolean = false) {
    MKV("mkv","video/x-matroska"), WEBM("webm","video/webm"), MP4("mp4","video/mp4"),
    MOV("mov","video/quicktime"), TS("ts","video/mp2t"), AVI("avi","video/x-msvideo"),
    FLV("flv","video/x-flv"), MPEG("mpg","video/mpeg"), OGG("ogv","video/ogg"),
    ZIP(archive=true), RAR4(archive=true), RAR5(archive=true), SEVEN_Z(archive=true),
    TAR(archive=true), GZIP(archive=true), EMPTY, TRUNCATED, ERROR_PAGE, UNKNOWN;

    companion object {
        const val PROBE = 8192
        fun probe(input: InputStream): Payload {
            val bytes = ByteArray(PROBE)
            var n = 0
            while (n < bytes.size) {
                val read = input.read(bytes,n,bytes.size-n)
                if (read <= 0) break
                n += read
            }
            return identify(bytes,n)
        }
        fun identify(b: ByteArray, n: Int = b.size): Payload {
            fun byte(i: Int) = if (i in 0 until n) b[i].toInt() and 255 else -1
            fun at(i: Int, text: String) = i + text.length <= n && text.indices.all { byte(i+it) == text[it].code }
            if (n == 0) return EMPTY
            if (at(0,"PK\u0003\u0004") || at(0,"PK\u0005\u0006") || at(0,"PK\u0007\u0008"))
                return if (n >= 22) ZIP else TRUNCATED
            if (at(0,"Rar!\u001a\u0007")) return when {
                n < 14 -> TRUNCATED
                byte(6)==0 -> RAR4
                byte(6)==1 && byte(7)==0 -> RAR5
                else -> UNKNOWN
            }
            if (at(0,"7z¼¯'\u001c")) return if (n >= 32) SEVEN_Z else TRUNCATED
            if (at(0,"\u001f\u008b\b")) return if (n >= 18) GZIP else TRUNCATED
            if (at(257,"ustar") && n>=512) {
                val check = String(b,148,8,Charsets.US_ASCII).trim(' ','\u0000').toIntOrNull(8)
                return if (check == (0..511).sumOf { if(it in 148..155) 32 else byte(it) }) TAR else TRUNCATED
            }
            if (at(0,"\u001aEß£")) {
                val header = String(b,0,minOf(n,1024),Charsets.ISO_8859_1)
                return when {
                    "webm" in header -> WEBM
                    "matroska" in header -> MKV
                    else -> TRUNCATED
                }
            }
            if (at(4,"ftyp")) return when {
                n < 16 -> TRUNCATED
                at(8,"qt  ") -> MOV
                else -> MP4
            }
            if (at(4,"moov") || at(4,"mdat") || at(4,"wide")) return MOV
            if (at(0,"RIFF") && at(8,"AVI ")) return AVI
            if (at(0,"FLV\u0001")) return FLV
            if (at(0,"OggS\u0000")) return OGG
            if (at(0,"\u0000\u0000\u0001º")) return MPEG
            for (step in listOf(188,192,204)) {
                val i = if(step==192) 4 else 0
                if ((0..2).all { byte(i+it*step)==0x47 }) return TS
            }
            val text = String(b,0,minOf(n,256),Charsets.UTF_8).trimStart { it.isWhitespace() || it=='\ufeff' }
            if (text.firstOrNull() in listOf('<','{','[') ||
                text.startsWith("Access denied",true) || text.startsWith("Unauthorized",true)) return ERROR_PAGE
            return if (n < 16) TRUNCATED else UNKNOWN
        }
    }
}

internal data class VideoMember(val index:Int,val path:String,val size:Long,val format:Payload)
internal object MemberPolicy {
    const val MAX_COUNT = 512
    const val MAX_BYTES = 64L * 1024 * 1024 * 1024
    fun checkPath(path:String) {
        if (path.length !in 1..1024 || ':' in path || '\\' in path || path.any { it.isISOControl() } ||
            path.trimEnd('/').split('/').any { it.isEmpty() || it==".." || it=="." })
            throw LocalMediaProblem("Unsafe archive path")
    }
    fun limit(bytes:Long, compressed:Long) {
        if (bytes < 0 || bytes > MAX_BYTES || compressed <= 0 || bytes > compressed.coerceAtMost(MAX_BYTES)*100L)
            throw LocalMediaProblem("Archive exceeds safe extraction limits")
    }
    private val episode = Regex("""(?i)(?:^|[^a-z0-9])s(\d{1,3})[ ._-]*e(\d{1,4})(?!\d)""")
    fun choose(rows:List<VideoMember>, season:Int?, number:Int?, choice:Int?=null):VideoMember {
        if (rows.isEmpty()) throw LocalMediaProblem("No recognized video in archive")
        if (choice != null) return rows.singleOrNull { it.index==choice }
            ?: throw LocalMediaProblem("Archive changed. Verify again")
        if (season != null && number != null) {
            val matches = rows.filter { row ->
                val m = episode.find(row.path) ?: return@filter false
                m.groupValues[1].toInt()==season && m.groupValues[2].toInt()==number
            }
            matches.singleOrNull()?.let { return it }
            if (rows.size==1 && episode.containsMatchIn(rows.first().path))
                throw LocalMediaProblem("Archive episode does not match this download")
        }
        return rows.singleOrNull() ?: throw LocalMediaProblem("Multiple videos. Choose a member in Repair Download")
    }
}
internal fun Payload.requireVideoInput() {
    if (archive) throw LocalMediaProblem("$name archive. Use Repair Download before playing.")
    when (this) {
        Payload.EMPTY,Payload.TRUNCATED -> throw LocalMediaProblem("Empty or incomplete download")
        Payload.ERROR_PAGE -> throw LocalMediaProblem("Download contains a server response instead of video")
        else -> Unit // Unknown signatures still require a real extractor, including less common containers.
    }
}
