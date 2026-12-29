package com.lagradost.cloudstream3.ui.settings.extensions

import kotlinx.serialization.Serializable

/** Binary-compatible repository descriptor used by a few CloudStream plugins. */
@Serializable
data class RepositoryData(
    val iconUrl: String?,
    val name: String,
    val url: String,
) {
    constructor(name: String, url: String) : this(null, name, url)
}
