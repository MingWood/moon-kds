package com.moonwake.kds.core.printer

/**
 * The parts of Star's LAN printer protocol a Square Terminal uses, answered the way a
 * Fresh KDS tablet answers them (recorded with tools/printer-capture/probe.py, D-026).
 */
object StarProtocol {
    const val DISCOVERY_PORT = 22222
    const val PRINT_PORT = 9100
    const val STATUS_PORT = 9101

    private val MAGIC = "STR_BCAST".encodeToByteArray()

    fun isDiscoveryQuery(data: ByteArray): Boolean =
        data.size >= MAGIC.size && MAGIC.indices.all { data[it] == MAGIC[it] }

    /**
     * Fresh KDS's 302-byte discovery reply: Star layout with manufacturer "Fresh", command set
     * "Fresh", model "KDS"; MAC, IP, mask and gateway are ours. Bytes 0xF0 onwards were zero
     * in the part of the recording we have seen.
     */
    fun freshDiscoveryReply(ip: ByteArray, mac: ByteArray, mask: ByteArray = byteArrayOf(-1, -1, -1, 0)): ByteArray {
        require(ip.size == 4 && mac.size == 6 && mask.size == 4)
        val r = ByteArray(302)
        MAGIC.copyInto(r, 0)
        mac.copyInto(r, 0x4E)
        ip.copyInto(r, 0x58)
        "DHCP".encodeToByteArray().copyInto(r, 0x5C)
        mask.copyInto(r, 0x6C)
        byteArrayOf(ip[0], ip[1], ip[2], 1).copyInto(r, 0x70)
        "Fresh".encodeToByteArray().copyInto(r, 0x8C)
        "Fresh".encodeToByteArray().copyInto(r, 0xAC)
        "KDS".encodeToByteArray().copyInto(r, 0xCC)
        return r
    }

    /** 11-byte LAN-form ASB status frame: online, cover closed, paper OK, with the ETB counter. */
    fun asbFrame(etb: Int, justPrinted: Boolean = false): ByteArray {
        val c = etb and 0x1F
        val b7 = ((c and 0x07) shl 1) or ((c and 0x18) shl 2)
        return byteArrayOf(0x23, 0x86.toByte(), if (justPrinted) 0x02 else 0x00, 0, 0, 0, 0, b7.toByte(), 0, 0, 0)
    }

    fun decodeEtb(b7: Int): Int = ((b7 shr 1) and 0x07) or ((b7 shr 2) and 0x18)
}

/**
 * Follows one print-port connection: splits the stream into tickets on Star's document
 * start/end markers (ESC GS ETX 3 / 4), counts ETBs outside raster data, and says which
 * status replies to send. Chunks can split commands anywhere.
 */
class PrintStream(private val counter: EtbCounter) {
    private val buf = java.io.ByteArrayOutputStream()
    private var scan = 0
    private var docStart = -1
    private var raster = false
    private var data = ByteArray(0)

    data class Output(val tickets: List<ByteArray>, val replies: List<ByteArray>)

    fun feed(chunk: ByteArray): Output {
        buf.write(chunk)
        data = buf.toByteArray()
        val tickets = ArrayList<ByteArray>()
        val replies = ArrayList<ByteArray>()
        var i = scan
        val n = data.size
        fun u(k: Int) = data[k].toInt() and 0xFF
        loop@ while (i < n) {
            val b = u(i)
            if (raster && b == 0x62) {                                     // 'b' n1 n2 <data>: raster line
                if (i + 3 > n) break@loop
                val len = u(i + 1) or (u(i + 2) shl 8)
                if (i + 3 + len > n) break@loop
                i += 3 + len; continue
            }
            if (b == 0x1B) {
                if (i + 1 >= n) break@loop
                when (u(i + 1)) {
                    0x1D -> {                                              // ESC GS ...
                        if (i + 2 >= n) break@loop
                        if (u(i + 2) == 0x03) {                            // ESC GS ETX s n1 n2
                            if (i + 5 >= n) break@loop
                            when (u(i + 3)) {
                                3 -> docStart = i
                                4 -> if (docStart >= 0) {
                                    tickets += data.copyOfRange(docStart, i + 6); docStart = -1
                                }
                            }
                            i += 6; continue@loop
                        }
                        i += 3; continue@loop
                    }
                    0x1E -> {                                              // ESC RS x n
                        if (i + 3 >= n) break@loop
                        if (u(i + 2) == 0x45) counter.reset()              // ESC RS E n: reset ETB counter
                        i += 4; continue@loop
                    }
                    0x06 -> {                                              // ESC ACK SOH: status request
                        if (i + 2 >= n) break@loop
                        if (u(i + 2) == 0x01) replies += counter.frame()
                        i += 3; continue@loop
                    }
                    0x2A -> {                                              // ESC * r X
                        if (i + 3 >= n) break@loop
                        if (u(i + 2) == 0x72) {
                            if (u(i + 3) == 0x41) raster = true else if (u(i + 3) == 0x42) raster = false
                        }
                        i += 4; continue@loop
                    }
                    else -> { i += 2; continue@loop }
                }
            }
            if (b == 0x17 && !raster) counter.bump()                       // ETB: end of a block
            i++
        }
        scan = i
        compact()
        return Output(tickets, replies)
    }

    /** Bytes of an unfinished ticket, for a connection that closes without the end marker. */
    fun pending(): ByteArray? = if (docStart >= 0) data.copyOfRange(docStart, data.size) else null

    /** Hands over an unfinished ticket (after a long silence) so it isn't delivered twice. */
    fun takePending(): ByteArray? = pending()?.also { docStart = -1 }

    private fun compact() {
        // Drop bytes no longer needed, so a long-lived connection doesn't grow without bound.
        val keepFrom = if (docStart >= 0) docStart else scan
        if (keepFrom > 64 * 1024) {
            val rest = data.copyOfRange(keepFrom, data.size)
            buf.reset(); buf.write(rest)
            scan -= keepFrom
            if (docStart >= 0) docStart -= keepFrom
            data = rest
        }
    }
}

/** Printer-wide ETB counter, shared by the print and status ports (StarIO reads it to confirm jobs). */
class EtbCounter {
    private var etb = 0
    private var justPrinted = false

    @Synchronized fun reset() { etb = 0; justPrinted = false }
    @Synchronized fun bump() { etb = (etb + 1) and 0x1F; justPrinted = true }
    @Synchronized fun frame(): ByteArray = StarProtocol.asbFrame(etb, justPrinted)
    @Synchronized fun value(): Int = etb
}
