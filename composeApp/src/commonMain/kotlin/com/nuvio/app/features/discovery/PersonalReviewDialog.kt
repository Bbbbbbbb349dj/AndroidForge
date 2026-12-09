package com.nuvio.app.features.discovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.home.MetaPreview

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PersonalReviewDialog(item: MetaPreview, onClose: () -> Unit) {
    val state by DiscoveryRepository.stored.collectAsStateWithLifecycle()
    val error by DiscoveryRepository.lastError.collectAsStateWithLifecycle()
    val saved = state.personalReviews.firstOrNull { discoveryKey(it.title.type, it.title.id) == discoveryKey(item.type, item.id) }
    var rating by remember(item.type, item.id) { mutableStateOf(saved?.rating ?: 0) }
    var review by remember(item.type, item.id) { mutableStateOf(saved?.review.orEmpty()) }
    val title = DiscoveryTitle(item.id, item.type, item.name)
    AlertDialog(onDismissRequest = onClose, title = { Text("Rate ${item.name}") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Personal rating and review · this profile only. Nothing is published to a provider.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..10).forEach { value -> FilterChip(rating == value, { rating = value }, label = { Text(value.toString()) }, modifier = Modifier.heightIn(min = 48.dp)) }
            }
            OutlinedTextField(review, { if (it.length <= 10000) review = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Personal review") }, minLines = 3, maxLines = 8)
            Text("${review.length}/10000", style = MaterialTheme.typography.labelSmall)
            if (saved != null && saved.rating == rating && saved.review == review.trim()) Text("Saved to this profile.")
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (saved != null) TextButton(onClick = { DiscoveryRepository.dispatch { DiscoveryRepository.deletePersonalReview(title) } }) { Text("Delete rating and review") }
        }
    }, confirmButton = {
        TextButton(enabled = rating in 1..10, onClick = { DiscoveryRepository.dispatch { DiscoveryRepository.savePersonalReview(title, rating, review) } }) { Text("Save") }
    }, dismissButton = { TextButton(onClick = onClose) { Text("Done") } })
}
