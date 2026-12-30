package com.nuvio.app.core.diagnostics

import kotlinx.coroutines.flow.StateFlow

internal enum class RecordingMode { Standard, Debug, DeepProfiling, AutomatedQa }

/**
 * Only schema-controlled fields belong in durable logs. Never pass URLs, titles, headers,
 * subtitle text, filenames or exception messages. Unstructured legacy logging is reduced
 * to a stage/level and allowlisted counters instead of being persisted verbatim.
 */
internal object DiagnosticPrivacy {
    private val numericFields = Regex("""\b(count|providers|results|successful|episodes|links|durationMs|timeoutMs|dataLength|page|groups|elapsedMs|initMs|width|height|channels|sampleRate|droppedFrames|intervalMs|totalBytes|loadTimeMs)=(-?\d{1,15})(?![\w.])""")
    private val stages = Regex("""^(?:CloudStream )?((?:cs-)?(?:plugin|native-repository|repository|repo|provider|mainpage|search|load)[a-z-]{0,60})(?=\s|$)""")
    fun legacyStage(message: String): String = stages.find(message)?.groupValues?.get(1) ?: "legacy-event"
    fun counters(message: String): Map<String, Long> = numericFields.findAll(message.take(2048))
        .mapNotNull { m -> m.groupValues[2].toLongOrNull()?.let { m.groupValues[1] to it } }.toMap()
    fun safeCode(code: String): String = code.takeIf { it.length <= 100 && (it.matches(Regex("[A-Za-z0-9_.-]+")) || it.matches(Regex("(?:video|audio|text|application)/[A-Za-z0-9_.+-]+"))) } ?: "unclassified"
}

internal data class DiagnosticLiveSample(
    val frames: Long, val jankyFrames: Long, val frozenFrames: Long, val averageFrameMs: Double?,
    val processCpuPercent: Double?, val heapMb: Long, val pssMb: Long?, val heartbeatAgeMs: Long,
)

internal expect object Observability {
    val supported: Boolean
    val mode: StateFlow<RecordingMode>
    val sessionActive: StateFlow<Boolean>
    val liveSample: StateFlow<DiagnosticLiveSample?>
    val investigation: StateFlow<InvestigationState>
    fun setPreset(preset: InvestigationPreset)
    fun setCategory(category: DiagnosticCategory, enabled: Boolean)
    fun setVerbosity(verbosity: InvestigationVerbosity)
    fun pauseSession(paused: Boolean)
    fun markIncident(incident: InvestigationIncident)
    fun privateId(kind: String, raw: String): String
    fun newOperationId(): String
    suspend fun clearInvestigation(): Boolean
    fun resetInvestigation()
    val overlayEnabled: StateFlow<Boolean>
    fun setOverlayEnabled(enabled: Boolean)
    fun setMode(mode: RecordingMode)
    fun startSession()
    fun stopSession()
    fun markIssue()
    fun event(subsystem: String, operation: String, severity: String = "INFO", metrics: Map<String, Long> = emptyMap(), code: String? = null, correlation: String? = null, parent: String? = null)
    suspend fun exportAndShare(previous: Boolean = false): Boolean
    suspend fun runSelfChecks(): String
}
