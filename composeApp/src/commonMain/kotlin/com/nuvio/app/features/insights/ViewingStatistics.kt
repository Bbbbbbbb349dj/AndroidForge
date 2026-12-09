package com.nuvio.app.features.insights

import kotlinx.datetime.*
import kotlin.time.Instant

internal fun viewingDuration(ms: Long): String {
    val minutes = ms / 60_000
    return "${minutes / 60}h ${minutes % 60}m"
}

internal data class ViewingStatistics(
    val activeMs: Long, val consumedMs: Long, val sessions: Int,
    val movies: Int, val episodes: Int, val completed: Int, val rewatches: Int, val longestStreak: Int,
    val daily: Map<String, Long>, val hours: List<Long>, val heatmap: List<Long>,
    val genres: Map<String, Long>, val languages: Map<String, Long>, val countries: Map<String, Long>,
    val people: Map<String, Long>, val decades: Map<String, Long>, val types: Map<String, Long>,
)

internal fun viewingStatistics(all: List<ViewingBucket>, start: String?, end: String?, zone: TimeZone): ViewingStatistics {
    fun local(epoch: Long) = Instant.fromEpochMilliseconds(epoch).toLocalDateTime(zone)
    val selected = all.filter { b ->
        val date = local(b.firstEpochMs).date.toString()
        (start == null || date >= start) && (end == null || date <= end)
    }
    val sessions = selected.groupBy { it.sessionId }
    val daily = selected.groupBy { local(it.firstEpochMs).date.toString() }.mapValues { (_, bs) -> bs.sumOf { it.activeMs } }.entries.sortedBy { it.key }.associate { it.toPair() }
    val days = daily.keys.map { LocalDate.parse(it).toEpochDays() }.sorted()
    var streak = 0; var longest = 0; var last: Long? = null
    for (day in days) { streak = if (last != null && day.toLong() == last + 1L) streak + 1 else 1; longest = maxOf(longest, streak); last = day.toLong() }
    val completedBefore = mutableSetOf<String>()
    val rewatches = mutableSetOf<String>()
    fun identity(t: ViewedTitle) = "${t.type.lowercase()}\u0000${t.id}\u0000${t.videoId}"
    all.groupBy { it.sessionId }.values.sortedBy { bs -> bs.minOf { it.firstEpochMs } }.forEach { bs ->
        val first = bs.first(); val key = identity(first.title)
        if (key in completedBefore && bs.sumOf { it.activeMs } >= 60_000L) rewatches += first.sessionId
        if (bs.any { it.completed }) completedBefore += key
    }
    fun ranked(values: (ViewedTitle) -> List<String>): Map<String, Long> {
        val result = mutableMapOf<String, Long>()
        selected.forEach { b -> values(b.title).map(String::trim).filter(String::isNotBlank).distinct().forEach { name ->
            result[name] = (result[name] ?: 0L) + b.activeMs
        } }
        return result.entries.sortedByDescending { it.value }.associate { it.toPair() }
    }
    val hours = MutableList(24) { 0L }; val heatmap = MutableList(7 * 24) { 0L }
    selected.forEach { b ->
        val time = local(b.firstEpochMs)
        hours[time.hour] += b.activeMs
        heatmap[(time.dayOfWeek.ordinal * 24) + time.hour] += b.activeMs
    }
    return ViewingStatistics(selected.sumOf { it.activeMs }, selected.sumOf { it.consumedMs }, sessions.size,
        sessions.values.map { it.first().title }.filter { it.episode == null }.map(::identity).distinct().size,
        sessions.values.map { it.first().title }.filter { it.episode != null }.map(::identity).distinct().size,
        sessions.values.count { bs -> bs.any { it.completed } }, sessions.keys.count { it in rewatches }, longest,
        daily, hours, heatmap,
        ranked { it.genres }, ranked { listOfNotNull(it.language) }, ranked { listOfNotNull(it.country) },
        ranked { it.actors + it.directors }, ranked { listOfNotNull(it.year?.let { year -> "${year / 10 * 10}s" }) },
        ranked { listOf(if (it.episode != null) "Episode" else it.type.replaceFirstChar(Char::uppercase)) })
}
