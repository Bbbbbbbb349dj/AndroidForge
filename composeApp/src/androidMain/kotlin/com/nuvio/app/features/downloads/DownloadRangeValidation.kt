package com.nuvio.app.features.downloads

import java.io.IOException

private val contentRange = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)

internal fun validatePartialResponse(start: Long, requestedEnd: Long?, header: String?, declaredLength: Long?) {
    val fields = contentRange.matchEntire(header.orEmpty().trim())?.groupValues
        ?: throw IOException("Invalid Content-Range")
    fun number(value: String) = value.toLongOrNull() ?: throw IOException("Invalid range number")
    val first = number(fields[1])
    val last = number(fields[2])
    val total = fields[3].takeUnless { it == "*" }?.let(::number)
    val expectedEnd = requestedEnd?.let { minOf(it, total?.minus(1) ?: it) }
    if (first != start || last < first || last == Long.MAX_VALUE ||
        total != null && last >= total || expectedEnd != null && last != expectedEnd ||
        declaredLength != null && declaredLength != last - first + 1) {
        throw IOException("Source returned the wrong byte range")
    }
}
