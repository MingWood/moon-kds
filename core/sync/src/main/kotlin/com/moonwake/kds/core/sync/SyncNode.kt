package com.moonwake.kds.core.sync

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.VersionVector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One connection to one peer, whatever carries it (LAN WebSocket, cloud relay, in-memory test).
 * [remote] is the peer's authenticated identity (on the LAN, the CN of its shop certificate);
 * frames claiming to be from anyone else are dropped.
 */
interface Link {
    val remote: DeviceId

    /** Sends a frame. Throws if the link is closed. */
    suspend fun send(frame: Frame)

    /** Frames from the peer, in order. Closes when the link drops. */
    val incoming: ReceiveChannel<Frame>

    fun close()
}

/** What the diagnostics screen shows for one peer (FR-UI-19). */
data class PeerStatus(
    val peer: DeviceId,
    val connected: Boolean,
    /** When we last received any frame from this peer (our clock), or null if never. */
    val lastSeenMs: Long?,
    /** The peer's version vector as it last told us. */
    val vv: VersionVector,
    /** Events the peer has told us it holds that we don't have yet. */
    val weAreBehindBy: Long,
    /** Events we hold that the peer hasn't confirmed. */
    val peerIsBehindBy: Long,
)

data class SyncStatus(
    val device: DeviceId,
    val vv: VersionVector,
    val peers: Map<DeviceId, PeerStatus>,
    /** What the cloud has confirmed it stores. Only these events may ever be pruned (NFR-REL-07). */
    val cloudAck: VersionVector,
)

/**
 * Runs a [Replica] over any number of [Link]s. Local events go out to every connected peer at
 * once; every [antiEntropyMs] each peer gets a Hello, so anything lost in flight, during a drop
 * or while a peer was off is found and sent. New events received from one peer are relayed to
 * the others straight away, so a broken A-C link costs no latency if A-B-C works.
 *
 * Links come and go: the transport [attach]es a fresh link whenever it (re)connects, which
 * replaces any older link to the same peer. All replica access is serialised; sends happen
 * outside the lock, so one slow peer never blocks the others.
 */
class SyncNode(
    val replica: Replica,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val cloud: DeviceId = DeviceId("cloud"),
    private val antiEntropyMs: Long = 2_000,
) {
    val device: DeviceId get() = replica.device
    private val lock = Mutex()
    private val links = HashMap<DeviceId, Link>() // guarded by lock
    private val _status = MutableStateFlow(SyncStatus(device, replica.log.versionVector(), emptyMap(), VersionVector()))
    val status: StateFlow<SyncStatus> = _status.asStateFlow()
    private var ticker: Job? = null

    /** Starts anti-entropy. Idempotent. */
    fun start() {
        if (ticker != null) return
        ticker = scope.launch {
            while (isActive) {
                delay(antiEntropyMs)
                val targets = lock.withLock { links.values.toList() to replica.hello() }
                targets.first.forEach { sendTo(it, targets.second) }
            }
        }
    }

    /** Records a local action (durable before return) and pushes it to every peer. */
    suspend fun emit(payload: Payload): Event {
        val (event, targets) = lock.withLock {
            val e = replica.emit(payload)
            refresh()
            e to links.values.toList()
        }
        val frame = replica.push(event)
        targets.forEach { sendTo(it, frame) }
        return event
    }

    /** Takes over a freshly connected link: says hello, then serves it until it closes. */
    fun attach(link: Link): Job = scope.launch {
        val hello = lock.withLock {
            links.put(link.remote, link)?.takeIf { it !== link }?.close()
            markPeer(link.remote) { it.copy(connected = true) }
            replica.hello()
        }
        sendTo(link, hello)
        try {
            for (frame in link.incoming) {
                if (frame.from != link.remote) continue // spoofed or confused peer: ignore
                receive(link, frame)
            }
        } finally {
            lock.withLock {
                if (links[link.remote] === link) {
                    links.remove(link.remote)
                    markPeer(link.remote) { it.copy(connected = false) }
                }
            }
            link.close()
        }
    }

    private suspend fun receive(link: Link, frame: Frame) {
        val (replies, relay, others) = lock.withLock {
            val fresh = if (frame is Frame.Events) frame.events.filter { !replica.log.contains(it.id) } else emptyList()
            val replies = replica.handle(frame)
            val peerVv = when (frame) {
                is Frame.Hello -> frame.vv
                is Frame.Ack -> frame.vv
                is Frame.Events -> null
            }
            markPeer(link.remote) { p ->
                p.copy(lastSeenMs = now(), vv = peerVv ?: p.vv)
            }
            Triple(replies, fresh, links.values.filter { it !== link })
        }
        replies.forEach { sendTo(link, it) }
        if (relay.isNotEmpty()) {
            val f = Frame.Events(device, relay)
            others.forEach { sendTo(it, f) }
        }
    }

    private suspend fun sendTo(link: Link, frame: Frame) {
        try {
            link.send(frame)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            link.close() // the reader loop notices and marks the peer disconnected
        }
    }

    /** Must hold [lock]. */
    private fun markPeer(peer: DeviceId, change: (PeerStatus) -> PeerStatus) {
        _status.update { s ->
            val old = s.peers[peer] ?: PeerStatus(peer, false, null, VersionVector(), 0, 0)
            s.copy(peers = s.peers + (peer to change(old)))
        }
        refresh()
    }

    /** Must hold [lock]. Recomputes the derived numbers from the current vectors. */
    private fun refresh() {
        val ours = replica.log.versionVector()
        _status.update { s ->
            s.copy(
                vv = ours,
                peers = s.peers.mapValues { (_, p) -> p.copy(weAreBehindBy = lag(ours, p.vv), peerIsBehindBy = lag(p.vv, ours)) },
                cloudAck = s.peers[cloud]?.vv ?: s.cloudAck,
            )
        }
    }

    companion object {
        /** How many events [have] lacks compared with [want]. */
        fun lag(have: VersionVector, want: VersionVector): Long =
            want.entries.entries.sumOf { (d, s) -> maxOf(0L, s - have[d]) }
    }
}
