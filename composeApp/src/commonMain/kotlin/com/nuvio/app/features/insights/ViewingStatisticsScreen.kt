package com.nuvio.app.features.insights

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.LocalInterfaceStyle
import com.nuvio.app.core.ui.layout
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.*
import kotlin.time.Clock

@Composable
internal fun RecordedViewingCard() {
    val profile by ProfileRepository.state.collectAsStateWithLifecycle()
    LaunchedEffect(profile) { ViewingRepository.loadActiveProfile() }
    val buckets by ViewingRepository.buckets.collectAsStateWithLifecycle()
    val error by ViewingRepository.error.collectAsStateWithLifecycle()
    var show by remember { mutableStateOf(false) }
    Surface(onClick = { show = true }, shape = RoundedCornerShape(LocalInterfaceStyle.current.layout().cardRadius.dp),
        color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("RECORDED WATCH TIME", style = MaterialTheme.typography.labelMedium)
            Text(viewingDuration(buckets.sumOf { it.activeMs }), style = MaterialTheme.typography.headlineLarge)
            Text(if (error != null) "Storage needs attention — tap to retry" else if (buckets.isEmpty())
                "No recorded sessions yet. Playback recorded from this version onwards." else "Actual active playback · View statistics",
                style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (show) ViewingStatisticsScreen { show = false }
}

@Composable
private fun ViewingStatisticsScreen(onClose: () -> Unit) {
    val buckets by ViewingRepository.buckets.collectAsStateWithLifecycle()
    val error by ViewingRepository.error.collectAsStateWithLifecycle()
    var period by remember { mutableStateOf("Week") }
    var tab by remember { mutableStateOf("Activity") }
    var from by remember { mutableStateOf(Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()) }
    var until by remember { mutableStateOf(from) }
    val zone = TimeZone.currentSystemDefault()
    val today = Clock.System.now().toLocalDateTime(zone).date
    val start = when (period) {
        "Week" -> today.minus(6, DateTimeUnit.DAY).toString()
        "Month" -> today.minus(1, DateTimeUnit.MONTH).toString()
        "Year" -> today.minus(1, DateTimeUnit.YEAR).toString()
        "Custom" -> from
        else -> null
    }
    val end = if (period == "Custom") until else today.toString()
    val valid = (start == null || runCatching { LocalDate.parse(start) }.isSuccess) &&
        runCatching { LocalDate.parse(end) }.isSuccess && (start == null || start <= end)
    val stats by produceState<ViewingStatistics?>(null, buckets, start, end, zone) {
        value = null
        if (valid) value = withContext(Dispatchers.Default) { viewingStatistics(buckets, start, end, zone) }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            LazyColumn(Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
                contentPadding = PaddingValues(LocalInterfaceStyle.current.layout().pageInset.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Statistics", Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge)
                        TextButton(onClick = onClose) { Text("Back") }
                    }
                }
                item { Choices(listOf("Week", "Month", "Year", "All time", "Custom"), period) { period = it } }
                if (period == "Custom") item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(from, { from = it }, label = { Text("From · YYYY-MM-DD") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(until, { until = it }, label = { Text("Until · YYYY-MM-DD") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        if (!valid) Text("Enter valid dates with the end on or after the start.", color = MaterialTheme.colorScheme.error)
                    }
                }
                item { Choices(listOf("Activity", "Taste", "Habits"), tab) { tab = it } }
                item { Text("Actual active playback only. Pauses, buffering, seeks, extras and private viewing are excluded. Historic estimates are not added.", style = MaterialTheme.typography.bodySmall) }
                error?.let { message -> item {
                    Text(message, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = ViewingRepository::loadActiveProfile) { Text("Retry storage") }
                } }
                val data = stats
                if (valid && data == null) item { CircularProgressIndicator() }
                if (data != null && data.sessions == 0) item {
                    Panel { Text("No recorded viewing in this period", style = MaterialTheme.typography.titleLarge)
                        Text("Watch a title outside private mode to start recording. Imported history remains a separate estimate.") }
                }
                if (data != null && data.sessions > 0) when (tab) {
                    "Activity" -> {
                        item { Panel {
                            Text("RECORDED WATCH TIME", style = MaterialTheme.typography.labelMedium)
                            Text(viewingDuration(data.activeMs), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
                            Text("Media consumed: ${viewingDuration(data.consumedMs)} · distinct from elapsed time", style = MaterialTheme.typography.bodySmall)
                            Bars(data.daily.values.toList(), "Daily active time: " + data.daily.entries.joinToString { "${it.key}: ${viewingDuration(it.value)}" })
                            Text("${data.daily.keys.firstOrNull()} — ${data.daily.keys.lastOrNull()}", style = MaterialTheme.typography.labelSmall)
                        } }
                        item { Panel {
                            Metric("Sessions", data.sessions.toString()); Metric("Average session", viewingDuration(data.activeMs / data.sessions))
                            Metric("Movies / episodes", "${data.movies} / ${data.episodes}")
                            Metric("Completed sessions", data.completed.toString()); Metric("Rewatch sessions", data.rewatches.toString())
                            Metric("Longest viewing streak", "${data.longestStreak} days")
                            Text("Completion = observed progress ≥90%. Rewatch = ≥1 active minute in a later session after a recorded completion.", style = MaterialTheme.typography.bodySmall)
                        } }
                        item { Ranking("By content type", data.types) }
                    }
                    "Taste" -> {
                        item { Ranking("Favourite genres", data.genres) }
                        item { Ranking("Languages", data.languages) }
                        item { Ranking("Actors and directors", data.people) }
                        item { Ranking("Countries", data.countries) }
                        item { Text("Rankings use reported metadata and active time; missing attributes are omitted. A title may contribute to several genres or people.", style = MaterialTheme.typography.bodySmall) }
                    }
                    else -> {
                        item { Text("When you watch", style = MaterialTheme.typography.titleLarge) }
                        item { Panel {
                            val accent = MaterialTheme.colorScheme.primary
                            val muted = MaterialTheme.colorScheme.surfaceVariant
                            val max = data.heatmap.maxOrNull()?.coerceAtLeast(1L) ?: 1L
                            Canvas(Modifier.fillMaxWidth().height(180.dp).semantics {
                                contentDescription = "Viewing heatmap Monday through Sunday. " + data.hours.mapIndexed { i, ms -> "$i:00 ${viewingDuration(ms)}" }.joinToString()
                            }) {
                                val w = size.width / 24; val h = size.height / 7
                                data.heatmap.forEachIndexed { i, ms -> drawRoundRect(
                                    if (ms == 0L) muted else accent.copy(alpha = (.25f + .75f * ms / max).coerceIn(0f, 1f)),
                                    Offset(i % 24 * w, i / 24 * h), Size((w - 2.dp.toPx()).coerceAtLeast(1f), h - 3.dp.toPx())) }
                            }
                            Text("12 AM                    12 PM                    11 PM", style = MaterialTheme.typography.labelSmall)
                            Text("Rows: Mon–Sun · ${zone.id}", style = MaterialTheme.typography.bodySmall)
                        } }
                        item { Ranking("Release decades", data.decades) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(options: List<String>, value: String, onChange: (String) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp)) {
        FlowRow(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEach { option ->
                FilterChip(option == value, { onChange(option) }, label = { Text(option) }, modifier = Modifier.heightIn(min = 48.dp))
            }
        }
    }
}
@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(LocalInterfaceStyle.current.layout().cardRadius.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}
@Composable
private fun Metric(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(label, Modifier.weight(1f)); Text(value) }
}
@Composable
private fun Ranking(title: String, values: Map<String, Long>) {
    Panel {
        Text(title, style = MaterialTheme.typography.titleLarge)
        if (values.isEmpty()) Text("No reported metadata in this period.")
        val total = values.values.sum().coerceAtLeast(1L)
        values.entries.take(12).forEach { (name, ms) ->
            Metric(name, "${ms * 100 / total}%")
            LinearProgressIndicator(progress = { ms.toFloat() / total }, modifier = Modifier.fillMaxWidth())
        }
    }
}
@Composable
private fun Bars(values: List<Long>, description: String) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(110.dp).semantics { contentDescription = description }) {
        val max = values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
        val w = size.width / values.size.coerceAtLeast(1)
        values.forEachIndexed { i, ms ->
            val height = size.height * ms / max
            drawRect(color, Offset(i * w, size.height - height), Size((w - 2.dp.toPx()).coerceAtLeast(1f), height))
        }
    }
}
