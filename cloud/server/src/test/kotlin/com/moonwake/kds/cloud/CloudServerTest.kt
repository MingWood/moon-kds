package com.moonwake.kds.cloud

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.EventId
import com.moonwake.kds.core.model.Fulfillment
import com.moonwake.kds.core.model.Hlc
import com.moonwake.kds.core.model.Line
import com.moonwake.kds.core.model.LineId
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.Source
import com.moonwake.kds.core.model.StationId
import com.moonwake.kds.core.model.VersionVector
import com.moonwake.kds.core.net.CloudTransport
import com.moonwake.kds.core.net.ShopCerts
import com.moonwake.kds.core.state.DisplayNumbers
import com.moonwake.kds.core.sync.InMemoryEventLog
import com.moonwake.kds.core.sync.Replica
import com.moonwake.kds.core.sync.SyncNode
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.TestInstance
import java.net.URI
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Moon Cloud against a real Postgres, with real tablets connecting over the relay WebSocket. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CloudServerTest {
    private lateinit var pg: EmbeddedPostgres
    private val ca = ShopCerts.newCa()
    private val zone = ZoneId.of("America/Los_Angeles")
    private var server: CloudServer? = null
    private val scopes = ArrayList<CoroutineScope>()
    private var db = 0

    @BeforeAll fun startPg() { pg = EmbeddedPostgres.start() }

    @AfterAll fun stopPg() { pg.close() }

    @BeforeEach fun freshDb() {
        db++
        pg.postgresDatabase.connection.use { it.createStatement().execute("CREATE DATABASE t$db") }
    }

    @AfterEach fun stop() {
        scopes.forEach { it.cancel() }
        scopes.clear()
        server?.close()
        server = null
    }

    private fun settings(windowH: Long = 36) = Settings(
        jdbcUrl = pg.getJdbcUrl("postgres", "t$db"), dbUser = "postgres", dbPassword = "postgres",
        shopCa = ca.cert, port = 0, internalPort = 0, internalToken = null, zone = zone,
        relayWindowMs = windowH * 3_600_000L,
    )

    private fun startServer(windowH: Long = 36): CloudServer = CloudServer(settings(windowH)).also { it.start(); server = it }

    private class Tablet(val node: SyncNode, val transport: CloudTransport) {
        val log get() = node.replica.log
        suspend fun emit(p: Payload) = node.emit(p)
    }

    private fun tablet(name: String, s: CloudServer, issuer: com.moonwake.kds.core.net.ShopCa = ca): Tablet {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopes += it }
        val id = DeviceId(name)
        val node = SyncNode(Replica(id, InMemoryEventLog(), System::currentTimeMillis, Random(name.hashCode())), scope, antiEntropyMs = 200)
        node.start()
        val t = CloudTransport(node, ShopCerts.issue(issuer, id), scope, URI("ws://127.0.0.1:${s.publicPort}/kds/relay"), minBackoffMs = 100, maxBackoffMs = 500)
        t.start()
        return Tablet(node, t)
    }

    private fun eventually(what: String, timeoutMs: Long = 20_000, check: () -> Boolean) = runBlocking {
        withTimeout(timeoutMs) { while (!runCatching(check).getOrDefault(false)) delay(50) }
        assertTrue(check(), what)
    }

    private fun order(key: String, vararg items: String) = Payload.OrderReceived(
        order = OrderKey(key), source = Source.PRINTER, ticketNumber = key, customerName = "Mike",
        fulfillment = Fulfillment.TO_GO, lines = items.mapIndexed { i, n -> Line(LineId("l$i"), n) },
    )

    @Test
    fun `a tablet uploads, the cloud acks only what it stored, and orders fold like on the tablet`() = runBlocking {
        val s = startServer()
        val tab = tablet("tab-expo", s)
        val o = tab.emit(order("tkt:1", "Oat Latte", "Avocado Toast"))
        val day = DisplayNumbers.dayOf(o.hlc.wallMs, zone)
        tab.emit(Payload.NumberAssigned(OrderKey("tkt:1"), day, 17))
        tab.emit(Payload.ItemBumped(OrderKey("tkt:1"), LineId("l0"), StationId("espresso")))
        tab.emit(Payload.TicketCleared(OrderKey("tkt:1")))

        eventually("cloud acks all four") { tab.node.status.value.cloudAck[DeviceId("tab-expo")] == 4L }
        assertEquals(4, s.log.size())
        assertEquals(4L, s.ds.query("SELECT seq FROM device_cursors WHERE device = 'tab-expo'") { it.getLong(1) }.single())

        eventually("read model folded") {
            s.ds.query("SELECT display_number, cleared FROM orders WHERE order_key = 'tkt:1'") { it.getInt(1) to it.getBoolean(2) }.singleOrNull() == (17 to true)
        }
        val items = s.ds.query("SELECT name, station, bumped FROM order_items WHERE order_key = 'tkt:1' ORDER BY position") {
            Triple(it.getString(1), it.getString(2), it.getBoolean(3))
        }
        assertEquals(listOf(Triple("Oat Latte", "espresso", true), Triple("Avocado Toast", "food", false)), items, "routed by the shared DefaultConfig")
        val espresso = s.ds.query("SELECT done_ms FROM ticket_timings WHERE order_key = 'tkt:1' AND station = 'expo'") { it.getLong(1) }.single()
        assertTrue(espresso >= o.hlc.wallMs, "expo clear time recorded")
        assertEquals(1, s.ds.query("SELECT COUNT(*) FROM v_ticket_timings WHERE seconds IS NOT NULL AND station = 'expo'") { it.getInt(1) }.single())
        assertEquals(listOf("tab-expo"), s.ds.query("SELECT device FROM v_devices") { it.getString(1) })
    }

    @Test
    fun `the cloud relays between tablets that can't see each other on the LAN`() = runBlocking {
        val s = startServer()
        val a = tablet("tab-a", s)
        val b = tablet("tab-b", s)
        val e = a.emit(order("tkt:2", "Drip"))
        eventually("b got a's order through the cloud") { b.log.contains(e.id) }
        val back = b.emit(Payload.TicketBumped(OrderKey("tkt:2"), StationId("batch")))
        eventually("and back") { a.log.contains(back.id) }
    }

    @Test
    fun `a restart loses nothing, and the read model heals from the events`() = runBlocking {
        val s1 = startServer()
        val tab = tablet("tab-a", s1)
        tab.emit(order("tkt:3", "Mocha"))
        eventually("stored") { s1.log.size() == 1 }
        scopes.forEach { it.cancel() }; scopes.clear()
        s1.close()
        // Someone drops the read model; the next start refolds it from the events.
        java.sql.DriverManager.getConnection(pg.getJdbcUrl("postgres", "t$db"), "postgres", "postgres").use {
            it.createStatement().execute("DELETE FROM kds.orders")
        }
        val s2 = startServer()
        assertEquals(VersionVector().with(DeviceId("tab-a"), 1), s2.log.versionVector(), "head survives the restart")
        eventually("refolded") { s2.ds.query("SELECT COUNT(*) FROM orders") { it.getInt(1) }.single() == 1 }
    }

    @Test
    fun `devices from another CA, and revoked devices, are refused`() = runBlocking {
        val s = startServer()
        val stranger = tablet("tab-x", s, issuer = ShopCerts.newCa("someone else's shop"))
        stranger.emit(order("tkt:4", "Latte"))
        delay(1_500)
        assertEquals(0, s.log.size())
        assertFalse(stranger.transport.state.value == CloudTransport.State.CONNECTED)

        s.ds.update("INSERT INTO devices(device, revoked) VALUES ('tab-lost', true)")
        val lost = tablet("tab-lost", s)
        lost.emit(order("tkt:5", "Latte"))
        delay(1_500)
        assertEquals(0, s.log.size(), "revoked tablet uploads nothing")
        assertFalse(lost.transport.state.value == CloudTransport.State.CONNECTED)
    }

    @Test
    fun `a new tablet gets recent days only, skipping older history it can't use`() = runBlocking {
        val s = startServer(windowH = 1)
        val old = DeviceId("tab-old")
        val longAgo = System.currentTimeMillis() - 3 * 86_400_000L
        // Three days ago: stored straight in the cloud's log, as an earlier upload would have.
        (1L..5L).forEach { seq ->
            s.log.append(Event(EventId("old-$seq"), old, seq, Hlc(longAgo + seq, 0, old), Payload.TicketCleared(OrderKey("tkt:old$seq"))))
        }
        s.log.append(Event(EventId("old-6"), old, 6, Hlc(System.currentTimeMillis(), 0, old), Payload.TicketCleared(OrderKey("tkt:new"))))
        val fresh = tablet("tab-new", s)
        eventually("caught up to the head") { fresh.log.versionVector()[old] == 6L }
        assertEquals(listOf(6L), fresh.log.all().map { it.seq }, "only the recent event was sent")
        // And sync goes quiet rather than looping: the vector stays put.
        delay(600)
        assertEquals(6L, fresh.log.versionVector()[old])
    }

    @Test
    fun `the Postgres log keeps the same rules as the tablet log`() {
        val s = startServer()
        val d = DeviceId("tab-a")
        fun ev(seq: Long, id: String = "a-$seq") = Event(EventId(id), d, seq, Hlc(1_000 + seq, 0, d), Payload.TicketCleared(OrderKey("k")))
        assertTrue(s.log.append(ev(1)))
        assertTrue(s.log.append(ev(3)))
        assertEquals(1, s.log.versionVector()[d], "a gap holds the head back")
        assertTrue(s.log.append(ev(2)))
        assertEquals(3, s.log.versionVector()[d], "filling it catches up")
        assertFalse(s.log.append(ev(2)), "duplicate is a no-op")
        assertFailsWith<IllegalArgumentException> { s.log.append(ev(2, id = "other")) }
        assertEquals(listOf(2L, 3L), s.log.missingFrom(VersionVector().with(d, 1)).map { it.seq })
        assertEquals(Hlc(1_003, 0, d), s.log.maxHlc())
        assertEquals("ticket_cleared", s.ds.query("SELECT type FROM events WHERE event_id = 'a-1'") { it.getString(1) }.single())
        assertNull(s.ds.query("SELECT number_day FROM events WHERE event_id = 'a-1'") { it.getString(1) }.single())
    }
}
