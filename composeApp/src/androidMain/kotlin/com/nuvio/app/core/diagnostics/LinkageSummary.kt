package com.nuvio.app.core.diagnostics

// Accept only app class names and JVM method descriptors. ART also prints private APK paths.
private val member = Regex("""(?:[A-Za-z_$][\w$]*|<init>)\((?:\[*(?:[BCDFIJSZ]|L[\w$/]+;))*\)\[*(?:[VBCDFIJSZ]|L[\w$/]+;)""")
private val owner = Regex("""Lcom/nuvio/[\w$/]+;""")

internal fun Throwable.linkageSummary(): String? {
    if (this !is NoSuchMethodError) return null
    val text = message?.take(2048) ?: return null
    val type = owner.findAll(text).firstOrNull { it.range.first == 0 ||
        text[it.range.first - 1].isWhitespace() || text[it.range.first - 1] == '\'' } ?: return null
    val method = member.find(text) ?: return null
    return "Missing method ${type.value}->${method.value}"
}
