package com.nuvio.app.features.player

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

class SubtitleCacheRepairTest {
    @Test fun copiesSubtitleBytesWithoutChangingEncoding() {
        val bytes = "1\n00:00:01,000 --> 00:00:02,000\nનમસ્તે\n".toByteArray()
        val output = ByteArrayOutputStream()
        copySubtitleBounded(ByteArrayInputStream(bytes), output)
        assertContentEquals(bytes, output.toByteArray())
    }

    @Test fun refusesUnboundedDownloads() {
        val endless = object : InputStream() {
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b.fill(0, off, off + len)
                return len
            }
        }
        val discard = object : java.io.OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off: Int, len: Int) {}
        }
        assertFailsWith<IOException> { copySubtitleBounded(endless, discard) }
    }
}
