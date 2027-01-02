package com.nuvio.app.features.downloads

import java.io.*
import java.util.zip.*
import org.junit.Test
import kotlin.test.*

class OfflinePayload372Test {
    private fun video(file:String) = requireNotNull(javaClass.getResourceAsStream("/autosync/$file")).use { it.readBytes() }
    private fun zip(vararg entries:Pair<String,ByteArray>):ByteArray {
        val out=ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((path,data) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test fun realHeaders() {
        assertEquals(Payload.MKV,Payload.probe(video("video_srt.mkv").inputStream()))
        assertEquals(Payload.MP4,Payload.probe(video("video_tx3g.mp4").inputStream()))
        assertEquals(Payload.MOV,Payload.probe(video("video_tx3g.mov").inputStream()))
    }
    @Test fun misleadingExtensionAndNoExtension() {
        val bytes=video("video_srt.mkv")
        for (name in listOf("a.mkv","épisode #2.mp4","episode")) {
            val archive=zip(name to bytes,"episode.en.srt" to "caption".toByteArray())
            assertEquals(Payload.ZIP,Payload.probe(archive.inputStream()))
            assertFailsWith<LocalMediaProblem> { Payload.ZIP.requireVideoInput() }
            ZipInputStream(archive.inputStream()).use {
                assertEquals(name,it.nextEntry.name)
                assertEquals(Payload.MKV,Payload.probe(it))
            }
        }
    }
    @Test fun recognizesArchiveFamilies() {
        fun signature(s:String) = Payload.identify(s.toByteArray(Charsets.ISO_8859_1)+ByteArray(40))
        assertEquals(Payload.RAR4,signature("Rar!\u001a\u0007\u0000"))
        assertEquals(Payload.RAR5,signature("Rar!\u001a\u0007\u0001\u0000"))
        assertEquals(Payload.SEVEN_Z,signature("7z¼¯'\u001c"))
        assertEquals(Payload.GZIP,signature("\u001f\u008b\b"))
    }
    @Test fun rejectsNonMedia() {
        listOf("", "PK\u0003\u0004", "   <html>Forbidden", "\ufeff{\"error\":401}","<?xml version='1.0'?>","Access denied")
            .forEach { assertFailsWith<LocalMediaProblem> { Payload.identify(it.toByteArray()).requireVideoInput() } }
    }
    @Test fun rejectsPathsAndOversizedExpansion() {
        for (name in listOf("../e","/root","a/../../b","C:\\temp","folder//name","a\u0000b"))
            assertFailsWith<LocalMediaProblem> { MemberPolicy.checkPath(name) }
        assertFailsWith<LocalMediaProblem> { MemberPolicy.limit(1_000_000,128) }
        assertFailsWith<LocalMediaProblem> { MemberPolicy.limit(Long.MAX_VALUE,Long.MAX_VALUE) }
        MemberPolicy.limit(852772781,852903290)
    }
    @Test fun episodeScopeAndAmbiguity() {
        val all=(1..30).map { VideoMember(it,"Show.S01E${it.toString().padStart(2,'0')}.1080p",400,Payload.MKV) }
        for (i in 1..30) assertEquals(i,MemberPolicy.choose(all,1,i).index)
        assertFailsWith<LocalMediaProblem> { MemberPolicy.choose(all,null,null) }
        assertFailsWith<LocalMediaProblem> { MemberPolicy.choose(all.take(1),2,1) }
        assertFailsWith<LocalMediaProblem> { MemberPolicy.choose(all+all.first(),1,1) }
        assertEquals(2,MemberPolicy.choose(all,null,null,2).index)
    }
    @Test fun boundedProbe() {
        val stream=ByteArrayInputStream(ByteArray(20000))
        Payload.probe(stream)
        assertEquals(20000-Payload.PROBE,stream.available())
    }
}
