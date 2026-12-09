package com.nuvio.app.features.collection

import com.nuvio.app.features.discovery.DiscoveryFacts
import com.nuvio.app.features.discovery.discoveryKey
import com.nuvio.app.features.home.MetaPreview
import kotlinx.serialization.Serializable

@Serializable
data class FolderTitleRef(val id: String, val type: String) {
    internal val key: String get() = discoveryKey(type, id)
}

@Serializable
enum class SmartFolderField(val label: String) {
    TYPE("Content type / anime"), GENRE("Genre"), YEAR("Release year"), RELEASE_DATE("Release date (YYYY-MM-DD)"),
    RATING("Reported IMDb rating"), RUNTIME("Runtime in minutes"), LANGUAGE("Language"), COUNTRY("Country"),
    ACTOR("Cast member"), DIRECTOR("Director"), MEMBERSHIP("Library list key"), WATCHED("Completed (true/false)"),
    POPULARITY("Reported popularity"), VOTES("Reported vote count"), CATALOGUE("Catalogue ID"), PLATFORM("Network/platform metadata")
}

@Serializable
enum class SmartFolderOperator(val label: String) { EQUALS("equals"), NOT_EQUALS("does not equal"), CONTAINS("contains"), AT_LEAST("at least / after"), AT_MOST("at most / before") }

@Serializable
data class SmartFolderCondition(val field: SmartFolderField = SmartFolderField.GENRE,
    val operator: SmartFolderOperator = SmartFolderOperator.EQUALS, val value: String = "") {
    fun validationError(): String? {
        val text = value.trim()
        if (text.isEmpty()) return "Enter a value for ${field.label}."
        if (field == SmartFolderField.WATCHED && operator !in setOf(SmartFolderOperator.EQUALS, SmartFolderOperator.NOT_EQUALS)) return "Choose equals or does not equal for completed status."
        if (field in setOf(SmartFolderField.YEAR, SmartFolderField.RATING, SmartFolderField.RUNTIME, SmartFolderField.POPULARITY, SmartFolderField.VOTES, SmartFolderField.RELEASE_DATE) && operator == SmartFolderOperator.CONTAINS) return "Choose a numeric or date comparison."
        return when (field) {
            SmartFolderField.YEAR, SmartFolderField.RATING, SmartFolderField.RUNTIME, SmartFolderField.POPULARITY, SmartFolderField.VOTES ->
                if (text.toDoubleOrNull()?.isFinite() != true) "${field.label} requires a finite number." else if (field == SmartFolderField.RATING && text.toDouble() !in 0.0..10.0) "Rating must be between 0 and 10." else null
            SmartFolderField.WATCHED -> if (text.lowercase() !in setOf("true", "false")) "Completed requires true or false." else null
            SmartFolderField.RELEASE_DATE -> if (!isFolderDate(text)) "Use a valid release date in YYYY-MM-DD format." else null
            else -> if (operator in setOf(SmartFolderOperator.AT_LEAST, SmartFolderOperator.AT_MOST)) "Choose equals, does not equal or contains for text metadata." else null
        }
    }
}

@Serializable
enum class SmartFolderSort(val label: String) { TITLE("Title A–Z"), RATING("Highest rating"), YEAR("Newest release year"), RUNTIME("Shortest runtime"), POPULARITY("Highest reported popularity"), SAVED("Recently saved") }

@Serializable
data class SmartFolderRules(val matchAll: Boolean = true, val conditions: List<SmartFolderCondition> = emptyList(),
    val sort: SmartFolderSort = SmartFolderSort.TITLE, val limit: Int = 200) {
    fun validationError(): String? = when {
        conditions.isEmpty() -> "Add at least one rule."
        conditions.size > 32 -> "Use at most 32 rules."
        limit !in 1..1000 -> "Result limit must be between 1 and 1000."
        else -> conditions.firstNotNullOfOrNull { it.validationError() }
    }
}

internal data class SmartFolderCandidate(val item: MetaPreview, val facts: DiscoveryFacts, val watched: Boolean?,
    val memberships: Set<String>, val catalogues: Set<String>, val savedAt: Long = 0L)

