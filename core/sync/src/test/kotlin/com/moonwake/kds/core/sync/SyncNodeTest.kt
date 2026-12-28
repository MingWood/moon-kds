package com.moonwake.kds.core.sync

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.VersionVector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** One end of an in-memory connection. [lossy] frames are silently dropped (Wi-Fi weather). */
private class MemLink(override val remote: DeviceId, private val out: Channel<Frame>, override val incoming: Channel<Frame>) : Link {
    var drop: (Frame) -> Boolean = { false }
    override suspend fun send(frame: Frame) {
        if (!drop(frame)) out.send(frame)
    }
    override fun close() {
        out.close(); incoming.close()
    }
}

private fun connect(a: SyncNode, b: SyncNode): Pair<MemLink, MemLink> {
    val ab = Channel<Frame>(Channel.UNLIMITED)
    val ba = Channel<Frame>(Channel.UNLIMITED)
    val la = MemLink(b.device, ab, ba) // a's end: talks to b
    val lb = MemLink(a.device, ba, ab)
    a.attach(la); b.attach(lb)
    return la to lb
}

@OptIn(ExperimentalCoroutinesApi::class)
class SyncNodeTest {
    private fun TestScope.node(name: String, scope: CoroutineScope = backgroundScope): SyncNode {
        val replica = Replica(DeviceId(name), InMemoryEventLog(), { testScheduler.currentTime + 1_000_000 }, Random(name.hashCode()))
        return SyncNode(replica, scope, now = { testScheduler.currentTime }).also { it.start() }
    }

    private fun cleared(n: Int) = Payload.TicketCleared(OrderKey("k$n"))

    @Test
    fun `local events reach every connected peer immediately`() = runTest {
        val (a, b, c) = listOf("a", "b", "c").map { node(it) }
        connect(a, b); connect(b, c); connect(a, c)
        runCurrent()
        a.emit(cleared(1)); c.emit(cleared(2))
        runCurrent() // no time passes: this is the push path, not anti-entropy
        listOf(a, b, c).forEach { assertEquals(2, it.replica.log.size(), "${it.device}") }
    }

    @Test
    fun `a line topology relays events without waiting for anti-entropy`() = runTest {
        val (a, b, c) = listOf("a", "b", "c").map { node(it) }
        connect(a, b); connect(b, c) // no a-c link
        runCurrent()
        a.emit(cleared(1))
        runCurrent()
        assertEquals(1, c.replica.log.size())
    }

    @Test
    fun `lost frames are repaired by anti-entropy`() = runTest {
        val (a, b) = listOf("a", "b").map { node(it) }
        val (ab, _) = connect(a, b)
        runCurrent()
        ab.drop = { it is Frame.Events } // a's pushes vanish
        repeat(5) { a.emit(cleared(it)) }
        runCurrent()
        assertEquals(0, b.replica.log.size())
        assertEquals(5, a.status.value.peers.getValue(b.device).peerIsBehindBy)
        ab.drop = { false }
        advanceTimeBy(2_100); runCurrent()
        assertEquals(5, b.replica.log.size())
        assertEquals(0, a.status.value.peers.getValue(b.device).peerIsBehindBy)
    }

    @Test
    fun `nodes survive links dropping and coming back, and status tracks it`() = runTest {
        val nodes = listOf("expo", "espresso", "slow-bar", "cloud").map { node(it) }
        val (expo, espresso, slow, cloud) = nodes
        val links = HashMap<Pair<String, String>, Pair<MemLink, MemLink>>()
        fun mesh() {
            for (i in nodes.indices) for (j in i + 1 until nodes.size) {
                val k = nodes[i].device.value to nodes[j].device.value
                links[k] = connect(nodes[i], nodes[j])
            }
        }
        mesh(); runCurrent()
        assertTrue(expo.status.value.peers.values.all { it.connected })

        // Slow bar loses Wi-Fi: all its links drop.
        links.filterKeys { "slow-bar" in it.toList() }.values.forEach { it.first.close() }
        runCurrent()
        assertFalse(expo.status.value.peers.getValue(slow.device).connected)
        val seenBefore = expo.status.value.peers.getValue(slow.device).lastSeenMs

        repeat(30) { expo.emit(cleared(it)); espresso.emit(cleared(100 + it)) }
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, slow.replica.log.size())
        assertEquals(60, expo.status.value.peers.getValue(slow.device).peerIsBehindBy)
        assertEquals(60, cloud.replica.log.size())
        assertEquals(expo.replica.log.versionVector(), expo.status.value.cloudAck, "cloud acked everything")

        slow.emit(cleared(999)) // offline action, durable locally
        // Wi-Fi back: the transport reconnects.
        for (other in listOf(expo, espresso, cloud)) connect(slow, other)
        runCurrent(); advanceTimeBy(2_100); runCurrent()

        val vv = expo.replica.log.versionVector()
        nodes.forEach { assertEquals(vv, it.replica.log.versionVector(), "${it.device} converged") }
        assertEquals(61, vv.entries.values.sum())
        val p = expo.status.value.peers.getValue(slow.device)
        assertTrue(p.connected)
        assertTrue(p.lastSeenMs!! > seenBefore!!)
        assertEquals(0, p.weAreBehindBy)
        assertEquals(0, p.peerIsBehindBy)
    }

    @Test
    fun `a reconnect replaces the old link and frames from the wrong sender are ignored`() = runTest {
        val (a, b) = listOf("a", "b").map { node(it) }
        connect(a, b); connect(a, b) // second link supersedes the first
        runCurrent()
        a.emit(cleared(1)); runCurrent()
        assertEquals(1, b.replica.log.size())
        assertTrue(a.status.value.peers.getValue(b.device).connected)

        val toA = Channel<Frame>(Channel.UNLIMITED)
        val spoof = MemLink(DeviceId("b"), Channel(Channel.UNLIMITED), toA)
        a.attach(spoof); runCurrent()
        val mallory = Replica(DeviceId("mallory"), InMemoryEventLog(), { 1L }, Random(9))
        toA.send(mallory.push(mallory.emit(cleared(66)))) // claims from=mallory on b's link
        runCurrent()
        assertEquals(1, a.replica.log.size())
    }

    @Test
    fun `lag counts events per device`() {
        val d1 = DeviceId("x"); val d2 = DeviceId("y")
        assertEquals(7, SyncNode.lag(VersionVector().with(d1, 3), VersionVector().with(d1, 5).with(d2, 5)))
        assertEquals(0, SyncNode.lag(VersionVector().with(d1, 9), VersionVector().with(d1, 5)))
    }
}

