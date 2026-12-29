package com.moonwake.kds.core.printer

import com.moonwake.kds.core.ingest.IngestResult
import com.moonwake.kds.core.ingest.TicketIngest
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun fixture(name: String): ByteArray =
    PrintStreamTest::class.java.getResourceAsStream("/tickets/$name")!!.readBytes()

private fun freePort(): Int = ServerSocket(0).use { it.localPort }

class PrintStreamTest {
    private val t1 = fixture("fresh_kitchen_ticket_1.bin")

    @Test
    fun `splits a real ticket on the document markers, even in tiny chunks`() {
        val s = PrintStream(EtbCounter())
        val tickets = ArrayList<ByteArray>()
        for (i in t1.indices step 7) tickets += s.feed(t1.copyOfRange(i, minOf(i + 7, t1.size))).tickets
        assertEquals(1, tickets.size)
        assertTrue(TicketIngest().ingest(tickets[0]) is IngestResult.Order)
        assertNull(s.pending())
    }

    @Test
    fun `two tickets on one connection come out separately`() {
        val s = PrintStream(EtbCounter())
        val out = s.feed(t1 + fixture("fresh_kitchen_ticket_2_mixed.bin")).tickets
        assertEquals(2, out.size)
    }

    @Test
    fun `counts ETBs outside raster data and answers status requests`() {
        val c = EtbCounter()
        val s = PrintStream(c)
        val o = s.feed(byteArrayOf(0x1B, 0x1E, 0x45, 0) + byteArrayOf(0x1B, 0x2A, 0x72, 0x41, 0x62, 2, 0, 0x17, 0x17, 0x1B, 0x2A, 0x72, 0x42) +
            byteArrayOf(0x17, 0x1B, 0x06, 0x01))
        assertEquals(1, c.value())
        assertContentEquals(StarProtocol.asbFrame(1, true), o.replies.single())
    }

    @Test
    fun `asb counter bits round-trip`() {
        for (c in 0 until 32) {
            val f = StarProtocol.asbFrame(c)
            assertEquals(c, StarProtocol.decodeEtb(f[7].toInt() and 0xFF))
        }
    }

    @Test
    fun `discovery reply looks like Fresh KDS`() {
        val r = StarProtocol.freshDiscoveryReply(byteArrayOf(192.toByte(), 168.toByte(), 4, 50), ByteArray(6) { it.toByte() })
        assertEquals(302, r.size)
        assertEquals("Fresh", r.copyOfRange(0x8C, 0x91).decodeToString())
        assertEquals("KDS", r.copyOfRange(0xCC, 0xCF).decodeToString())
        assertContentEquals(byteArrayOf(192.toByte(), 168.toByte(), 4, 50), r.copyOfRange(0x58, 0x5C))
        assertContentEquals(byteArrayOf(192.toByte(), 168.toByte(), 4, 1), r.copyOfRange(0x70, 0x74))
    }
}

class PrinterServerTest {
    private val received = LinkedBlockingQueue<ByteArray>()
    private val pp = freePort()
    private val sp = freePort()
    private val dp = freePort()
    private val server = PrinterServer({ b, _ -> received.put(b) }, printPort = pp, statusPort = sp, discoveryPort = dp, idleMs = 500)
        .also { it.start() }

    @AfterTest fun stop() = server.close()

    @Test
    fun `greets, then receives a real ticket over TCP`() {
        Socket("127.0.0.1", pp).use { s ->
            s.soTimeout = 2_000
            val greet = ByteArray(11)
            s.getInputStream().readNBytes(greet, 0, 11)
            assertContentEquals(StarProtocol.asbFrame(0), greet)
            s.getOutputStream().write(fixture("fresh_kitchen_ticket_1.bin"))
            val t = assertNotNull(received.poll(3, TimeUnit.SECONDS))
            val order = assertIs<IngestResult.Order>(TicketIngest().ingest(t))
            assertEquals(4, order.payload.lines.size)
        }
    }

    @Test
    fun `a ticket without its end marker is still delivered after silence`() {
        val t = fixture("fresh_kitchen_ticket_2_mixed.bin")
        val cut = t.copyOfRange(0, t.size - 6) // drop the final ESC GS ETX 4 0 0
        Socket("127.0.0.1", pp).use { s ->
            s.getOutputStream().write(cut)
            val got = assertNotNull(received.poll(3, TimeUnit.SECONDS))
            assertIs<IngestResult.Order>(TicketIngest().ingest(got))
        }
    }

    @Test
    fun `status port answers with one frame`() {
        Socket("127.0.0.1", sp).use { s ->
            s.soTimeout = 2_000
            s.getOutputStream().write(byteArrayOf(0x32) + ByteArray(50))
            val r = s.getInputStream().readAllBytes()
            assertContentEquals(StarProtocol.asbFrame(0), r)
        }
    }

    @Test
    fun `answers the printer search from the discovery port`() {
        DatagramSocket(InetSocketAddress(0)).use { c ->
            c.soTimeout = 2_000
            val q = "STR_BCAST".encodeToByteArray() + ByteArray(7) + "RQ1.0.0".encodeToByteArray() + byteArrayOf(0, 0, 0x1C, 0x64, 0x31)
            c.send(DatagramPacket(q, q.size, InetAddress.getLoopbackAddress(), dp))
            val p = DatagramPacket(ByteArray(1024), 1024)
            c.receive(p)
            assertEquals(dp, p.port, "reply comes from the discovery port")
            assertEquals(302, p.length)
            assertEquals("KDS", p.data.copyOfRange(0xCC, 0xCF).decodeToString())
        }
    }
}
