package com.nuvio.app.features.downloads
import java.io.*
import java.util.concurrent.CancellationException

fun main() {
    val fixture=File("video.mkv").readBytes()
    for (file in File(".").listFiles()!!.filter{it.extension=="input"}.sortedBy{it.name}) {
        val payload=file.inputStream().use { Payload.probe(it) }
        val field=FileDescriptor::class.java.getDeclaredField("fd").apply { isAccessible=true }
        val before=file.readBytes() // synthetic fixtures only
        var cancel=false
        fun <T> read(block:(ArchiveReader)->T)=file.inputStream().use {
            block(ArchiveReader(field.getInt(it.fd),payload,before.size.toLong()) { if(cancel) throw CancellationException() })
        }
        val reject=file.name.startsWith("bad")
        try {
            val subs=mutableListOf<VideoMember>()
            val rows=read{it.scan(subs)}
            if (file.name=="single.input") {
                check(subs.size==1)
                var caption=""
                read { it.captions(subs){ _,body-> caption=body.decodeToString() } }
                check(caption.endsWith("Test"))
            }
            val row=MemberPolicy.choose(rows,1,2)
            val out=ByteArrayOutputStream()
            read{it.extract(row,out){}}
            check(!reject && out.toByteArray().contentEquals(fixture))
            val repeated=ByteArrayOutputStream()
            read { it.extract(row,repeated){} }
            check(fixture.contentEquals(repeated.toByteArray()))
            val sink=ByteArrayOutputStream()
            try {
                read { it.extract(row,sink){cancel=true} }
                error("No cancellation")
            } catch (_:CancellationException) {}
            println("PASS ${file.name} $payload ${rows.size} exact bytes + cancellation")
        } catch(e:LocalMediaProblem) {
            check(reject) { "Unexpected ${file.name}: ${e.message}" }
            println("PASS ${file.name} $payload ${e.message}")
        }
        check(file.readBytes().contentEquals(before))
    }
}
