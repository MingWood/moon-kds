package com.moonwake.kds.app.data

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.net.LanTransport
import com.moonwake.kds.core.net.PeerAddress
import java.io.File

/**
 * Finds the other tablets on the shop Wi-Fi with mDNS (Android NSD), service `_moonkds._tcp`
 * on port 7443, and announces this one. Each tablet's TXT record carries its device id ("dev"),
 * so a renamed service ("tab-1a2b3c (2)") still maps to the right tablet.
 *
 * Some networks drop mDNS. [PeerList] is the fallback: `files/peers.txt` on the tablet.
 */
class PeerDiscovery(
    context: Context,
    private val device: DeviceId,
    private val port: Int = LanTransport.PORT,
    private val onPeer: (PeerAddress) -> Unit,
) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null

    fun start() {
        val info = NsdServiceInfo().apply {
            serviceName = device.value
            serviceType = TYPE
            port = this@PeerDiscovery.port
            setAttribute("dev", device.value)
        }
        registration = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) { Log.i(TAG, "Announced as ${i.serviceName}") }
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) { Log.w(TAG, "Announce failed: $code") }
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
        }.also { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, it) }
        discovery = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) { Log.w(TAG, "Discovery failed: $code") }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceLost(i: NsdServiceInfo) {}
            override fun onServiceFound(i: NsdServiceInfo) {
                if (i.serviceName == device.value) return
                enqueue(i)
            }
        }.also { nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, it) }
    }

    fun stop() {
        runCatching { discovery?.let { nsd.stopServiceDiscovery(it) } }
        runCatching { registration?.let { nsd.unregisterService(it) } }
    }

    @Synchronized
    private fun enqueue(i: NsdServiceInfo) {
        queue.addLast(i)
        if (!resolving) next()
    }

    /** Must hold the lock. Android resolves one service at a time. */
    @Suppress("DEPRECATION")
    private fun next() {
        val i = queue.removeFirstOrNull() ?: run { resolving = false; return }
        resolving = true
        nsd.resolveService(i, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
                Log.w(TAG, "Resolve ${info.serviceName} failed: $code")
                synchronized(this@PeerDiscovery) { next() }
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                val dev = info.attributes["dev"]?.decodeToString() ?: info.serviceName
                val host = info.host?.hostAddress
                if (host != null && TabletIdentity.isValid(dev) && dev != device.value) {
                    Log.i(TAG, "Found $dev at $host:${info.port}")
                    onPeer(PeerAddress(DeviceId(dev), host, info.port))
                }
                synchronized(this@PeerDiscovery) { next() }
            }
        })
    }

    companion object {
        const val TYPE = "_moonkds._tcp"
        private const val TAG = "MoonKdsSync"
    }
}

/**
 * Peers typed in by hand, for networks where mDNS doesn't work: `files/peers.txt`, one tablet
 * per line as `<device id> <ip>[:port]`, `#` starts a comment. Each tablet's id is shown in its
 * notification.
 */
object PeerList {
    fun read(filesDir: File): List<PeerAddress> =
        File(filesDir, "peers.txt").takeIf { it.exists() }?.let { parse(it.readText()) }.orEmpty()

    fun parse(text: String): List<PeerAddress> = text.lines().mapNotNull { raw ->
        val line = raw.substringBefore('#').trim()
        if (line.isEmpty()) return@mapNotNull null
        val parts = line.split(Regex("\\s+"))
        if (parts.size != 2 || !TabletIdentity.isValid(parts[0])) return@mapNotNull null
        val host = parts[1].substringBefore(':')
        val port = parts[1].substringAfter(':', "").toIntOrNull() ?: LanTransport.PORT
        PeerAddress(DeviceId(parts[0]), host, port)
    }
}
