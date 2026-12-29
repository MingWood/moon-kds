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
import com.moonwake.kds.core.model.DefaultConfig
import com.moonwake.kds.core.engine.KdsEngine
import com.moonwake.kds.core.ingest.IngestResult
import com.moonwake.kds.core.net.CloudTransport
import com.moonwake.kds.core.net.LanTransport
import com.moonwake.kds.core.store.SqliteEventLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.net.URI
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
        startCloud(e, identity, scope)
    }

    /**
     * Moon Cloud as one more peer (§7.4): uploads the log (which is what lets [KdsEngine.prune]
     * free space) and relays to tablets the LAN can't reach. Off until a URL is configured:
     * `cloud.txt` in the app's files (one line, wss://host/kds/relay) or the build's KDS_CLOUD_URL.
     */
    private fun startCloud(e: KdsEngine, identity: com.moonwake.kds.core.net.DeviceIdentity, scope: CoroutineScope) {
        val url = File(filesDir, "cloud.txt").takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
            ?: BuildConfig.KDS_CLOUD_URL.takeIf { it.isNotEmpty() }
        if (url == null) {
            Log.i(TAG, "Cloud sync off: no URL configured")
            return
        }
        runCatching { CloudTransport(e.node, identity, scope, URI(url)).start() }
            .onSuccess { Log.i(TAG, "Cloud sync on: $url") }
            .onFailure { Log.e(TAG, "Cloud sync failed to start", it) }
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
