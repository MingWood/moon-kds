package com.moonwake.kds.core.net

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.sync.Frame
import com.moonwake.kds.core.sync.Link
import com.moonwake.kds.core.sync.SyncNode
import com.moonwake.kds.core.sync.Wire
import com.moonwake.kds.core.sync.WireException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.java_websocket.WebSocket
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.handshake.ServerHandshake
import org.java_websocket.server.SSLParametersWebSocketServerFactory
import org.java_websocket.server.WebSocketServer
import java.net.InetSocketAddress
import java.net.URI
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSession
import javax.net.ssl.TrustManagerFactory
import kotlin.random.Random

/** A peer to dial. Static for now; mDNS discovery will feed the same list later. */
data class PeerAddress(val device: DeviceId, val host: String, val port: Int = LanTransport.PORT)

/**
 * The LAN sync transport (§7.2): JSON [Frame]s as WebSocket text messages over mutual TLS.
 *
 * Both sides present a certificate from the shop CA and trust nothing else, so a device that
 * was not paired cannot even finish the TLS handshake. A peer's device id is the CN of its
 * certificate; the dialler also checks it matches the peer it meant to reach.
 *
 * Every tablet listens on [port]. To avoid two links per pair, only the device with the smaller
 * id dials; the other one waits to be dialled. A dropped link is redialled after [redialMs]
 * (with jitter), forever. [SyncNode] does the rest: Hello on connect, anti-entropy, catch-up.
 */
