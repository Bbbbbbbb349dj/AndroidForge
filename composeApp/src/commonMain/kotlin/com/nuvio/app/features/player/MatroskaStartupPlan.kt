package com.nuvio.app.features.player

/** Conservative eligibility check. Unusual layouts keep the original extractor and seeking path. */
internal data class MatroskaStartupPlan(val firstCluster: Long, val cuesPosition: Long) {
    companion object {
        private const val INFO = 0x1549A966L
        private const val TRACKS = 0x1654AE6BL
        private const val CUES = 0x1C53BB6BL

        fun inspect(head: ByteArray, resourceLength: Long): MatroskaStartupPlan? {
            if (resourceLength <= head.size) return null
            val layout = MatroskaChapterParser.topLevelLayout(head) ?: return null
            val seekHeadPosition = layout.seekHeadPosition ?: return null
            val seekHead = MatroskaChapterParser.readElement(head, seekHeadPosition) ?: return null
            val seekEnd = seekHead.end?.takeIf { it <= head.size && it > seekHeadPosition } ?: return null
            val positions = MatroskaChapterParser.seekHeadPositions(head.copyOfRange(seekHeadPosition.toInt(), seekEnd.toInt()))
            val relativeCues = positions[CUES]?.takeIf { it >= 0L } ?: return null
            if (relativeCues > Long.MAX_VALUE - layout.segmentDataStart) return null
            val cues = relativeCues + layout.segmentDataStart
            if (cues < head.size || cues >= resourceLength || (layout.segmentEnd != null && cues >= layout.segmentEnd)) return null
            var position = layout.segmentDataStart
            var info = false
            var tracks = false
            while (position < head.size) {
                val element = MatroskaChapterParser.readElement(head, position) ?: return null
                when (element.id) {
                    INFO -> info = true
                    TRACKS -> tracks = true
                    MatroskaChapterParser.ID_CLUSTER -> return if (info && tracks && cues > position)
                        MatroskaStartupPlan(position, cues) else null
                }
                position = element.end?.takeIf { it > position && it <= head.size } ?: return null
            }
            return null
        }
    }
}
