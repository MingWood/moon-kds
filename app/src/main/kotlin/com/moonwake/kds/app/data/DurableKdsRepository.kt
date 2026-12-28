package com.moonwake.kds.app.data

import com.moonwake.kds.app.PrinterStatus
import com.moonwake.kds.core.engine.EngineState
import com.moonwake.kds.core.engine.KdsEngine
import com.moonwake.kds.core.model.Config
import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.sync.SyncStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * The real [KdsRepository]: the SQLite event log, synced with the other tablets, via [KdsEngine].
 * Every action is on disk before [submit] returns; every order a peer ingests shows up here.
 */
class DurableKdsRepository(
    private val engine: KdsEngine,
    scope: CoroutineScope,
    printer: StateFlow<PrinterStatus>,
) : KdsRepository {
    override val deviceId: DeviceId get() = engine.device

    override val orders: StateFlow<List<KdsOrder>> =
        engine.state.map(::toOrders).stateIn(scope, SharingStarted.Eagerly, toOrders(engine.state.value))

    override val config: StateFlow<Config> =
        engine.state.map { it.config }.stateIn(scope, SharingStarted.Eagerly, engine.state.value.config)

    override val health: StateFlow<DeviceHealth> =
        combine(printer, engine.sync, ::toHealth).stateIn(scope, SharingStarted.Eagerly, toHealth(printer.value, engine.sync.value))

    override fun submit(payload: Payload) {
        engine.submit(payload)
    }

    companion object {
        private val CLOUD = DeviceId("cloud")

        fun toOrders(s: EngineState): List<KdsOrder> = s.orders.map { KdsOrder(it.view, it.displayNumber, it.receivedAtMs) }

        fun toHealth(p: PrinterStatus, s: SyncStatus) = DeviceHealth(
            ip = p.ip,
            printerListening = p.listening,
            printerSearchesAnswered = p.searchesAnswered,
            printerError = p.lastError,
            peers = s.peers.values.filter { it.peer != CLOUD }.sortedBy { it.peer }.map {
                PeerHealth(it.peer, it.connected, it.lastSeenMs, theyLackEvents = it.peerIsBehindBy, weLackEvents = it.weAreBehindBy)
            },
            cloudConnected = s.peers[CLOUD]?.connected,
        )
    }
}
