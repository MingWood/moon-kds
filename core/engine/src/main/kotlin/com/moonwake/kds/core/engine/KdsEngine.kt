package com.moonwake.kds.core.engine

import com.moonwake.kds.core.ingest.Catalog
import com.moonwake.kds.core.ingest.IngestResult
import com.moonwake.kds.core.ingest.TicketIngest
import com.moonwake.kds.core.model.Config
import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.state.DisplayNumbers
import com.moonwake.kds.core.state.OrderView
import com.moonwake.kds.core.state.Projection
import com.moonwake.kds.core.store.SqliteEventLog
import com.moonwake.kds.core.sync.EventLog
import com.moonwake.kds.core.sync.Replica
import com.moonwake.kds.core.sync.SyncNode
import com.moonwake.kds.core.sync.SyncStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.time.ZoneId
import kotlin.random.Random

/** An order as the screens see it. */
data class EngineOrder(val view: OrderView, val displayNumber: Int?, val receivedAtMs: Long)

data class EngineState(val orders: List<EngineOrder> = emptyList(), val config: Config = Config())

/**
 * Everything a tablet does with events, minus Android and the network socket:
 *
 * - every event goes into the durable [log] before anything else happens (NFR-REL-03);
 * - a [Projection] rebuilt from the log on start and kept current as events arrive from
 *   this tablet or a peer;
 * - a [SyncNode] that a transport (LAN, later the cloud) attaches links to;
 * - printer tickets in, `OrderReceived` out ([ingest]);
 * - display numbers (FR-ORD-13): this tablet numbers the orders it ingested first, and
 *   numbers an order again if its claim lost a clash.
 */
class KdsEngine(
    val device: DeviceId,
    val log: EventLog,
    private val scope: CoroutineScope,
    private val zone: ZoneId,
    initialConfig: Config = Config(),
    catalog: Catalog = Catalog.Empty,
    private val now: () -> Long = System::currentTimeMillis,
    random: Random = Random.Default,
    antiEntropyMs: Long = 2_000,
    /** Cleared orders older than this drop out of [state]; they stay in the log. */
    private val recentMs: Long = 36 * HOUR,
) {
    private val projection = Projection(initialConfig)
    private val ingester = TicketIngest(catalog)
    private val numberingKick = Channel<Unit>(Channel.CONFLATED)
    private val _state = MutableStateFlow(EngineState(config = initialConfig))
    val state: StateFlow<EngineState> = _state.asStateFlow()

    /** True if the log had no events when the engine opened it (first run, or after a wipe). */
    val startedEmpty: Boolean = log.size() == 0

    init {
        synchronized(projection) { projection.applyAll(log.all()) }
        publish()
    }

    private val replica = Replica(device, log, now, random, onApplied = ::applied)
    val node = SyncNode(replica, scope, now, antiEntropyMs = antiEntropyMs)
    val sync: StateFlow<SyncStatus> get() = node.status

    private var started = false

    /** Starts anti-entropy and numbering. A transport attaches links to [node] separately. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        node.start()
        scope.launch { for (k in numberingKick) numberOwnOrders() }
        numberingKick.trySend(Unit)
    }

    /** Records a local action; it is in the log when this returns, and on its way to peers. */
    suspend fun emit(payload: Payload): Event = node.emit(payload)

    /** Blocking [emit], for callers on a plain thread (the printer server, a click handler). */
    fun submit(payload: Payload): Event = runBlocking { emit(payload) }

    /**
     * A print job from the Square Terminal. If it is a readable ticket, its `OrderReceived` is
     * durable when this returns. The raw bytes are the caller's to keep (FR-ORD-12).
     */
    fun ingest(data: ByteArray): IngestResult {
        val r = ingester.ingest(data)
        if (r is IngestResult.Order) submit(r.payload)
        return r
    }

    /**
     * Deletes events older than [keepMs] that the cloud has acknowledged (NFR-REL-07). Without a
     * cloud link nothing is acknowledged, so nothing is deleted. Returns the number deleted.
     */
    fun prune(keepMs: Long = 7 * 24 * HOUR): Int =
        (log as? SqliteEventLog)?.prune(now() - keepMs, node.status.value.cloudAck) ?: 0

    private fun applied(e: Event) {
        synchronized(projection) { projection.apply(e) }
        publish()
        if (e.payload is Payload.OrderReceived || e.payload is Payload.NumberAssigned) numberingKick.trySend(Unit)
    }

    private suspend fun numberOwnOrders() {
        while (true) {
            val (order, day, number) = synchronized(projection) {
                val o = projection.ordersToNumber(device).firstOrNull() ?: return
                val day = DisplayNumbers.dayOf(o.firstSeen.wallMs, zone)
                Triple(o.key, day, projection.numbers.nextFree(day))
            }
            node.emit(Payload.NumberAssigned(order, day, number))
        }
    }

    private fun publish() {
        val cutoff = now() - recentMs
        val s = synchronized(projection) {
            EngineState(
                orders = projection.snapshot()
                    .filter { !it.cleared || it.firstSeen.wallMs >= cutoff }
                    .map { EngineOrder(it, projection.displayNumber(it.key), it.firstSeen.wallMs) }
                    .sortedByDescending { it.receivedAtMs },
                config = projection.config,
            )
        }
        _state.value = s
    }

    companion object {
        const val HOUR = 3_600_000L
    }
}
