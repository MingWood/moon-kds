package com.moonwake.kds.app.data

import com.moonwake.kds.core.model.Config
import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.EventId
import com.moonwake.kds.core.model.HlcClock
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.state.OrderView
import com.moonwake.kds.core.state.Projection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

/**
 * The seam between the data side (storage, sync, ingest) and the screens.
 *
 * Screens read [orders], [config] and [health], and change things only through [submit].
 * The data side decides how events are stored and shared; screens never see the event log.
 *
 * Two implementations: [InMemoryKdsRepository] (now, and for UI tests) and the durable one
 * backed by the SQLite log and sync node (stream WS-4 storage/sync).
 */
interface KdsRepository {
    val deviceId: DeviceId

    /** Every order still known, newest first. Screens filter by station and state themselves. */
    val orders: StateFlow<List<KdsOrder>>

    /** The current shop config: stations, routing and format rules, timers. */
    val config: StateFlow<Config>

    /** Printer emulation, peers and cloud, for the status bar and diagnostics (FR-UI-19). */
    val health: StateFlow<DeviceHealth>

    /** Record a local action (bump, recall, check, move, clear...). Must be durable before returning. */
    fun submit(payload: Payload)
}

/** An order plus what the screen needs that isn't in the folded state. */
data class KdsOrder(
    val view: OrderView,
    /** Moon KDS display number, #1 to #999 each day (FR-ORD-13). Null until assigned. */
    val displayNumber: Int?,
    /** Wall-clock time the order first reached any tablet, for timers. */
    val receivedAtMs: Long,
)

data class DeviceHealth(
    val ip: String? = null,
    val printerListening: Boolean = false,
    val printerSearchesAnswered: Int = 0,
    val printerError: String? = null,
    val peers: List<PeerHealth> = emptyList(),
    val cloudConnected: Boolean? = null,
)

data class PeerHealth(
    val device: DeviceId,
    val connected: Boolean,
    val lastSeenMs: Long?,
    /** Events this tablet has that the peer hasn't confirmed, and the reverse. */
    val theyLackEvents: Long,
    val weLackEvents: Long,
)

/**
 * Not durable, not synced: folds local events in memory. Lets the screens be built and tested
 * before storage and sync are wired in, and stays as the test double afterwards.
 */
class InMemoryKdsRepository(
    override val deviceId: DeviceId,
    initialConfig: Config = Config(),
    private val now: () -> Long = System::currentTimeMillis,
) : KdsRepository {
    private val projection = Projection(initialConfig)
    private val clock = HlcClock(deviceId, now)
    private val random = Random.Default
    private var seq = 0L
    private val numbers = LinkedHashMap<OrderKey, Int>()
    private val received = HashMap<OrderKey, Long>()

    private val _orders = MutableStateFlow<List<KdsOrder>>(emptyList())
    override val orders: StateFlow<List<KdsOrder>> = _orders.asStateFlow()
    private val _config = MutableStateFlow(initialConfig)
    override val config: StateFlow<Config> = _config.asStateFlow()
    val healthState = MutableStateFlow(DeviceHealth())
    override val health: StateFlow<DeviceHealth> = healthState.asStateFlow()

    @Synchronized
    override fun submit(payload: Payload) {
        val t = now()
        val e = Event(EventId.v7(t, random), deviceId, ++seq, clock.tick(), payload)
        if (!projection.apply(e)) return
        if (payload is Payload.OrderReceived && payload.order !in numbers) {
            numbers[payload.order] = numbers.size % 999 + 1
            received[payload.order] = t
        }
        _config.value = projection.config
        _orders.value = projection.snapshot()
            .map { KdsOrder(it, numbers[it.key], received[it.key] ?: it.firstSeen.wallMs) }
            .sortedByDescending { it.receivedAtMs }
    }
}
