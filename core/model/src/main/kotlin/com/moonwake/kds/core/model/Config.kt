package com.moonwake.kds.core.model

/** What part of a line a rule looks at. */
enum class Field { CATEGORY, ITEM, MODIFIER, NOTE }

/**
 * Matches a line when any of [anyOf] appears in [field] (case-insensitive substring),
 * or, with [exact], equals it.
 */
data class Match(val field: Field, val anyOf: List<String>, val exact: Boolean = false) {
    fun matches(line: Line): Boolean {
        val values: List<String> = when (field) {
            Field.CATEGORY -> listOfNotNull(line.category)
            Field.ITEM -> listOf(line.name)
            Field.MODIFIER -> line.modifiers
            Field.NOTE -> listOfNotNull(line.note)
        }
        return values.any { v ->
            anyOf.any { term -> if (exact) v.equals(term, ignoreCase = true) else v.contains(term, ignoreCase = true) }
        }
    }
}

/** Sends matching lines to a station (FR-RTE-01). Rules are tried in order; the first match wins. */
data class RoutingRule(val match: Match, val station: StationId)

/** Shows a coloured label on matching lines (FR-FMT, D-009). Lower [priority] wins on conflicts. */
data class FormatRule(
    val id: String,
    val match: Match,
    val label: String,
    val color: String,
    val priority: Int = 0,
    val stations: Set<StationId>? = null, // null = every station
    val enabled: Boolean = true,
)

/** Yellow and red thresholds in seconds for a category (FR-UI-02). */
data class TimerThresholds(val yellowAfterS: Int, val redAfterS: Int)

data class Config(
    val routing: List<RoutingRule> = emptyList(),
    /** Station for lines no rule matched, so nothing is ever dropped. */
    val defaultStation: StationId = StationId.EXPO,
    val formatting: List<FormatRule> = emptyList(),
    val timers: Map<String, TimerThresholds> = emptyMap(),
    val defaultTimers: TimerThresholds = TimerThresholds(180, 300),
)
