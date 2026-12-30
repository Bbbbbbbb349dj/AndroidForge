package com.nuvio.app.core.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InvestigationDiagnosticsTest {
    @Test fun presetsActivateRealCategories() {
        assertEquals(12, InvestigationPreset.entries.size)
        assertEquals(DiagnosticCategory.entries.toSet(), InvestigationPreset.Full.categories)
        for (subsystem in listOf("downloads", "batch-downloads", "download-http", "download-recovery", "media-assets", "skip-markers", "offline-playback", "file-validation", "network")) {
            assertTrue(DiagnosticCategory.of(subsystem) in InvestigationPreset.Downloads.categories, subsystem)
        }
        assertFalse(DiagnosticCategory.CloudStream in InvestigationPreset.Assets.categories)
        assertTrue(DiagnosticCategory.CloudStream in InvestigationPreset.CloudStream.categories)
    }

    @Test fun verbosityGatesTraceAndErrors() {
        assertFalse(InvestigationVerbosity.Errors.accepts("INFO"))
        assertTrue(InvestigationVerbosity.Errors.accepts("ERROR"))
        assertFalse(InvestigationVerbosity.Basic.accepts("DEBUG"))
        assertTrue(InvestigationVerbosity.Detailed.accepts("DEBUG"))
        assertFalse(InvestigationVerbosity.Detailed.accepts("TRACE"))
        assertTrue(InvestigationVerbosity.Trace.accepts("TRACE"))
    }

    @Test fun privacyDoesNotAcceptUrlAsCode() {
        assertEquals("unclassified", DiagnosticPrivacy.safeCode("https://host/path?token=secret"))
        assertEquals("unclassified", DiagnosticPrivacy.safeCode("Authorization: Bearer secret"))
        assertEquals("task-created", DiagnosticPrivacy.safeCode("task-created"))
        assertEquals("unclassified", DiagnosticPrivacy.safeCode("x".repeat(101)))
    }
}
