package com.nuvio.app.features.downloads

import androidx.compose.runtime.Composable

@Composable
internal expect fun DiscoveryWork(plan:BatchDownloadPlan, rows:List<RailEpisode>, session:BatchSession, controls:Boolean)
