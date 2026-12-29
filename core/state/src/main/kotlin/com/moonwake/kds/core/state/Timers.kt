package com.moonwake.kds.core.state

import com.moonwake.kds.core.model.Config
import com.moonwake.kds.core.model.StationId
import com.moonwake.kds.core.model.TimerThresholds

enum class TimerColor { GREEN, YELLOW, RED }

/**
 * Ticket colour at a station (FR-UI-02). Thresholds are set per category; a ticket with several
 * categories uses the shortest threshold among the items shown at that station (owner-confirmed).
 */
fun timerColor(order: OrderView, station: StationId, nowMs: Long, config: Config): TimerColor {
    val elapsedS = ((nowMs - order.firstSeen.wallMs) / 1000).coerceAtLeast(0)
    val t = thresholdsFor(order, station, config)
    return when {
        elapsedS >= t.redAfterS -> TimerColor.RED
        elapsedS >= t.yellowAfterS -> TimerColor.YELLOW
        else -> TimerColor.GREEN
    }
}

fun thresholdsFor(order: OrderView, station: StationId, config: Config): TimerThresholds {
    val all = order.linesAt(station).map { l -> l.line.category?.let { config.timers[it] } ?: config.defaultTimers }
    if (all.isEmpty()) return config.defaultTimers
    return TimerThresholds(all.minOf { it.yellowAfterS }, all.minOf { it.redAfterS })
}
