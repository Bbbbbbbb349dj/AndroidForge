package com.nuvio.app.features.player

internal expect suspend fun remuxLocalContainerForRecovery(source: String): String?

internal fun isLocalContainerFailure(source: String, error: String): Boolean =
    (source.startsWith("file:", true) || source.startsWith("content:", true)) &&
        Regex("demux|extractor|container|unrecognized input|unrecognized format|unsupported file format|no suitable extractor", RegexOption.IGNORE_CASE).containsMatchIn(error)

internal expect suspend fun convertLocalMediaForRecovery(source: String): String?

internal fun isLocalCompatibilityFailure(source: String, error: String): Boolean =
    isLocalContainerFailure(source, error) ||
        (source.startsWith("file:", true) || source.startsWith("content:", true)) &&
        Regex("decoder|decode|codec|renderer|first video frame|unsupported format", RegexOption.IGNORE_CASE).containsMatchIn(error)
