package com.nuvio.app.features.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun RecommendationFeedbackDialog(
    item: MetaPreview, reason: String, onDismiss: () -> Unit,
    onFeedback: (RecommendationFeedback) -> Unit, onDetails: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.name) },
        text = {
            Column {
                if (reason.isNotBlank()) Text(reason, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 12.dp))
                listOf(
                    RecommendationFeedback.More to "More like this",
                    RecommendationFeedback.Less to "Less like this",
                    RecommendationFeedback.Hidden to "Not interested",
                    RecommendationFeedback.Watched to "Already watched",
                ).forEach { (feedback, label) ->
                    Text(label, style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth().clickable { onFeedback(feedback) }.padding(vertical = 14.dp))
                }
                Text("More title actions", style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onDetails).padding(vertical = 14.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
