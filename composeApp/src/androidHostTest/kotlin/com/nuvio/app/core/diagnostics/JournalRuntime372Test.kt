package com.nuvio.app.core.diagnostics

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class JournalRuntime372Test {
    @Test fun ringRotatesAndSurvivesReopen() {
        val dir = Files.createTempDirectory("diagnostic-journal").toFile()
        try {
            DiagnosticJournal(dir, 5, 2).apply { append("one"); append("two") }
            DiagnosticJournal(dir, 5, 2).append("tri")
            assertEquals("tri\n", dir.resolve("events-0.jsonl").readText())
            assertEquals("two\n", dir.resolve("events-1.jsonl").readText())
            assertEquals(2, dir.listFiles()!!.size)
            assertTrue(dir.listFiles()!!.sumOf { it.length() } <= 10)
        } finally { dir.deleteRecursively() }
    }
    @Test fun oversizedRecordRejectedBeforeWrite() {
        val dir = Files.createTempDirectory("diagnostic-journal").toFile()
        try {
            assertFailsWith<IllegalArgumentException> { DiagnosticJournal(dir, 4, 2).append("12345") }
            assertEquals(0, dir.listFiles()!!.size)
        } finally { dir.deleteRecursively() }
    }
}
