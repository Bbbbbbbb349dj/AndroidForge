package com.nuvio.app.core.diagnostics

/** Presets are actual event gates, not labels. Errors/incidents are preserved across filters. */
internal enum class DiagnosticCategory(val label: String) {
    Downloads("Downloads and batches"), CloudStream("CloudStream"), Addons("Add-ons and sources"),
    Playback("Playback"), Assets("Subtitles, audio and skip markers"), Performance("Performance and UI"),
    Memory("Memory"), Network("Network"), Crash("Crash and incidents"), Storage("Storage and database"),
    Metadata("Metadata and catalogues"), Application("Application lifecycle");
    companion object {
        fun of(subsystem: String): DiagnosticCategory = when (subsystem) {
            "downloads", "batch-downloads", "download-recovery", "download-http" -> Downloads
            "cloudstream" -> CloudStream
            "addons", "source-picker" -> Addons
            "playback", "playback-quality", "media3", "vlc", "offline-playback" -> Playback
            "subtitles", "media-assets", "skip-markers" -> Assets
            "performance", "navigation" -> Performance
            "memory" -> Memory
            "network" -> Network
            "incidents", "crashes" -> Crash
            "storage", "database", "file-validation" -> Storage
            "metadata", "local-metadata", "cache" -> Metadata
            else -> Application
        }
    }
}

internal enum class InvestigationPreset(val label: String, val categories: Set<DiagnosticCategory>) {
    Full("Full application investigation", DiagnosticCategory.entries.toSet()),
    Downloads("Download and batch download", setOf(DiagnosticCategory.Downloads, DiagnosticCategory.Assets, DiagnosticCategory.Network, DiagnosticCategory.Storage, DiagnosticCategory.Playback, DiagnosticCategory.Metadata, DiagnosticCategory.Memory)),
    CloudStream("CloudStream compatibility", setOf(DiagnosticCategory.CloudStream, DiagnosticCategory.Addons, DiagnosticCategory.Network, DiagnosticCategory.Metadata, DiagnosticCategory.Memory)),
    Addons("Nuvio add-on", setOf(DiagnosticCategory.Addons, DiagnosticCategory.Network, DiagnosticCategory.Metadata, DiagnosticCategory.CloudStream)),
    Playback("Playback", setOf(DiagnosticCategory.Playback, DiagnosticCategory.Assets, DiagnosticCategory.Network, DiagnosticCategory.Memory, DiagnosticCategory.Performance)),
    Assets("Subtitle and audio", setOf(DiagnosticCategory.Assets, DiagnosticCategory.Playback, DiagnosticCategory.Network, DiagnosticCategory.Storage)),
    Performance("Performance and UI lag", setOf(DiagnosticCategory.Performance, DiagnosticCategory.Memory, DiagnosticCategory.Network, DiagnosticCategory.Application, DiagnosticCategory.Addons)),
    Memory("Memory and OOM", setOf(DiagnosticCategory.Memory, DiagnosticCategory.Performance, DiagnosticCategory.Downloads, DiagnosticCategory.CloudStream)),
    Network("Network", setOf(DiagnosticCategory.Network, DiagnosticCategory.Downloads, DiagnosticCategory.CloudStream, DiagnosticCategory.Addons)),
    Crash("Crash and ANR", setOf(DiagnosticCategory.Crash, DiagnosticCategory.Application, DiagnosticCategory.Memory, DiagnosticCategory.Performance)),
    Storage("Storage and database", setOf(DiagnosticCategory.Storage, DiagnosticCategory.Downloads, DiagnosticCategory.Assets, DiagnosticCategory.Metadata)),
    Metadata("Metadata and catalogue", setOf(DiagnosticCategory.Metadata, DiagnosticCategory.Addons, DiagnosticCategory.CloudStream, DiagnosticCategory.Network));
}

internal enum class InvestigationVerbosity(val label: String) {
    Errors("Errors only"), Basic("Basic"), Detailed("Detailed"), Verbose("Verbose"), Trace("Trace");
    fun accepts(severity: String): Boolean = when (this) {
        Errors -> severity in setOf("ERROR", "WARN", "FATAL")
        Basic -> severity != "TRACE" && severity != "DEBUG"
        Detailed, Verbose -> severity != "TRACE"
        Trace -> true
    }
}
internal data class InvestigationState(
    val id: String = "",
    val active: Boolean = false,
    val paused: Boolean = false,
    val startedAtMs: Long = 0,
    val endedAtMs: Long = 0,
    val preset: InvestigationPreset = InvestigationPreset.Downloads,
    val categories: Set<DiagnosticCategory> = InvestigationPreset.Downloads.categories,
    val verbosity: InvestigationVerbosity = InvestigationVerbosity.Detailed,
    val events: Long = 0,
    val dropped: Long = 0,
    val bytes: Long = 0,
    val hasPrevious: Boolean = false,
    val recovered: Boolean = false,
)

internal enum class InvestigationIncident(val label: String) {
    DownloadFailed("Download failed"), DownloadStuck("Download stuck"), BatchFailed("Batch failed"),
    WrongQuality("Wrong quality"), MissingSubtitles("Missing subtitles"), MissingSkipMarkers("Missing skip markers"),
    OfflineFailed("Offline playback failed"), NoSources("No sources returned"), ExtensionFailed("CloudStream extension failed"),
    UiFrozen("UI froze"), Lag("Application lagged"), Stutter("Playback stuttered"), Crash("Application crashed"), Other("Other problem");
}

/** Only closed schema identifiers and numbers are emitted. The platform pseudonymizes
 * IDs with a private key, never exports URL, file name, raw media/provider ID or credentials. */
internal object DownloadEvidence {
    fun task(id: String): String = Observability.privateId("task", id)
    fun media(id: String): String = Observability.privateId("media", id)
    fun batch(): String = Observability.newOperationId()
    fun event(item: com.nuvio.app.features.downloads.DownloadItem, operation: String,
              metrics: Map<String, Long> = emptyMap(), severity: String = "INFO", code: String? = null,
              subsystem: String = "downloads", parent: String? = null) =
        Observability.event(subsystem, operation, severity, metrics, code, task(item.id), parent ?: item.downloadBatchId)
}
