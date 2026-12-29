package com.moonwake.kds.cloud

import com.moonwake.kds.core.model.Config
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.Hlc
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.StationId
import com.moonwake.kds.core.state.DisplayNumbers
import com.moonwake.kds.core.state.foldOrder
import com.moonwake.kds.core.sync.Wire
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap
import javax.sql.DataSource

/**
 * Keeps `orders`, `order_items` and `ticket_timings` folded from `events`, with the same
 * [foldOrder] and [DisplayNumbers] the tablets run, so Moonbase shows exactly what the shop saw.
 *
 * Folding runs on its own worker, never in the sync path: a read-model bug can't stop the cloud
 * storing and acking events. The tables are disposable: [catchUp] refolds every order whose
 * events are newer than its row, so a crash, a failed fold or a dropped table heals on restart.
 */
class ReadModel(
    private val ds: DataSource,
    private val log: PgEventLog,
    private val zone: ZoneId,
    private val initialConfig: Config,
) {
    private val logger = LoggerFactory.getLogger(ReadModel::class.java)
    private val work = Channel<Work>(Channel.UNLIMITED)
    private val configs = TreeMap<Hlc, Config>() // guarded by this

    private sealed interface Work {
        data class Order(val key: String) : Work
        data class Day(val day: String) : Work
        data class Since(val wallMs: Long) : Work
    }

    init {
        loadConfigs()
    }

    /** Called for every event the cloud stores (from the sync path: must be quick and never throw). */
    fun onStored(e: Event) {
        when (val p = e.payload) {
            is Payload.ForOrder -> work.trySend(Work.Order(p.order.value))
            is Payload.NumberAssigned -> work.trySend(Work.Day(p.day))
            is Payload.ConfigChanged -> work.trySend(Work.Since(e.hlc.wallMs))
            is Payload.Unknown -> Unit
        }
    }

    fun start(scope: CoroutineScope): Job = scope.launch {
        catchUp()
        for (w in work) {
            runCatching {
                when (w) {
                    is Work.Order -> refold(w.key)
                    is Work.Day -> resolveNumbers(w.day)
                    is Work.Since -> { recordConfigs(); refoldSince(w.wallMs) }
                }
            }.onFailure { logger.error("read model: {} failed; it is retried on the next restart", w, it) }
        }
    }

    /** Refolds every order with events newer than its row (or no row yet). */
    fun catchUp(): Int {
        recordConfigs()
        val keys = ds.query(
            "SELECT DISTINCT e.order_key FROM events e LEFT JOIN orders o USING (order_key) " +
                "WHERE e.order_key IS NOT NULL AND (o.order_key IS NULL OR e.received_at > o.folded_at)",
        ) { it.getString(1) }
        keys.forEach { runCatching { refold(it) }.onFailure { e -> logger.error("read model: refold {} failed", it, e) } }
        return keys.size
    }

    @Synchronized
    private fun configAt(hlc: Hlc): Config = configs.floorEntry(hlc)?.value ?: initialConfig

    @Synchronized
    private fun loadConfigs() {
        configs.clear()
        ds.query("SELECT hlc, config FROM config_versions") { Hlc.parse(it.getString(1)) to it.getString(2) }.forEach { (hlc, json) ->
            configs[hlc] = (Wire.decodePayload("""{"t":"config_changed","version":0,"config":$json}""") as Payload.ConfigChanged).config
        }
    }

    /** Copies ConfigChanged events into `config_versions` (history for Moonbase) and reloads them. */
    private fun recordConfigs() {
        val missing = ds.query(
            "SELECT e.body FROM events e LEFT JOIN config_versions c USING (event_id) WHERE e.type = 'config_changed' AND c.event_id IS NULL",
        ) { Wire.decodeEvent(it.getString(1)) }
        for (e in missing) {
            val p = e.payload as Payload.ConfigChanged
            val configJson = Regex(""""config":(\{.*\})\}$""").find(Wire.encodePayload(p))!!.groupValues[1]
            ds.update(
                "INSERT INTO config_versions(event_id, version, device, wall_ms, hlc, config) VALUES (?, ?, ?, ?, ?, ?::jsonb) ON CONFLICT DO NOTHING",
                e.id.value, p.version, e.device.value, e.hlc.wallMs, e.hlc.toString(), configJson,
            )
        }
        if (missing.isNotEmpty()) loadConfigs()
    }

    private fun refoldSince(wallMs: Long) {
        ds.query("SELECT order_key FROM orders WHERE first_seen_ms >= ?", wallMs) { it.getString(1) }.forEach { refold(it) }
    }

    /** Folds one order from all its events and replaces its rows. */
    fun refold(key: String) {
        val events = log.forOrder(key)
        val view = foldOrder(OrderKey(key), events, ::configAt)
        val squareOrderId = events.sortedBy { it.hlc }.firstNotNullOfOrNull { (it.payload as? Payload.OrderReceived)?.squareOrderId }
        val day = view?.let { DisplayNumbers.dayOf(it.firstSeen.wallMs, zone) }
        ds.tx { c ->
            if (view == null) {
                // Only actions so far, no OrderReceived yet: nothing to show until it arrives.
                c.update("DELETE FROM orders WHERE order_key = ?", key)
                return@tx
            }
            c.update(
                "INSERT INTO orders(order_key, ticket_number, business_day, customer_name, fulfillment, sources, square_order_id, " +
                    "first_seen_ms, first_device, line_count, cleared, cleared_at_ms, folded_at) " +
                    "VALUES (?, ?, ?::date, ?, ?, ?, ?, ?, ?, ?, ?, ?, now()) ON CONFLICT (order_key) DO UPDATE SET " +
                    "ticket_number = excluded.ticket_number, business_day = excluded.business_day, customer_name = excluded.customer_name, " +
                    "fulfillment = excluded.fulfillment, sources = excluded.sources, square_order_id = excluded.square_order_id, " +
                    "first_seen_ms = excluded.first_seen_ms, first_device = excluded.first_device, line_count = excluded.line_count, " +
                    "cleared = excluded.cleared, cleared_at_ms = excluded.cleared_at_ms, folded_at = now()",
                key, view.ticketNumber, day, view.customerName, view.fulfillment.name.lowercase(),
                view.sources.map { it.name.lowercase() }.sorted().toTypedArray(),
                squareOrderId, view.firstSeen.wallMs, view.firstSeen.device.value, view.lines.size, view.cleared,
                if (view.cleared) view.doneAtMs[StationId.EXPO] else null,
            )
            c.update("DELETE FROM order_items WHERE order_key = ?", key)
            view.lines.forEachIndexed { i, l ->
                c.update(
                    "INSERT INTO order_items(order_key, line_id, position, name, qty, category, modifiers, note, fulfillment, station, bumped, checked) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    key, l.line.id.value, i, l.line.name, l.line.qty, l.line.category, l.line.modifiers.toTypedArray(), l.line.note,
                    l.line.fulfillment?.name?.lowercase(), l.station.value, l.bumped, l.checked,
                )
            }
            c.update("DELETE FROM ticket_timings WHERE order_key = ?", key)
            val stations = (view.lines.map { it.station } + view.doneAtMs.keys + StationId.EXPO).distinct()
            for (s in stations) {
                c.update(
                    "INSERT INTO ticket_timings(order_key, station, received_ms, done_ms) VALUES (?, ?, ?, ?)",
                    key, s.value, view.firstSeen.wallMs, view.doneAtMs[s],
                )
            }
        }
        if (day != null) resolveNumbers(day)
    }

    /** Settles one day's display numbers from every claim, as the tablets do (FR-ORD-13). */
    fun resolveNumbers(day: String) {
        val numbers = DisplayNumbers()
        log.numberClaims(day).forEach { numbers.add(it) }
        val keys = ds.query("SELECT order_key FROM orders WHERE business_day = ?::date", LocalDate.parse(day).toString()) { it.getString(1) }
        ds.tx { c ->
            for (k in keys) c.update("UPDATE orders SET display_number = ? WHERE order_key = ?", numbers.numberOf(OrderKey(k)), k)
        }
    }
}
