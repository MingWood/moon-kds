package com.moonwake.kds.app

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Printer emulation status for the status bar. */
data class PrinterStatus(
    val listening: Boolean = false,
    val ip: String? = null,
    val searchesAnswered: Int = 0,
    val lastSearchFrom: String? = null,
    val lastError: String? = null,
)

/**
 * Received tickets, newest first. Every raw job is written to disk before it is shown
 * (FR-ORD-12, NFR-REL-03), and the last [KEEP] are reloaded on start.
 */
object TicketStore {
    const val KEEP = 200

    private val _tickets = MutableStateFlow<List<TicketUi>>(emptyList())
    val tickets: StateFlow<List<TicketUi>> = _tickets.asStateFlow()

    private val _status = MutableStateFlow(PrinterStatus())
    val status: StateFlow<PrinterStatus> = _status.asStateFlow()

    @Volatile private var dir: File? = null

    @Synchronized
    fun init(filesDir: File) {
        if (dir != null) return
        val d = File(filesDir, "tickets").apply { mkdirs() }
        dir = d
        val files = d.listFiles { f -> f.name.endsWith(".bin") }.orEmpty().sortedByDescending { it.name }.take(KEEP)
        _tickets.value = files.mapNotNull { f -> runCatching { fromFile(f) }.getOrNull() }
    }

    /** Called from the printer thread for each job. */
    fun received(data: ByteArray, from: String, nowMs: Long = System.currentTimeMillis()) {
        val id = "${nowMs}_${from.replace('.', '-').replace(':', '-')}"
        dir?.let { d ->
            val f = File(d, "$id.bin")
            java.io.FileOutputStream(f).use { out -> out.write(data); out.fd.sync() }
            prune(d)
        }
        val ui = TicketMapper.map(id, nowMs, from, data)
        _tickets.update { (listOf(ui) + it).take(KEEP) }
    }

    fun updateStatus(f: (PrinterStatus) -> PrinterStatus) = _status.update(f)

    private fun fromFile(f: File): TicketUi {
        val parts = f.nameWithoutExtension.split('_', limit = 2)
        val ms = parts[0].toLongOrNull() ?: f.lastModified()
        val from = parts.getOrNull(1)?.replace('-', '.') ?: "?"
        return TicketMapper.map(f.nameWithoutExtension, ms, from, f.readBytes())
    }

    /** Deletes raw tickets older than 14 days (NFR-REL-07 asks for at least 7 days on the tablet). */
    private fun prune(d: File) {
        val cutoff = System.currentTimeMillis() - 14L * 24 * 3600 * 1000
        d.listFiles { f -> f.name.endsWith(".bin") }.orEmpty()
            .filter { (it.nameWithoutExtension.substringBefore('_').toLongOrNull() ?: Long.MAX_VALUE) < cutoff }
            .forEach { it.delete() }
    }
}
