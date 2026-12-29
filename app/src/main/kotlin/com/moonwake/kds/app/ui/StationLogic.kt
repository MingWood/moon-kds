package com.moonwake.kds.app.ui

import com.moonwake.kds.app.data.KdsOrder
import com.moonwake.kds.app.data.KdsRepository
import com.moonwake.kds.core.model.Config
import com.moonwake.kds.core.model.LineId
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.StationId
import com.moonwake.kds.core.model.TimerThresholds
import com.moonwake.kds.core.state.LineState
import com.moonwake.kds.core.state.OrderView
import com.moonwake.kds.core.state.TimerColor
import com.moonwake.kds.core.state.thresholdsFor

/** One ticket as a station shows it. Pure Kotlin, unit-tested on the JVM. */
data class StationTicket(
    val order: KdsOrder,
    /** Lines shown here: this station's, or every line on Expo. */
    val lines: List<LineState>,
    val elapsedS: Long,
    val color: TimerColor,
    /** Every line shown is done (bumped at its station): Expo shows Clear in green. */
    val allReady: Boolean,
)

object StationLogic {
    /** Open tickets at [station], oldest first (FR-UI-15). */
    fun open(orders: List<KdsOrder>, station: StationId, config: Config, nowMs: Long): List<StationTicket> =
        orders.filter { it.view.isOpenAt(station) && it.view.linesAt(station).isNotEmpty() }
            .sortedBy { it.receivedAtMs }
            .map { o ->
                val lines = o.view.linesAt(station)
                val elapsed = ((nowMs - o.receivedAtMs) / 1000).coerceAtLeast(0)
                StationTicket(o, lines, elapsed, color(elapsed, thresholdsFor(o.view, station, config)), lines.all { it.bumped })
            }

    /**
     * Recently finished tickets at [station], newest first, for the Recall strip (the undo for a bump).
     * Ordered by when they were finished here.
     */
    fun recall(orders: List<KdsOrder>, station: StationId, limit: Int = 10): List<KdsOrder> =
        RecallLogic.finished(orders, station).take(limit)

    fun color(elapsedS: Long, t: TimerThresholds): TimerColor = when {
        elapsedS >= t.redAfterS -> TimerColor.RED
        elapsedS >= t.yellowAfterS -> TimerColor.YELLOW
        else -> TimerColor.GREEN
    }

    fun timerText(elapsedS: Long): String = "%d:%02d".format(elapsedS / 60, elapsedS % 60)
}

/** What a tap does at a station. Every action is one event; recall is the undo, so no confirmations. */
class StationActions(private val repo: KdsRepository, val station: StationId) {
    private val expo get() = station == StationId.EXPO

    /** Stations bump and unbump an item; Expo checks it off (FR-UI-16). */
    fun tapLine(order: OrderView, line: LineState) = repo.submit(
        when {
            expo && line.checked -> Payload.ItemUnchecked(order.key, line.line.id)
            expo -> Payload.ItemChecked(order.key, line.line.id)
            line.bumped -> Payload.ItemUnbumped(order.key, line.line.id, station)
            else -> Payload.ItemBumped(order.key, line.line.id, station)
        },
    )

    /** Stations bump the whole ticket; Expo clears it. */
    fun bumpTicket(order: OrderView) =
        repo.submit(if (expo) Payload.TicketCleared(order.key) else Payload.TicketBumped(order.key, station))

    /**
     * Recall the whole ticket ([lines] null), or only some items. At a station the chosen items
     * become unbumped. On Expo the ticket comes back and the chosen items are unchecked.
     */
    fun recall(order: OrderView, lines: Set<LineId>? = null) {
        if (lines == null) { repo.submit(Payload.TicketRecalled(order.key, station)); return }
        if (expo) {
            repo.submit(Payload.TicketRecalled(order.key, station))
            lines.forEach { repo.submit(Payload.ItemUnchecked(order.key, it)) }
        } else {
            lines.forEach { repo.submit(Payload.ItemUnbumped(order.key, it, station)) }
        }
    }
}
