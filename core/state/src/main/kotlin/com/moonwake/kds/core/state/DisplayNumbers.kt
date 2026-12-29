package com.moonwake.kds.core.state

import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import java.time.Instant
import java.time.ZoneId

/**
 * Resolves display-number claims (FR-ORD-13, D-027) the same way on every tablet.
 *
 * Claims are taken in HLC order. A claim stands if its order has no number yet and its number
 * is still free that day; otherwise it is void. So with any set of claims, in any arrival order,
 * every tablet agrees: the earlier claim keeps the number, and an order whose claims all lost is
 * left without one until its numbering tablet claims again ([nextFree]).
 */
class DisplayNumbers(val max: Int = 999) {
    private val claims = ArrayList<Event>() // NumberAssigned events, sorted by HLC
    private var byOrder: Map<OrderKey, Int> = emptyMap()
    private var byDay: Map<String, Set<Int>> = emptyMap()
    private var lastByDay: Map<String, Int> = emptyMap()

    fun add(event: Event) {
        require(event.payload is Payload.NumberAssigned)
        val i = claims.binarySearch { it.hlc.compareTo(event.hlc) }
        if (i >= 0 && claims[i].id == event.id) return
        claims.add(if (i < 0) -i - 1 else i, event)
        resolve()
    }

    fun numberOf(order: OrderKey): Int? = byOrder[order]

    /**
     * The number to claim next on [day]: one after the last standing claim, wrapping from [max]
     * back to the lowest free number. If every number is taken, numbers repeat from 1.
     */
    fun nextFree(day: String): Int {
        val taken = byDay[day].orEmpty()
        val start = lastByDay[day] ?: 0
        for (k in 1..max) {
            val n = (start + k - 1) % max + 1
            if (n !in taken) return n
        }
        return start % max + 1
    }

    private fun resolve() {
        val order = HashMap<OrderKey, Int>()
        val day = HashMap<String, MutableSet<Int>>()
        val last = HashMap<String, Int>()
        for (e in claims) {
            val p = e.payload as Payload.NumberAssigned
            if (p.number !in 1..max || p.order in order) continue
            val taken = day.getOrPut(p.day) { HashSet() }
            if (!taken.add(p.number)) continue
            order[p.order] = p.number
            last[p.day] = p.number
        }
        byOrder = order; byDay = day; lastByDay = last
    }

    companion object {
        /** The shop day ("2026-12-28") a wall-clock time falls on. */
        fun dayOf(wallMs: Long, zone: ZoneId): String = Instant.ofEpochMilli(wallMs).atZone(zone).toLocalDate().toString()
    }
}
