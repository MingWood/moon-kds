package com.moonwake.kds.core.net

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.sync.EventLog
import com.moonwake.kds.core.sync.InMemoryEventLog
import com.moonwake.kds.core.sync.Replica
import com.moonwake.kds.core.sync.SyncNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/** Real sockets on localhost: mutual TLS, reconnects and catch-up, and rejection of strangers. */
class LanTransportTest {
    private val ca = ShopCerts.newCa()
    private val running = ArrayList<Tablet>()

    private inner class Tablet(val id: DeviceId, val port: Int, val log: EventLog, identity: DeviceIdentity, peers: List<PeerAddress>) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val node = SyncNode(Replica(id, log, System::currentTimeMillis, Random.Default), scope, antiEntropyMs = 300)
        val transport = LanTransport(node, identity, scope, port, peers, redialMs = 200, connectTimeoutMs = 2_000)

        fun start() = apply { node.start(); transport.start(); running += this }
        fun stop() { transport.stop(); scope.cancel(); running -= this }
    }

    @AfterTest
    fun cleanup() = running.toList().forEach { it.stop() }

    private fun freePort() = ServerSocket(0).use { it.localPort }

    private fun waitUntil(what: String, timeoutMs: Long = 20_000, cond: () -> Boolean) = runBlocking {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) fail("timed out waiting for: $what")
            delay(50)
        }
    }

    private suspend fun emit(t: Tablet, n: Int) = repeat(n) { t.node.emit(Payload.TicketCleared(OrderKey("${t.id.value}-$it-${System.nanoTime()}"))) }

    @Test
    fun `three tablets converge, and a restarted tablet catches up`() {
        val ids = listOf("tab-a", "tab-b", "tab-c").map { DeviceId(it) }
        val ports = ids.associateWith { freePort() }
        val book = ids.map { PeerAddress(it, "127.0.0.1", ports.getValue(it)) }
        val logs = ids.associateWith { InMemoryEventLog() }
        fun tablet(id: DeviceId) = Tablet(id, ports.getValue(id), logs.getValue(id), ShopCerts.issue(ca, id), book).start()
        val (a, b) = ids.take(2).map { tablet(it) }
        var c = tablet(ids[2])

        waitUntil("full mesh") { listOf(a, b, c).all { t -> t.node.status.value.peers.values.count { it.connected } == 2 } }
        runBlocking { emit(a, 20); emit(b, 5); emit(c, 7) }
        waitUntil("convergence") { listOf(a, b, c).all { it.log.size() == 32 } }

        // tab-c powers off. The others carry on.
        c.stop()
        waitUntil("a sees c gone") { a.node.status.value.peers[c.id]?.connected == false }
        runBlocking { emit(a, 50); emit(b, 50) }
        waitUntil("a and b converge") { a.log.size() == 132 && b.log.size() == 132 }
        assertEquals(32, logs.getValue(c.id).size())
        assertEquals(100, a.node.status.value.peers.getValue(c.id).peerIsBehindBy)

        // It boots again with the same durable log on the same port and catches up.
        c = tablet(ids[2])
        waitUntil("c catches up") { c.log.size() == 132 }
        val vv = a.log.versionVector()
        waitUntil("same vectors") { listOf(a, b, c).all { it.log.versionVector() == vv } }
        waitUntil("status settles") { a.node.status.value.peers.getValue(c.id).let { it.connected && it.peerIsBehindBy == 0L } }
    }

    @Test
    fun `a certificate from another CA is refused, in both directions`() {
        val good = DeviceId("tab-m")
        val goodPort = freePort()
        val m = Tablet(good, goodPort, InMemoryEventLog(), ShopCerts.issue(ca, good), emptyList()).start()
        runBlocking { emit(m, 3) }

        // A stranger with its own CA dials the shop tablet ("aaa" < "tab-m", so it is the dialler).
        val otherCa = ShopCerts.newCa("Some other shop")
        val strangerId = DeviceId("aaa-stranger")
        val strangerLog = InMemoryEventLog()
        // It even trusts our CA (the CA certificate is not secret), so only our server's client check stops it.
        val own = ShopCerts.issue(otherCa, strangerId)
        val strangerIdentity = DeviceIdentity(strangerId, own.key, own.cert, ca.cert)
        val stranger = Tablet(strangerId, freePort(), strangerLog, strangerIdentity, listOf(PeerAddress(good, "127.0.0.1", goodPort))).start()

        // Even one impersonating a shop device id gets nowhere.
        val fakeId = DeviceId("tab-a")
        val fake = Tablet(fakeId, freePort(), InMemoryEventLog(), ShopCerts.issue(otherCa, fakeId), listOf(PeerAddress(good, "127.0.0.1", goodPort))).start()

        Thread.sleep(2_500) // several redial attempts
        assertEquals(0, strangerLog.size())
        assertEquals(0, fake.log.size())
        assertTrue(m.node.status.value.peers.isEmpty(), "no stranger ever attached: ${m.node.status.value.peers}")
        assertTrue(stranger.node.status.value.peers.isEmpty())
    }

    @Test
    fun `the dialler refuses a shop device that is not the one it meant to reach`() {
        val a = DeviceId("tab-a")
        val x = DeviceId("tab-x")
        val xPort = freePort()
        val xT = Tablet(x, xPort, InMemoryEventLog(), ShopCerts.issue(ca, x), emptyList()).start()
        runBlocking { emit(xT, 2) }
        // tab-a's peer book says tab-b lives where tab-x actually listens.
        val aT = Tablet(a, freePort(), InMemoryEventLog(), ShopCerts.issue(ca, a), listOf(PeerAddress(DeviceId("tab-b"), "127.0.0.1", xPort))).start()
        Thread.sleep(1_500)
        assertEquals(0, aT.log.size())
        assertFalse(aT.node.status.value.peers.values.any { it.connected })
    }

    @Test
    fun `identities survive a PKCS12 round trip and carry the device id in the CN`() {
        val id = ShopCerts.issue(ca, DeviceId("tab-expo"))
        val back = DeviceIdentity.fromPkcs12(id.toPkcs12("pw".toCharArray()), "pw".toCharArray())
        assertEquals(DeviceId("tab-expo"), back.device)
        assertEquals(id.cert, back.cert)
        assertEquals(ca.cert, back.ca)
        assertEquals(DeviceId("tab-expo"), ShopCerts.deviceOf(back.cert))
        back.cert.verify(ca.cert.publicKey) // signed by the shop CA
    }

    @Test
    fun `two tablets with the same dev seed trust each other and find each other at run time`() {
        val a = DeviceId("tab-a"); val b = DeviceId("tab-b")
        val pa = freePort(); val pb = freePort()
        // Each tablet derives the CA on its own, as two debug builds would.
        val ta = Tablet(a, pa, InMemoryEventLog(), ShopCerts.issue(ShopCerts.devCa("seed-1"), a), emptyList()).start()
        val tb = Tablet(b, pb, InMemoryEventLog(), ShopCerts.issue(ShopCerts.devCa("seed-1"), b), emptyList()).start()
        assertEquals(ShopCerts.devCa("seed-1").cert.publicKey, ShopCerts.devCa("seed-1").cert.publicKey)
        // Discovery tells each side about the other later (mDNS in the app). Only tab-a dials.
        ta.transport.addPeer(PeerAddress(b, "127.0.0.1", pb))
        tb.transport.addPeer(PeerAddress(a, "127.0.0.1", pa))
        runBlocking { emit(ta, 3); emit(tb, 2) }
        waitUntil("converge") { ta.log.size() == 5 && tb.log.size() == 5 }
    }

    @Test
    fun `a different dev seed is a different shop`() {
        val a = DeviceId("tab-a"); val b = DeviceId("tab-b")
        val pa = freePort(); val pb = freePort()
        val ta = Tablet(a, pa, InMemoryEventLog(), ShopCerts.issue(ShopCerts.devCa("seed-1"), a), listOf(PeerAddress(b, "127.0.0.1", pb))).start()
        Tablet(b, pb, InMemoryEventLog(), ShopCerts.issue(ShopCerts.devCa("seed-2"), b), emptyList()).start()
        runBlocking { delay(1_500) }
        assertFalse(ta.node.status.value.peers[b]?.connected == true)
    }
}
