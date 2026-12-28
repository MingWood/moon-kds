package com.moonwake.kds.core.model

/**
 * The event envelope: the only thing that is synced (§7.2). Immutable once written.
 *
 * [seq] counts this device's own events from 1 with no gaps, which is what lets a
 * version vector say exactly which events a peer is missing.
 */
data class Event(
    val id: EventId,
    val device: DeviceId,
    val seq: Long,
    val hlc: Hlc,
    val payload: Payload,
)

/** Where an order copy came from (§6.1). */
enum class Source { PRINTER, SQUARE_API }

/** MIXED: some items for here, some to go; see [Line.fulfillment]. */
enum class Fulfillment { HERE, TO_GO, MIXED, UNKNOWN }

/** One line item as ingested. */
data class Line(
    val id: LineId,
    val name: String,
    val qty: Int = 1,
    val category: String? = null,
    val modifiers: List<String> = emptyList(),
    val note: String? = null,
    /** Set when one ticket mixes FOR HERE and TO GO sections (FR-ORD-14). */
    val fulfillment: Fulfillment? = null,
)

sealed interface Payload {
    /** Order-scoped payloads, folded per order. */
    sealed interface ForOrder : Payload {
        val order: OrderKey
    }

    /**
     * A copy of an order arrived (FR-ORD-01/09). Both ingest tablets emit one per printed ticket,
     * and the API path emits one too; the fold merges them by [order] (FR-ORD-10).
     */
    data class OrderReceived(
        override val order: OrderKey,
        val source: Source,
        val ticketNumber: String,
        val customerName: String? = null,
        val fulfillment: Fulfillment = Fulfillment.UNKNOWN,
        val lines: List<Line>,
        val squareOrderId: String? = null,
    ) : ForOrder

    /** A station finished one item (FR-UI-03). */
    data class ItemBumped(override val order: OrderKey, val line: LineId, val station: StationId) : ForOrder

    /** Undo of [ItemBumped] (FR-UI-04). */
    data class ItemUnbumped(override val order: OrderKey, val line: LineId, val station: StationId) : ForOrder

    /** A station bumped all its items on a ticket with one tap (FR-UI-03). */
    data class TicketBumped(override val order: OrderKey, val station: StationId) : ForOrder

    /** Recall of a bumped ticket at a station (FR-UI-04). */
    data class TicketRecalled(override val order: OrderKey, val station: StationId) : ForOrder

    /** Expo checked off an item as it went out (FR-UI-16). Never clears the ticket by itself. */
    data class ItemChecked(override val order: OrderKey, val line: LineId) : ForOrder

    data class ItemUnchecked(override val order: OrderKey, val line: LineId) : ForOrder

    /** Expo explicitly cleared the whole ticket (FR-UI-16). */
    data class TicketCleared(override val order: OrderKey) : ForOrder

    /** Staff moved a misrouted item to another station mid-service (FR-RTE-13). */
    data class ItemMoved(override val order: OrderKey, val line: LineId, val to: StationId) : ForOrder

    /**
     * New routing and formatting configuration, published by the routing master (FR-RTE-09).
     * The latest by HLC wins. Each order is routed with the config in effect when it first arrived.
     */
    data class ConfigChanged(val version: Long, val config: Config) : Payload

    /**
     * A display number (#1-#999, per shop day) for an order (FR-ORD-13, D-027). Square prints none.
     * The tablet that first ingested the order claims the next free number; claims sync like any
     * event. If two orders claim the same number on the same [day], or one order gets two claims,
     * the claim with the earlier HLC wins and the loser is numbered again ([DisplayNumbers]).
     * Not [ForOrder]: it never changes the order's folded state, only its label.
     */
    data class NumberAssigned(val order: OrderKey, val day: String, val number: Int) : Payload

    /**
     * An event type this software version doesn't know (written by a newer tablet).
     * It is stored and forwarded unchanged, so sync never stalls on it, and ignored by the fold.
     * [json] is the payload exactly as received.
     */
    data class Unknown(val type: String, val json: String) : Payload
}
