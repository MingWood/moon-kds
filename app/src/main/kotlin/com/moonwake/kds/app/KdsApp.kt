package com.moonwake.kds.app

import android.app.Application
import android.util.Log
import com.moonwake.kds.BuildConfig
import com.moonwake.kds.app.data.AndroidSqlDb
import com.moonwake.kds.app.data.DurableKdsRepository
import com.moonwake.kds.app.data.KdsRepository
import com.moonwake.kds.app.data.PeerDiscovery
import com.moonwake.kds.app.data.PeerList
import com.moonwake.kds.app.data.TabletIdentity
import com.moonwake.kds.app.ui.DefaultConfig
import com.moonwake.kds.core.engine.KdsEngine
import com.moonwake.kds.core.ingest.IngestResult
import com.moonwake.kds.core.net.LanTransport
import com.moonwake.kds.core.store.SqliteEventLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.time.ZoneId

/**
 * Opens the tablet's engine once per process: the durable event log, the state, and LAN sync
 * with the other tablets. Screens read [repository]; the printer service hands tickets to [ingest].
 */
class KdsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        TicketStore.init(filesDir)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val device = TabletIdentity.deviceId(filesDir)
        val log = SqliteEventLog(AndroidSqlDb.open(File(filesDir, "events.db")))
        // Placeholder routing until Moonbase sends the shop config (ui/DefaultConfig.kt).
        val e = KdsEngine(device, log, scope, ZoneId.systemDefault(), initialConfig = DefaultConfig.config)
        engine = e
        repository = DurableKdsRepository(e, scope, TicketStore.status)
        e.start()
        startSync(e, scope)
        if (e.startedEmpty) scope.launch { importSavedTickets(e) }
        scope.launch { while (isActive) { runCatching { e.prune() }; delay(6 * KdsEngine.HOUR) } }
    }

    private fun startSync(e: KdsEngine, scope: CoroutineScope) {
        val identity = try {
            TabletIdentity.load(filesDir, BuildConfig.DEBUG)
        } catch (x: Exception) {
            Log.w(TAG, "LAN sync off: ${x.message}")
            return
        }
        val transport = LanTransport(e.node, identity, scope, peers = PeerList.read(filesDir))
        try {
            transport.start()
        } catch (x: Exception) {
            Log.e(TAG, "LAN sync failed to start", x)
            return
        }
        runCatching { PeerDiscovery(this, e.device) { transport.addPeer(it) }.start() }
            .onFailure { Log.w(TAG, "mDNS discovery unavailable: $it") }
        Log.i(TAG, "LAN sync on as ${e.device}, port ${LanTransport.PORT}")
    }

    /** One-off move from 0.1.x, which kept only raw tickets: replay them into the empty log. */
    private fun importSavedTickets(e: KdsEngine) {
        val files = File(filesDir, "tickets").listFiles { f -> f.name.endsWith(".bin") }.orEmpty().sortedBy { it.name }
        val n = files.count { f -> runCatching { e.ingest(f.readBytes()) is IngestResult.Order }.getOrDefault(false) }
        Log.i(TAG, "Imported $n of ${files.size} saved tickets into the event log")
    }

    companion object {
        private const val TAG = "MoonKdsSync"

        /** What the screens read. Set in [onCreate], before any activity or service starts. */
        lateinit var repository: KdsRepository
            private set

        private var engine: KdsEngine? = null

        /** A print job from the Terminal: an order event if it's a readable ticket. */
        fun ingest(data: ByteArray): IngestResult? = engine?.ingest(data)

        val deviceName: String? get() = engine?.device?.value
    }
}
