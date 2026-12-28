package com.moonwake.kds.core.ingest

import com.moonwake.kds.core.model.Fulfillment
import com.moonwake.kds.core.model.Line
import com.moonwake.kds.core.model.LineId
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.Source

/**
 * What the ingest tablets know about the Square catalog (synced from the API path).
 * Printed tickets carry no category, so routing by category (FR-RTE-01) needs this lookup.
 */
interface Catalog {
    fun categoryOf(itemName: String): String?
    val modifierNames: Set<String>?

    object Empty : Catalog {
        override fun categoryOf(itemName: String): String? = null
        override val modifierNames: Set<String>? = null
    }
}

/** A simple in-memory catalog: item name to category, case-insensitive. */
class MapCatalog(categories: Map<String, String>, modifiers: Collection<String>? = null) : Catalog {
    private val byName = categories.mapKeys { it.key.lowercase() }
    override fun categoryOf(itemName: String) = byName[itemName.lowercase()]
    override val modifierNames = modifiers?.map { it.lowercase() }?.toSet()
}

/** Result of ingesting one printed ticket. */
sealed interface IngestResult {
    data class Order(val payload: Payload.OrderReceived, val ticket: PrintedTicket) : IngestResult
    /** Not a ticket we can read (image, status probe, garbage). Kept raw for diagnostics (FR-ORD-12). */
    data class NotATicket(val reason: String) : IngestResult
}

/** Turns the bytes Square printed into an [Payload.OrderReceived] event (FR-ORD-09). */
class TicketIngest(private val catalog: Catalog = Catalog.Empty) {

    fun ingest(data: ByteArray): IngestResult {
        if (StarLineDecoder.hasRaster(data)) return IngestResult.NotATicket("image ticket (not the Fresh KDS model)")
        if (!StarLineDecoder.isStarLineMode(data)) return IngestResult.NotATicket("not Star line-mode text")
        val t = TicketParser(catalog.modifierNames).parse(data)
        if (t.items.isEmpty()) return IngestResult.NotATicket("no items found")
        return IngestResult.Order(toPayload(t), t)
    }

    fun toPayload(t: PrintedTicket): Payload.OrderReceived {
        val perItem = t.items.map { fulfillmentOf(it.section) }
        val distinct = perItem.toSet()
        val orderFulfillment = when {
            distinct.size == 1 -> distinct.first()
            distinct.size > 1 -> Fulfillment.MIXED
            else -> Fulfillment.UNKNOWN
        }
        val lines = t.items.mapIndexed { i, it ->
            Line(
                id = LineId("li-$i"),
                name = it.name,
                qty = it.qty,
                category = catalog.categoryOf(it.name),
                modifiers = it.modifiers,
                note = it.notes.takeIf { n -> n.isNotEmpty() }?.joinToString("; "),
                fulfillment = if (orderFulfillment == Fulfillment.MIXED) perItem[i] else null,
            )
        }
        return Payload.OrderReceived(
            order = orderKey(t),
            source = Source.PRINTER,
            ticketNumber = "", // Square prints none; Moon KDS assigns display numbers (FR-ORD-13)
            customerName = t.customer,
            fulfillment = orderFulfillment,
            lines = lines,
        )
    }

    companion object {
        fun fulfillmentOf(section: String?): Fulfillment = when (section?.uppercase()?.trim()) {
            null -> Fulfillment.UNKNOWN
            "TO GO", "TOGO", "TAKE OUT", "TAKEOUT", "PICKUP", "PICK UP" -> Fulfillment.TO_GO
            "FOR HERE", "DINE IN", "HERE", "EAT IN" -> Fulfillment.HERE
            else -> Fulfillment.UNKNOWN
        }

        /**
         * D-027: the same printed ticket gives the same key on every ingest tablet, so the
         * Expo and Barback copies merge into one order. Built from the register, date and time to
         * the second, customer and items (with modifiers and notes).
         */
        fun orderKey(t: PrintedTicket): OrderKey {
            val canon = buildString {
                append(t.register.orEmpty()).append('|').append(t.date.orEmpty()).append('|').append(t.time.orEmpty())
                append('|').append(t.customer.orEmpty())
                for (it in t.items) {
                    append('|').append(it.qty).append('x').append(it.name).append('[').append(it.section.orEmpty()).append(']')
                    it.modifiers.forEach { m -> append('+').append(m) }
                    it.notes.forEach { n -> append('#').append(n) }
                }
            }
            return OrderKey("tkt:" + Sha256.hex(canon.encodeToByteArray()).take(24))
        }
    }
}
