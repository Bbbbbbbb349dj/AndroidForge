@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package androidx.media3.extractor.mkv

import androidx.media3.common.ParserException
import com.nuvio.app.features.player.isMatroskaInflateFailure
import java.io.ByteArrayOutputStream
import java.util.zip.DeflaterOutputStream
import org.junit.Assert.*
import org.junit.Test

class MatroskaInflate372Test {
    @Test fun shippedExtractorDistinguishesDamagedAndValidSamples() {
        val extractor = MatroskaZlibSampleDecompressor()
        val raw = "MKV fixture".toByteArray()
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out).use { it.write(raw) }
        val valid = out.toByteArray()
        try {
            val bad = valid.clone()
            bad[bad.lastIndex] = (bad.last().toInt() xor 1).toByte()
            try {
                extractor.decompress(bad, 0, bad.size)
                fail("Expected a checksum error")
            } catch (e: ParserException) {
                assertTrue(isMatroskaInflateFailure(IllegalStateException(e)))
            }
            val data = extractor.decompress(valid, 0, valid.size)
            assertArrayEquals(raw, data.data.copyOf(data.limit()))
            assertFalse(isMatroskaInflateFailure(java.util.zip.DataFormatException("HTTP response")))
        } finally { extractor.release() }
    }
}
