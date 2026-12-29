package com.moonwake.kds.core.printer

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Makes this device look like a Fresh KDS unit to the Square Terminal (D-026), and hands
 * every received ticket to [onTicket] (which must store it durably before returning, NFR-REL-03).
 *
 * Plain java.net, so it runs on Android and the JVM. Ports are configurable for tests.
 */
class PrinterServer(
    private val onTicket: (ByteArray, from: String) -> Unit,
    private val log: (String) -> Unit = {},
    private val printPort: Int = StarProtocol.PRINT_PORT,
    private val statusPort: Int = StarProtocol.STATUS_PORT,
    private val discoveryPort: Int = StarProtocol.DISCOVERY_PORT,
    private val mac: ByteArray = byteArrayOf(0x02, 0x4D, 0x4B, 0x44, 0x53, 0x01),
    /** If no end marker arrives, a ticket is closed after this much silence. */
    private val idleMs: Int = 3_000,
) : AutoCloseable {
    private val running = AtomicBoolean(false)
    private val counter = EtbCounter()
    private val closeables = ArrayList<AutoCloseable>()

    fun start() {
        check(running.compareAndSet(false, true))
        val print = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(printPort)) }
        val status = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(statusPort)) }
        val discovery = runCatching {
            DatagramSocket(null).apply { reuseAddress = true; broadcast = true; bind(InetSocketAddress(discoveryPort)) }
        }.onFailure { log("Discovery port $discoveryPort unavailable: $it") }.getOrNull()
        synchronized(closeables) { closeables += listOfNotNull(print, status, discovery) }
        thread("printer-print") { acceptLoop(print, ::handlePrint) }
        thread("printer-status") { acceptLoop(status, ::handleStatus) }
        discovery?.let { d -> thread("printer-discovery") { discoveryLoop(d) } }
        log("Printer emulation ready: print $printPort, status $statusPort, discovery $discoveryPort")
    }

    override fun close() {
        running.set(false)
        synchronized(closeables) { closeables.forEach { runCatching { it.close() } }; closeables.clear() }
    }

    private fun acceptLoop(server: ServerSocket, handler: (Socket) -> Unit) {
        while (running.get()) {
            val s = try { server.accept() } catch (e: SocketException) { break }
            synchronized(closeables) { closeables += s }
            thread("printer-conn") {
                try { handler(s) } catch (e: Exception) { log("Connection error: $e") } finally {
                    runCatching { s.close() }; synchronized(closeables) { closeables -= s }
                }
            }
        }
    }

    private fun handlePrint(s: Socket) {
        val from = s.inetAddress.hostAddress ?: "?"
        val out = s.getOutputStream()
        val input = s.getInputStream()
        out.write(counter.frame())               // Fresh KDS greets with one status frame
        out.flush()
        s.soTimeout = idleMs                     // the Terminal may keep the connection open between tickets
        val stream = PrintStream(counter)
        val buf = ByteArray(16 * 1024)
        while (running.get()) {
            val n = try {
                input.read(buf)
            } catch (e: SocketTimeoutException) {
                stream.takePending()?.let { deliver(it, from, "after $idleMs ms of silence") }
                continue
            }
            if (n < 0) break
            val o = stream.feed(buf.copyOf(n))
            o.replies.forEach { out.write(it) }
            if (o.replies.isNotEmpty()) out.flush()
            o.tickets.forEach { deliver(it, from, "on end marker") }
        }
        stream.takePending()?.let { deliver(it, from, "at close") }
    }

    private fun deliver(ticket: ByteArray, from: String, how: String) {
        log("Ticket from $from, ${ticket.size} bytes ($how)")
        onTicket(ticket, from)
    }

    private fun handleStatus(s: Socket) {
        // Fresh KDS answers anything on the status port with one frame.
        s.soTimeout = 5_000
        val buf = ByteArray(256)
        val n = try { s.getInputStream().read(buf) } catch (e: SocketTimeoutException) { -1 }
        if (n > 0) s.getOutputStream().apply { write(counter.frame()); flush() }
    }

    private fun discoveryLoop(sock: DatagramSocket) {
        val buf = ByteArray(2048)
        while (running.get()) {
            val p = DatagramPacket(buf, buf.size)
            try { sock.receive(p) } catch (e: SocketException) { break }
            val data = p.data.copyOf(p.length)
            if (!StarProtocol.isDiscoveryQuery(data)) continue
            val ip = localAddressFor(p.address) ?: continue
            val reply = StarProtocol.freshDiscoveryReply(ip.address, mac)
            // Must come from the discovery port: StarIO ignores replies from any other port.
            runCatching { sock.send(DatagramPacket(reply, reply.size, p.address, p.port)) }
            log("Answered printer search from ${p.address.hostAddress} as Fresh KDS at ${ip.hostAddress}")
        }
    }

    private fun localAddressFor(peer: InetAddress): InetAddress? {
        runCatching {
            DatagramSocket().use { s -> s.connect(peer, discoveryPort); s.localAddress }
        }.getOrNull()?.takeIf { it is Inet4Address && !it.isAnyLocalAddress }?.let { return it }
        return NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
    }

    private fun thread(name: String, body: () -> Unit) =
        Thread(body, name).apply { isDaemon = true; start() }
}
