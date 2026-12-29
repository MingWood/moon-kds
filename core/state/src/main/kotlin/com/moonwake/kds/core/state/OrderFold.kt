package com.moonwake.kds.core.state

import com.moonwake.kds.core.model.Config
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.Fulfillment
import com.moonwake.kds.core.model.Hlc
import com.moonwake.kds.core.model.Line
import com.moonwake.kds.core.model.LineId
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.Source
import com.moonwake.kds.core.model.StationId

/** One line item as every tablet should show it. */
data class LineState(
    val line: Line,
    /** Where it is routed: a manual move wins, otherwise the routing rules (FR-RTE-01, FR-RTE-13). */
    val station: StationId,
    /** Its station has finished it. */
    val bumped: Boolean,
    /** Expo has checked it off (FR-UI-16). */
    val checked: Boolean,
)

/** One order as every tablet should show it: the result of folding its events. */
data class OrderView(
    val key: OrderKey,
    val ticketNumber: String,
    val customerName: String?,
    val fulfillment: Fulfillment,
    /** When the first copy arrived; queues sort on this (FR-UI-15). */
    val firstSeen: Hlc,
    val sources: Set<Source>,
    val lines: List<LineState>,
    /** Cleared from Expo by an explicit action (FR-UI-16). */
    val cleared: Boolean,
    /** Wall-clock time of the last bump at each station (TicketCleared counts for Expo), for Recall. */
    val doneAtMs: Map<StationId, Long> = emptyMap(),
) {
    fun linesAt(station: StationId): List<LineState> =
        if (station == StationId.EXPO) lines else lines.filter { it.station == station }

    /** Open at a station: Expo until cleared; other stations while any of their items is unbumped. */
    fun isOpenAt(station: StationId): Boolean =
        if (station == StationId.EXPO) !cleared else !cleared && linesAt(station).any { !it.bumped }

    /** Every item checked off at Expo: the ticket shows "ready to clear", but stays until cleared. */
    val allChecked: Boolean get() = lines.isNotEmpty() && lines.all { it.checked }
}

/**
 * Folds one order's events into its view. Pure and deterministic: events are applied in HLC
 * order, so any set of events gives the same result on every tablet, whatever order they arrived in.
 *
 * Conflicts resolve by last-writer-wins on HLC, per register: bumped (per line), checked
 * (per line), station override (per line), and cleared (per order).
 *
 * @param configAt the config in effect at a given HLC (for routing an order when it arrived).
 */
fun foldOrder(key: OrderKey, events: List<Event>, configAt: (Hlc) -> Config): OrderView? {
    val sorted = events.sortedBy { it.hlc }
    val first = sorted.firstOrNull { it.payload is Payload.OrderReceived } ?: return null
    val firstPayload = first.payload as Payload.OrderReceived
    val routingConfig = configAt(first.hlc)

    var lines: List<Line> = firstPayload.lines
    var ticket = firstPayload.ticketNumber
    var name = firstPayload.customerName
    var fulfillment = firstPayload.fulfillment
    var haveApi = firstPayload.source == Source.SQUARE_API
    val sources = mutableSetOf(firstPayload.source)

    val moved = HashMap<LineId, StationId>()
    val bumped = HashMap<LineId, Boolean>()
    val checked = HashMap<LineId, Boolean>()
    var cleared = false
    val doneAt = HashMap<StationId, Long>()

    fun stationOf(line: Line): StationId = moved[line.id] ?: route(routingConfig, line)
    fun knows(id: LineId) = lines.any { it.id == id }

    for (e in sorted) {
        if (e === first) continue
        when (val p = e.payload) {
            is Payload.OrderReceived -> {
                sources += p.source
                // The API copy is the source of truth (FR-ORD-11): its fields replace the printed ones.
                if (p.source == Source.SQUARE_API && !haveApi) {
                    haveApi = true
                    lines = p.lines
                    ticket = p.ticketNumber
                    name = p.customerName ?: name
                    if (p.fulfillment != Fulfillment.UNKNOWN) fulfillment = p.fulfillment
                } else if (name == null && p.customerName != null) {
                    name = p.customerName
                }
            }
            is Payload.ItemBumped -> if (knows(p.line)) { bumped[p.line] = true; doneAt[p.station] = e.hlc.wallMs }
            is Payload.ItemUnbumped -> if (knows(p.line)) bumped[p.line] = false
            is Payload.TicketBumped -> {
                lines.filter { stationOf(it) == p.station }.forEach { bumped[it.id] = true }
                doneAt[p.station] = e.hlc.wallMs
            }
            is Payload.TicketRecalled ->
                if (p.station == StationId.EXPO) cleared = false
                else lines.filter { stationOf(it) == p.station }.forEach { bumped[it.id] = false }
            is Payload.ItemChecked -> if (knows(p.line)) checked[p.line] = true
            is Payload.ItemUnchecked -> if (knows(p.line)) checked[p.line] = false
            is Payload.TicketCleared -> { cleared = true; doneAt[StationId.EXPO] = e.hlc.wallMs }
            is Payload.ItemMoved -> if (knows(p.line)) {
                moved[p.line] = p.to
                bumped[p.line] = false // a moved item starts fresh at its new station
            }
            is Payload.ConfigChanged, is Payload.NumberAssigned, is Payload.Unknown -> Unit
        }
    }

    return OrderView(
        key = key,
        ticketNumber = ticket,
        customerName = name,
        fulfillment = fulfillment,
        firstSeen = first.hlc,
        sources = sources,
        lines = lines.map { LineState(it, stationOf(it), bumped[it.id] ?: false, checked[it.id] ?: false) },
        cleared = cleared,
        doneAtMs = doneAt,
    )
}

/** First matching routing rule wins; unmatched lines go to the default station, never dropped. */
fun route(config: Config, line: Line): StationId =
    config.routing.firstOrNull { it.match.matches(line) }?.station ?: config.defaultStation
