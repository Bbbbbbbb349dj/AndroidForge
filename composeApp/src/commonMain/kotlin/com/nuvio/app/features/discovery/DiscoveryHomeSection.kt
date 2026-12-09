package com.nuvio.app.features.discovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioShelfSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.HomePosterCard

/** Opt-in addition only; the user's existing catalogues/order remain untouched. */
@Composable
internal fun DiscoveryHomeSection(sectionPadding: Dp, onPosterClick: ((MetaPreview) -> Unit)?) {
    val state by DiscoveryRepository.uiState.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf("For You" to state.recommendations, "Hidden Gems For You" to state.hiddenGems).forEach { (title, recommendations) ->
            if (recommendations.isNotEmpty()) NuvioShelfSection(title = title, entries = recommendations.take(20),
                headerHorizontalPadding = sectionPadding,
                rowContentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = sectionPadding),
                key = { discoveryKey(it.item.type, it.item.id) }) { rec ->
                Column(Modifier.width(148.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HomePosterCard(rec.item, onClick = onPosterClick?.let { { it(rec.item) } })
                    Text(rec.reasons.take(2).joinToString(". "), style = MaterialTheme.typography.bodySmall, maxLines = 3)
                }
            }
        }
    }
}
