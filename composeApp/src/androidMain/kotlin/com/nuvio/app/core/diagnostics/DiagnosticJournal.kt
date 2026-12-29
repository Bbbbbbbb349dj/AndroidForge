package com.nuvio.app.core.diagnostics

import java.io.File

/** Single-writer disk ring; rejects oversized records instead of exceeding the configured cap. */
internal class DiagnosticJournal(private val directory: File, private val maxBytes: Long, private val slots: Int) {
    init { require(maxBytes > 0 && slots > 0) }
    fun append(line: String) {
        val bytes = (line + "\n").toByteArray(Charsets.UTF_8)
        require(bytes.size <= maxBytes)
        val current = File(directory, "events-0.jsonl")
        if (current.length() + bytes.size > maxBytes) {
            val last = File(directory, "events-${slots - 1}.jsonl")
            check(!last.exists() || last.delete())
            for (i in slots - 2 downTo 0) {
                val from = File(directory, "events-$i.jsonl")
                if (from.exists()) check(from.renameTo(File(directory, "events-${i + 1}.jsonl")))
            }
        }
        current.appendBytes(bytes)
    }
}
