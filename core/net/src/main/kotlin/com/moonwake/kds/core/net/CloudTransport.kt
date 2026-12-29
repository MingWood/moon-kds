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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ServerHandshake
import java.net.URI
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocketFactory
import kotlin.random.Random

/**
 * Keeps this tablet connected to Moon Cloud (`wss://<host>/kds/relay`) as one more sync peer,
 * named [CLOUD]. The cloud stores every event durably before it acknowledges it, and the
 * [SyncNode] reads its version vector as the "cloud ack" that pruning depends on (NFR-REL-07).
 *
 * The shop never depends on this: if the cloud is unreachable the tablet keeps working on the
 * LAN and this keeps retrying, with backoff, forever.
 */
class CloudTransport(
    private val node: SyncNode,
    private val identity: DeviceIdentity,
    private val scope: CoroutineScope,
    private val url: URI,
    /** TLS for wss://. Default: the platform's normal CA trust and hostname checks. */
    private val socketFactory: SSLSocketFactory? = if (url.scheme == "wss") SSLSocketFactory.getDefault() as SSLSocketFactory else null,
    private val connectTimeoutMs: Long = 10_000,
    private val minBackoffMs: Long = 1_000,
    private val maxBackoffMs: Long = 60_000,
    private val pingIntervalS: Int = 20,
) {
    enum class State { CONNECTING, CONNECTED, WAITING, STOPPED }

    private val _state = MutableStateFlow(State.STOPPED)
    val state: StateFlow<State> = _state.asStateFlow()
    @Volatile var lastError: String? = null
        private set
    private var job: Job? = null
    @Volatile private var client: WebSocketClient? = null

    fun start() {
        if (job != null) return
        job = scope.launch {
            var backoff = minBackoffMs
            while (isActive) {
                _state.value = State.CONNECTING
                val link = runCatching { connect() }.onFailure { lastError = it.message ?: it.toString() }.getOrNull()
                if (link != null) {
                    lastError = null
                    backoff = minBackoffMs
                    _state.value = State.CONNECTED
                    node.attach(link).join()
                }
                _state.value = State.WAITING
                delay(backoff + Random.nextLong(backoff / 2 + 1))
                backoff = minOf(maxBackoffMs, backoff * 2)
            }
        }
    }

    fun stop() {
        job?.cancel(); job = null
        runCatching { client?.close() }
        _state.value = State.STOPPED
    }

    /** One attempt: open the socket, answer the challenge, and hand back a sync link. */
    private suspend fun connect(): Link? = withContext(Dispatchers.IO) {
        val incoming = Channel<Frame>(Channel.UNLIMITED)
        val authed = CompletableFuture<Boolean>()
        val c = object : WebSocketClient(url) {
            override fun onOpen(handshakedata: ServerHandshake) {}
            override fun onMessage(message: String) {
                if (!authed.isDone) {
                    val nonce = CloudAuth.readChallenge(message)
                    when {
                        nonce != null -> send(CloudAuth.answer(nonce, identity.cert, identity.key))
                        message.contains("\"ok\"") -> authed.complete(true)
                        else -> authed.complete(false)
                    }
                    return
                }
                try { incoming.trySend(Wire.decodeFrame(message)) } catch (_: WireException) { close() }
            }
            override fun onClose(code: Int, reason: String?, remote: Boolean) {
                if (!authed.isDone) { lastError = "closed $code ${reason.orEmpty()}"; authed.complete(false) }
                incoming.close()
            }
            override fun onError(ex: Exception) { lastError = ex.message ?: ex.toString(); authed.complete(false); incoming.close() }
        }
        socketFactory?.let { c.setSocketFactory(it) }
        c.connectionLostTimeout = pingIntervalS
        client = c
        val ok = c.connectBlocking(connectTimeoutMs, TimeUnit.MILLISECONDS) &&
            runCatching { authed.get(connectTimeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!ok) { runCatching { c.close() }; incoming.close(); return@withContext null }
        object : Link {
            override val remote = CLOUD
            override val incoming = incoming
            override suspend fun send(frame: Frame) {
                check(c.isOpen) { "cloud link closed" }
                c.send(Wire.encodeFrame(frame))
            }
            override fun close() { incoming.close(); runCatching { c.close() } }
        }
    }

    companion object {
        /** The cloud's device id, as SyncNode expects for the cloud ack. */
        val CLOUD = DeviceId("cloud")
    }
}
