package com.nuvio.app.features.player

/** HTTP byte positions are signed 64-bit throughout; overflow/malformed headers fail closed. */
internal object MediaResponseValidation {
    data class ContentRange(val start: Long, val end: Long, val total: Long?) {
        val length: Long get() = end - start + 1L
    }

    private val contentRangePattern = Regex("bytes ([0-9]+)-([0-9]+)/(\\*|[0-9]+)", RegexOption.IGNORE_CASE)
    private val requestRangePattern = Regex("bytes=([0-9]+)-([0-9]*)", RegexOption.IGNORE_CASE)

    fun parseContentRange(value: String?): ContentRange? {
        val match = contentRangePattern.matchEntire(value?.trim() ?: return null) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val totalText = match.groupValues[3]
        val total = if (totalText == "*") null else totalText.toLongOrNull() ?: return null
        // Inclusive length must also fit in Long. A known total must contain the entire range.
        if (end < start || end - start == Long.MAX_VALUE || (total != null && end >= total)) return null
        return ContentRange(start, end, total)
    }

    /** Null means acceptable. Does not convert genuine 4xx/5xx into format/codec errors. */
    fun rangeProblem(
        requestRange: String?,
        status: Int,
        contentRange: String?,
        contentLength: Long?,
        contentEncoding: String?,
    ): String? {
        if (status !in 200..299) return null
        if (contentLength != null && contentLength < 0L) return "Invalid Content-Length"
        val request = requestRange?.let { requestRangePattern.matchEntire(it.trim()) }
        if (requestRange != null && request == null) return "Unsupported or malformed byte range"
        val start = request?.groupValues?.get(1)?.toLongOrNull()
        val endText = request?.groupValues?.get(2).orEmpty()
        val end = endText.takeIf { it.isNotEmpty() }?.toLongOrNull()
        if (request != null && (start == null || (endText.isNotEmpty() && end == null) || (end != null && end < start))) {
            return "Invalid or overflowing requested byte range"
        }
        if (request != null && !contentEncoding.isNullOrBlank() && !contentEncoding.equals("identity", true)) {
            return "Encoded response cannot satisfy byte offsets"
        }
        if (status == 206) {
            val actual = parseContentRange(contentRange) ?: return "Missing or invalid Content-Range"
            if (actual.start != (start ?: 0L)) return "Content-Range starts at the wrong byte"
            if (end != null && actual.end > end) return "Content-Range exceeds requested bytes"
            if (end != null && actual.total != null && actual.end != minOf(end, actual.total - 1L)) {
                return "Content-Range does not cover requested bytes"
            }
            if (end == null && actual.total != null && actual.end != actual.total - 1L) {
                return "Open-ended response does not cover remaining resource"
            }
            if (contentLength != null && contentLength != actual.length) return "Content-Length disagrees with Content-Range"
        } else if (request != null) {
            if (status != 200) return "Unexpected status for byte range"
            if (!contentRange.isNullOrBlank()) return "Unexpected Content-Range on full response"
            // Media3's OkHttpDataSource supports HTTP200 for an open-ended playback request:
            // it skips dataSpec.position bytes before returning any media to the extractor.
            // Rejecting it here breaks resume/seek on sequential-only hosts. Never rewrite
            // 200 to206 or pretend the full body starts at the requested offset.
            // Bounded probes/cache chunks must still fail instead of downloading the whole file.
            if (end != null && (start != 0L || contentLength == null ||
                    (end != Long.MAX_VALUE && contentLength > end + 1L))) {
                return "Server ignored bounded byte range"
            }
        }
        return null
    }

    /** Recognize error documents, not every supported container. MIME alone never rejects media. */
    fun errorDocument(prefix: ByteArray): String? {
        val text = prefix.decodeToString().trimStart('\uFEFF', ' ', '\t', '\r', '\n').lowercase()
        if (text.startsWith("<!doctype html") || text.startsWith("<html") ||
            text.startsWith("<head") || text.startsWith("<body")) return "HTML response instead of media"
        val xmlRoot = if (text.startsWith("<?xml")) text.substringAfter("?>", "").trimStart() else text
        if (Regex("^<(?:[a-z0-9_-]+:)?errors?(?:[\\s>])").containsMatchIn(xmlRoot)) {
            return "XML error response instead of media"
        }
        // Valid MPD and TTML are XML. HLS, VTT, SRT and ASS must not be rejected as text.
        if (Regex("^\\{\\s*\"[^\"]+\"\\s*:").containsMatchIn(text) ||
            Regex("^\\[\\s*\\{\\s*\"").containsMatchIn(text)) return "JSON response instead of media"
        return null
    }
}
