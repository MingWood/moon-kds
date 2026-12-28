package com.moonwake.kds.core.state

import com.moonwake.kds.core.model.Config
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.EventId
import com.moonwake.kds.core.model.FormatRule
import com.moonwake.kds.core.model.Hlc
import com.moonwake.kds.core.model.LineId
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.StationId

/**
 * The live state a tablet shows, kept up to date as events arrive from any path.
 * Applying the same set of events in any order, with duplicates, gives the same state.
 */
class Projection(private val initialConfig: Config = Config()) {
    private val seen = HashSet<EventId>()
    private val byOrder = HashMap<OrderKey, MutableList<Event>>()
    private val configs = ArrayList<Event>() // ConfigChanged events, kept sorted by HLC
    private val views = HashMap<OrderKey, OrderView>()

    /** Display numbers (FR-ORD-13), resolved from every claim seen so far. */
    val numbers = DisplayNumbers()

    /** Returns false if the event was already applied (duplicates are harmless). */
    fun apply(event: Event): Boolean {
        if (!seen.add(event.id)) return false
        when (val p = event.payload) {
            is Payload.ConfigChanged -> {
                val i = configs.binarySearch { it.hlc.compareTo(event.hlc) }
                configs.add(if (i < 0) -i - 1 else i, event)
                byOrder.keys.forEach { refold(it) } // a config can change how existing orders were routed
            }
            is Payload.ForOrder -> {
                byOrder.getOrPut(p.order) { ArrayList() }.add(event)
                refold(p.order)
            }
            is Payload.NumberAssigned -> numbers.add(event)
            is Payload.Unknown -> Unit // newer event type: kept in the log, not shown
        }
        return true
    }

    fun applyAll(events: Iterable<Event>) = events.forEach { apply(it) }

    /** The config in effect now (latest by HLC). */
    val config: Config get() = configs.lastOrNull()?.let { (it.payload as Payload.ConfigChanged).config } ?: initialConfig

    fun configAt(hlc: Hlc): Config =
        configs.lastOrNull { it.hlc < hlc }?.let { (it.payload as Payload.ConfigChanged).config } ?: initialConfig

    fun order(key: OrderKey): OrderView? = views[key]

    fun displayNumber(key: OrderKey): Int? = numbers.numberOf(key)

    /**
     * Orders this [device] must number: it ingested the first copy (by HLC) and no claim for the
     * order stands, either because none was made yet or because it lost a clash.
     */
    fun ordersToNumber(device: com.moonwake.kds.core.model.DeviceId): List<OrderView> =
        views.values.filter { it.firstSeen.device == device && numbers.numberOf(it.key) == null }.sortedBy { it.firstSeen }

    /** Every known order, sorted by key: a canonical snapshot for comparing tablets. */
    fun snapshot(): List<OrderView> = views.values.sortedBy { it.key }

    /** A station's queue: open orders, oldest first (FR-UI-15). */
    fun queue(station: StationId): List<OrderView> =
        views.values.filter { it.isOpenAt(station) }.sortedBy { it.firstSeen }

    /** Labels to show on a line at a station (FR-FMT): enabled rules that match, best priority first. */
    fun labels(order: OrderKey, line: LineId, station: StationId): List<FormatRule> {
        val l = views[order]?.lines?.firstOrNull { it.line.id == line }?.line ?: return emptyList()
        return config.formatting
            .filter { it.enabled && (it.stations?.contains(station) ?: true) && it.match.matches(l) }
            .sortedBy { it.priority }
            .distinctBy { it.label }
    }

    private fun refold(key: OrderKey) {
        val v = foldOrder(key, byOrder[key].orEmpty(), ::configAt)
        if (v == null) views.remove(key) else views[key] = v
    }
}
