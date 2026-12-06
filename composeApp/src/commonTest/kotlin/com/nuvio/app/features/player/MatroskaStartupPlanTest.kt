package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MatroskaStartupPlanTest {
    private fun element(id: Long, body: ByteArray): ByteArray {
        val width = (1..4).first { id ushr (it * 8) == 0L }
        val idBytes = ByteArray(width) { i -> (id ushr ((width - i - 1) * 8)).toByte() }
        require(body.size < 127)
        return idBytes + byteArrayOf((0x80 or body.size).toByte()) + body
    }
    private fun unsigned(id: Long, value: Long): ByteArray = element(id, ByteArray(8) { i -> (value ushr ((7 - i) * 8)).toByte() })
    private fun head(cues: Long = 5_000_000_000L, tracks: Boolean = true): ByteArray {
        val seek = element(0x4DBBL, element(0x53ABL, byteArrayOf(0x1c, 0x53, 0xbb.toByte(), 0x6b)) + unsigned(0x53ACL, cues))
        val body = element(0x114D9B74, seek) + element(0x1549A966, byteArrayOf()) +
            (if (tracks) element(0x1654AE6B, byteArrayOf()) else byteArrayOf()) + element(0x1F43B675, byteArrayOf())
        return (byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67, 0xff.toByte()) + body).copyOf(256)
    }
    @Test fun verifiedTailOffsetIsNotNarrowedAboveFourGiB() {
        val plan = MatroskaStartupPlan.inspect(head(), 6_000_000_000L)!!
        assertEquals(5_000_000_005L, plan.cuesPosition)
    }
    @Test fun missingTracksInlineCuesAndOutOfResourceTargetsPreserveOriginalExtractor() {
        assertNull(MatroskaStartupPlan.inspect(head(tracks = false), 6_000_000_000L))
        assertNull(MatroskaStartupPlan.inspect(head(cues = 50), 6_000_000_000L))
        assertNull(MatroskaStartupPlan.inspect(head(), 4_000_000_000L))
    }
    @Test fun metadataProbeAcceptsTheFullTwelveByteSegmentHeader() {
        val segmentSize = 6_000_000_000L - 12L
        val fileHead = byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67, 1) +
            ByteArray(7) { i -> (segmentSize ushr ((6 - i) * 8)).toByte() } + head().copyOfRange(5, 256)
        var cursor = 0
        val metadata = readMatroskaStartupHead { output, offset, length ->
            fileHead.copyInto(output, offset, cursor, cursor + length)
            cursor += length
        }!!
        assertEquals(5_000_000_012L, MatroskaStartupPlan.inspect(metadata, 6_000_000_000L)!!.cuesPosition)
    }
    @Test fun metadataProbeStopsBeforeAnyClusterPayload() {
        val fileHead = head()
        var cursor = 0
        val metadata = readMatroskaStartupHead { output, offset, length ->
            fileHead.copyInto(output, offset, cursor, cursor + length)
            cursor += length
        }!!
        val plan = MatroskaStartupPlan.inspect(metadata, 6_000_000_000L)!!
        val cluster = MatroskaChapterParser.readElement(metadata, plan.firstCluster)!!
        assertEquals(cluster.dataOffset.toInt(), cursor)
    }
    @Test fun malformedAndUnknownLayoutDoesNotEnableDeferral() {
        assertNull(MatroskaStartupPlan.inspect(byteArrayOf(0), 6_000_000_000L))
        assertNull(MatroskaStartupPlan.inspect(head(cues = Long.MAX_VALUE), Long.MAX_VALUE))
    }
}
