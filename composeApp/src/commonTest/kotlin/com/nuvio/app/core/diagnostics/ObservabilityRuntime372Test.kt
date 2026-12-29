package com.nuvio.app.core.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ObservabilityRuntime372Test {
    @Test fun legacyStageCapturesOperationWithoutMessage() {
        assertEquals("plugin-load-failure", DiagnosticPrivacy.legacyStage("CloudStream plugin-load-failure id=https://secret.example/private?token=secret"))
        assertEquals("cs-load-links-cache-hit", DiagnosticPrivacy.legacyStage("cs-load-links-cache-hit provider=private links=4"))
        assertEquals("legacy-event", DiagnosticPrivacy.legacyStage("personal viewing history"))
    }

    @Test fun legacyMetricsNeverIncludeArbitraryValues() {
        val value = DiagnosticPrivacy.counters("count=12 token=987654 password=secret durationMs=80 title=Secret links=3.5")
        assertEquals(mapOf("count" to 12L, "durationMs" to 80L), value)
        assertFalse(value.toString().contains("987654"))
    }

    @Test fun rejectsUnstructuredCodeValues() {
        assertEquals("unclassified", DiagnosticPrivacy.safeCode("https://user:password@host/path?token=secret"))
        assertEquals("unclassified", DiagnosticPrivacy.safeCode("full name or viewing title"))
        assertEquals("video/avc", DiagnosticPrivacy.safeCode("video/avc"))
        assertEquals("NoClassDefFoundError", DiagnosticPrivacy.safeCode("NoClassDefFoundError"))
    }
}
