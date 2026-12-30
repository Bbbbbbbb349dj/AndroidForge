package com.nuvio.app.features.downloads

import com.nuvio.app.thirdparty.cloudstream.CloudStreamTransfer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CloudStreamResourceBudgetTest {
    @Test fun actualHeapPressureLimitsAdmissions() {
        assertEquals(2, DownloadResourceBudget.activeLimit(0))
        assertEquals(2, DownloadResourceBudget.activeLimit(69))
        assertEquals(1, DownloadResourceBudget.activeLimit(70))
        assertEquals(1, DownloadResourceBudget.activeLimit(84))
        assertEquals(0, DownloadResourceBudget.activeLimit(85))
        assertEquals(0, DownloadResourceBudget.activeLimit(99))
    }

    @Test fun slowHeadRangeMakesProgressWithStrictPendingBudget(): Unit = runBlocking {
        val total = (CloudStreamTransfer.CHUNK_SIZE * 2 + 100L).toInt()
        val bytes = ByteArray(total) { (it % 251).toByte() }
        val ranges = CloudStreamTransfer.streamLazy(0L, total.toLong(), true) { start, end ->
            if (start == 0L) Thread.sleep(300)
            ByteArrayInputStream(bytes, start.toInt(), ((end ?: total.toLong()) - start).toInt())
        }
        var peak = -1L
        val output = ByteArrayOutputStream(total)
        val written = withTimeout(20_000L) {
            CloudStreamTransfer.downloadThing(ranges, output, 0L, parallelConnections = 2,
                onPendingPeak = { peak = it })
        }
        assertEquals(total.toLong(), written)
        assertTrue(peak in 0..CloudStreamTransfer.MAX_PENDING_BYTES)
        assertContentEquals(bytes, output.toByteArray())
    }
}