class LanTransport(
    private val node: SyncNode,
    private val identity: DeviceIdentity,
    private val scope: CoroutineScope,
    private val port: Int = PORT,
    peers: List<PeerAddress> = emptyList(),
    private val redialMs: Long = 2_000,
    private val connectTimeoutMs: Long = 5_000,
    /** Dead-peer detection: a ping every this many seconds, dropped after no pong. */
    private val pingIntervalS: Int = 10,
) {
    /** Where each peer was last seen; [addPeer] updates it (mDNS, a settings file, a test). */
    private val peers = ConcurrentHashMap<DeviceId, PeerAddress>().apply {
        peers.filter { it.device != identity.device }.forEach { put(it.device, it) }
    }
    private val sslContext = sslContext(identity)
    private val serverLinks = ConcurrentHashMap<WebSocket, WsLink>()
    private val clients = ConcurrentHashMap<DeviceId, WebSocketClient>()
    private var server: WebSocketServer? = null
    private val jobs = ArrayList<Job>()
    @Volatile private var running = false

    init {
        require(identity.device == node.device) { "identity ${identity.device} does not match node ${node.device}" }
    }

    fun start() {
        check(!running) { "already started" }
        running = true
        server = Server().apply {
            setWebSocketFactory(SSLParametersWebSocketServerFactory(sslContext, SSLParameters().apply { needClientAuth = true }))
            isReuseAddr = true
            connectionLostTimeout = pingIntervalS
            start()
        }
        peers.keys.forEach { startDialling(it) }
    }

    /**
     * Adds a peer, or updates its address (a tablet can move to another IP). Dialling starts at
     * once if this device is the one that dials ([identity] has the smaller id).
     */
    fun addPeer(p: PeerAddress) {
        if (p.device == identity.device) return
        val old = peers.put(p.device, p)
        if (old == null && running) startDialling(p.device)
        if (old != null && old != p) clients[p.device]?.let { runCatching { it.close() } } // redial at the new address
    }

    fun peerAddresses(): List<PeerAddress> = peers.values.toList()

    @Synchronized
    private fun startDialling(device: DeviceId) {
        if (identity.device < device && dialling.add(device)) jobs += scope.launch { dialForever(device) }
    }

    private val dialling = HashSet<DeviceId>()

    /** Closes the listener and every link. Safe to call more than once. */
    fun stop() {
        if (!running) return
        running = false
        jobs.forEach { it.cancel() }
        jobs.clear()
        synchronized(this) { dialling.clear() }
        clients.values.forEach { runCatching { it.close() } }
        clients.clear()
        runCatching { server?.stop(1_000) }
        serverLinks.values.forEach { it.close() }
        serverLinks.clear()
        server = null
    }

    private suspend fun dialForever(device: DeviceId) {
        while (scope.isActive && running) {
            val p = peers[device] ?: break
            val link = runCatching { dial(p) }.getOrNull()
            if (link != null) node.attach(link).join()
            delay(redialMs + Random.nextLong(redialMs / 2 + 1))
        }
    }

    /** One connection attempt. Returns an open, verified link or null. */
    private suspend fun dial(p: PeerAddress): WsLink? = withContext(Dispatchers.IO) {
        val incoming = Channel<Frame>(Channel.UNLIMITED)
        var link: WsLink? = null
        val client = object : WebSocketClient(URI("wss://${p.host}:${p.port}/sync")) {
            override fun onOpen(handshakedata: ServerHandshake) {}
            override fun onMessage(message: String) { decode(message, incoming) { close() } }
            override fun onClose(code: Int, reason: String?, remote: Boolean) { incoming.close() }
            override fun onError(ex: Exception) { incoming.close() }

            // We connect by IP and authenticate by the CA plus the CN check below, not by hostname.
            override fun onSetSSLParameters(sslParameters: SSLParameters) {}
        }
        client.setSocketFactory(sslContext.socketFactory)
        client.connectionLostTimeout = pingIntervalS
        clients.put(p.device, client)?.let { runCatching { it.close() } }
        val ok = runCatching { client.connectBlocking(connectTimeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        val who = if (ok) peerDevice(client.sslSession) else null
        if (who == p.device) {
            link = WsLink(p.device, { client.send(it) }, { client.isOpen }, incoming) { client.close() }
        } else {
            runCatching { client.close() }
            incoming.close()
        }
        link
    }

    private inner class Server : WebSocketServer(InetSocketAddress(port)) {
        override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
            val who = runCatching { peerDevice(conn.sslSession) }.getOrNull()
            if (who == null || who == identity.device || !running) {
                conn.close(4403, "not a shop device")
                return
            }
            val link = WsLink(who, { conn.send(it) }, { conn.isOpen }, Channel(Channel.UNLIMITED)) { conn.close() }
            serverLinks[conn] = link
            node.attach(link)
        }

        override fun onMessage(conn: WebSocket, message: String) {
            val link = serverLinks[conn] ?: return
            decode(message, link.incoming) { conn.close(4400, "bad frame") }
        }

        override fun onClose(conn: WebSocket, code: Int, reason: String?, remote: Boolean) {
            serverLinks.remove(conn)?.incoming?.close()
        }

        override fun onError(conn: WebSocket?, ex: Exception) {
            if (conn != null) serverLinks.remove(conn)?.incoming?.close()
        }

        override fun onStart() {}
    }

    private class WsLink(
        override val remote: DeviceId,
        private val sendText: (String) -> Unit,
        private val isOpen: () -> Boolean,
        override val incoming: Channel<Frame>,
        private val closer: () -> Unit,
    ) : Link {
        override suspend fun send(frame: Frame) {
            check(isOpen()) { "link to $remote is closed" }
            sendText(Wire.encodeFrame(frame)) // queued by Java-WebSocket, does not block
        }

        override fun close() {
            incoming.close()
            runCatching { closer() }
        }
    }

    companion object {
        const val PORT = 7443

        private fun decode(text: String, into: Channel<Frame>, onBad: () -> Unit) {
            try {
                into.trySend(Wire.decodeFrame(text))
            } catch (_: WireException) {
                onBad()
            }
        }

        /** The device id from the peer's (already CA-verified) certificate. */
        internal fun peerDevice(session: SSLSession?): DeviceId? {
            val cert = session?.peerCertificates?.firstOrNull() as? X509Certificate ?: return null
            return runCatching { ShopCerts.deviceOf(cert) }.getOrNull()
        }

        /** TLS that presents [id]'s certificate and trusts only the shop CA. */
        fun sslContext(id: DeviceIdentity): SSLContext {
            val pw = CharArray(0)
            val keys = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                // Leaf only: peers trust the CA directly, and this lets a test pair any key with any trust.
                setKeyEntry("device", id.key, pw, arrayOf(id.cert))
            }
            val trust = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setCertificateEntry("shop-ca", id.ca)
            }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, pw) }
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trust) }
            return SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, tmf.trustManagers, null) }
        }
    }
}
