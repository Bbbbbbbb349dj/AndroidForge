package com.nuvio.app.core.diagnostics

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal actual object Observability {
    actual val supported = false
    actual val mode: StateFlow<RecordingMode> = MutableStateFlow(RecordingMode.Standard)
    actual val sessionActive: StateFlow<Boolean> = MutableStateFlow(false)
    actual val liveSample: StateFlow<DiagnosticLiveSample?> = MutableStateFlow(null)
    actual val overlayEnabled: StateFlow<Boolean> = MutableStateFlow(false)
    actual fun setOverlayEnabled(enabled: Boolean) = Unit
    actual fun setMode(mode: RecordingMode) = Unit
    actual fun startSession() = Unit
    actual fun stopSession() = Unit
    actual fun markIssue() = Unit
    actual fun event(subsystem: String, operation: String, severity: String, metrics: Map<String, Long>, code: String?, correlation: String?) = Unit
    actual suspend fun exportAndShare() = false
    actual suspend fun runSelfChecks() = "Unavailable on iOS"
}
