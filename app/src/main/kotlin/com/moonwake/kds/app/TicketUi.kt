package com.moonwake.kds.app

import com.moonwake.kds.core.ingest.IngestResult
import com.moonwake.kds.core.ingest.StarLineDecoder
import com.moonwake.kds.core.ingest.TicketIngest
import com.moonwake.kds.core.model.Payload

/** One received print job, as the diagnostic screen shows it. Pure Kotlin, unit-tested on the JVM. */
data class TicketUi(
    val id: String,
    val receivedAtMs: Long,
    val from: String,
    val bytes: Int,
    val customer: String?,
    val time: String?,
    val sections: List<String>,
    val items: List<ItemUi>,
    val needsCheck: Boolean,
    /** Set when the job isn't a readable ticket (image, probe). */
    val problem: String?,
    /** Raw styled lines (**bold**, [highlight]) for the detail view (FR-ORD-12). */
    val rawLines: List<String>,
    val orderKey: String?,
    /** The order event this ticket becomes, or null when it isn't a readable ticket. */
    val payload: Payload.OrderReceived? = null,
)

data class ItemUi(
    val qty: Int,
    val name: String,
    /** "FOR HERE" / "TO GO" when the ticket has several sections, else null. */
    val section: String?,
    val modifiers: List<String>,
    val notes: List<String>,
)

object TicketMapper {
    private val ingest = TicketIngest()

    fun map(id: String, receivedAtMs: Long, from: String, data: ByteArray): TicketUi {
        val raw = runCatching { StarLineDecoder.decode(data).map { it.marked() } }.getOrDefault(emptyList())
        return when (val r = runCatching { ingest.ingest(data) }.getOrElse { IngestResult.NotATicket("parser error: ${it.message}") }) {
            is IngestResult.Order -> {
                val t = r.ticket
                val multi = t.sections.size > 1
                TicketUi(
                    id = id, receivedAtMs = receivedAtMs, from = from, bytes = data.size,
                    customer = t.customer, time = t.time, sections = t.sections,
                    items = t.items.map { ItemUi(it.qty, it.name, if (multi) it.section else null, it.modifiers, it.notes) },
                    needsCheck = t.needsCheck, problem = null, rawLines = raw, orderKey = r.payload.order.value, payload = r.payload,
                )
            }
            is IngestResult.NotATicket -> TicketUi(
                id = id, receivedAtMs = receivedAtMs, from = from, bytes = data.size,
                customer = null, time = null, sections = emptyList(), items = emptyList(),
                needsCheck = true, problem = r.reason, rawLines = raw, orderKey = null,
            )
        }
    }

    /** Colour for a modifier pill, matching the day-one formatting rules in the mockups (D-009). */
    fun pillColor(modifier: String): Long {
        val m = modifier.lowercase()
        return when {
            "decaf" in m -> 0xFF7C4DFF
            "dark roast" in m -> 0xFF5B3A29
            "oat" in m -> 0xFFC77A12
            "almond" in m -> 0xFF2E8B57
            "whole" in m -> 0xFF4B5563
            "hot" in m -> 0xFFB42318
            "no " in m || "allerg" in m -> 0xFFD92D20
            else -> 0xFF2B3138
        }
    }
}
