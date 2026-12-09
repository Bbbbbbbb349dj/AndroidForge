package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.nuvio.app.features.home.MetaPreview

/** One app-owned sheet/navigation handler, with no per-style action implementations. */
internal val LocalPosterQuickActions = staticCompositionLocalOf<((MetaPreview) -> Unit)?> { null }

@Composable
internal fun posterQuickAction(item: MetaPreview, explicit: (() -> Unit)?): (() -> Unit)? {
    val handler = LocalPosterQuickActions.current
    return explicit ?: handler?.let { { it(item) } }
}