/** Missing facts never satisfy a condition, including NOT_EQUALS. No inferred ratings/runtime/platforms. */
internal fun SmartFolderCondition.matches(candidate: SmartFolderCandidate): Boolean {
    if (validationError() != null) return false
    val f = candidate.facts
    val expected = value.trim().lowercase()
    fun text(values: kotlin.collections.Collection<String>): Boolean {
        val known = values.map { it.trim().lowercase() }.filter(String::isNotEmpty)
        if (known.isEmpty()) return false
        return when (operator) {
            SmartFolderOperator.EQUALS -> expected in known
            SmartFolderOperator.NOT_EQUALS -> expected !in known
            SmartFolderOperator.CONTAINS -> known.any { expected in it }
            else -> false
        }
    }
    fun number(number: Double?): Boolean {
        if (number == null || !number.isFinite()) return false
        val expectedNumber = expected.toDoubleOrNull() ?: return false
        return when (operator) {
            SmartFolderOperator.EQUALS -> number == expectedNumber
            SmartFolderOperator.NOT_EQUALS -> number != expectedNumber
            SmartFolderOperator.AT_LEAST -> number >= expectedNumber
            SmartFolderOperator.AT_MOST -> number <= expectedNumber
            SmartFolderOperator.CONTAINS -> false
        }
    }
    return when (field) {
        SmartFolderField.TYPE -> text(buildSet {
            add(candidate.item.type)
            if (candidate.item.type.equals("anime", true) || f.genres.any { it.equals("anime", true) } ||
                candidate.item.id.substringBefore(':').lowercase() in setOf("kitsu", "mal", "anilist")) add("anime")
        })
        SmartFolderField.GENRE -> text(f.genres)
        SmartFolderField.YEAR -> number(f.year?.toDouble())
        SmartFolderField.RATING -> number(f.rating)
        SmartFolderField.RUNTIME -> number(f.runtimeMinutes?.toDouble())
        SmartFolderField.POPULARITY -> number(f.popularity)
        SmartFolderField.VOTES -> number(f.voteCount?.toDouble())
        SmartFolderField.LANGUAGE -> text(listOfNotNull(f.language))
        SmartFolderField.COUNTRY -> text(f.country?.split(',').orEmpty())
        SmartFolderField.ACTOR -> text(f.actors)
        SmartFolderField.DIRECTOR -> text(f.directors)
        SmartFolderField.MEMBERSHIP -> text(candidate.memberships)
        SmartFolderField.CATALOGUE -> text(candidate.catalogues)
        SmartFolderField.PLATFORM -> text(f.platforms)
        SmartFolderField.WATCHED -> text(listOfNotNull(candidate.watched?.toString()))
        SmartFolderField.RELEASE_DATE -> {
            val date = candidate.item.rawReleaseDate?.take(10)?.takeIf { isFolderDate(it) } ?: return false
            when (operator) {
                SmartFolderOperator.EQUALS -> date == expected
                SmartFolderOperator.NOT_EQUALS -> date != expected
                SmartFolderOperator.AT_LEAST -> date >= expected
                SmartFolderOperator.AT_MOST -> date <= expected
                SmartFolderOperator.CONTAINS -> false
            }
        }
    }
}

internal fun SmartFolderRules.select(candidates: List<SmartFolderCandidate>): List<SmartFolderCandidate> {
    if (validationError() != null) return emptyList()
    val matches = candidates.filter { c -> if (matchAll) conditions.all { it.matches(c) } else conditions.any { it.matches(c) } }
    val sorted = when (sort) {
        SmartFolderSort.TITLE -> matches.sortedBy { it.item.name.lowercase() }
        SmartFolderSort.RATING -> matches.sortedByDescending { it.facts.rating ?: -1.0 }
        SmartFolderSort.YEAR -> matches.sortedByDescending { it.facts.year ?: -1 }
        SmartFolderSort.RUNTIME -> matches.sortedBy { it.facts.runtimeMinutes ?: Int.MAX_VALUE }
        SmartFolderSort.POPULARITY -> matches.sortedByDescending { it.facts.popularity ?: -1.0 }
        SmartFolderSort.SAVED -> matches.sortedByDescending { it.savedAt }
    }
    return sorted.take(limit.coerceIn(1, 1000))
}

internal fun CollectionFolder.withoutExcluded(items: List<MetaPreview>): List<MetaPreview> {
    val excluded = excludedTitles.mapTo(mutableSetOf()) { it.key }
    return if (excluded.isEmpty()) items else items.filterNot { discoveryKey(it.type, it.id) in excluded }
}

private fun isFolderDate(value: String): Boolean {
    if (!value.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) return false
    val year = value.take(4).toIntOrNull() ?: return false
    val month = value.substring(5, 7).toIntOrNull() ?: return false
    val day = value.takeLast(2).toIntOrNull() ?: return false
    val maxDay = when (month) {
        2 -> if (year % 400 == 0 || (year % 4 == 0 && year % 100 != 0)) 29 else 28
        4, 6, 9, 11 -> 30
        1, 3, 5, 7, 8, 10, 12 -> 31
        else -> return false
    }
    return year > 0 && day in 1..maxDay
}
