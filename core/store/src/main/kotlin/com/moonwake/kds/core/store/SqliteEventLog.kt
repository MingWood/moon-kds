package com.moonwake.kds.core.store

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.EventId
import com.moonwake.kds.core.model.Hlc
import com.moonwake.kds.core.model.VersionVector
import com.moonwake.kds.core.sync.EventLog
import com.moonwake.kds.core.sync.Wire

/**
 * The tablet's durable [EventLog] (§7.2, NFR-REL-03). Each event is one row, stored as its
 * wire JSON, written in its own transaction: when [append] returns, the event is on disk.
 *
 * The version vector is persisted in `heads` in the same transaction and only advances over
 * gap-free seqs, exactly like [com.moonwake.kds.core.sync.InMemoryEventLog]. Events after a gap
 * are stored and served to peers; the head catches up once the gap fills.
 *
 * Pruning (NFR-REL-07) deletes an event only when it is older than the cutoff AND the cloud
 * has acknowledged it, and never above our own head. A pruned event that arrives again is a
 * no-op, because its seq is at or below the head.
 */
class SqliteEventLog(private val db: SqlDb) : EventLog, AutoCloseable {
    @Volatile private var vv: VersionVector

    init {
        db.transaction {
            db.exec("CREATE TABLE IF NOT EXISTS meta(k TEXT PRIMARY KEY, v TEXT NOT NULL)")
            val version = db.query("SELECT v FROM meta WHERE k = 'schema'") { it.string(0) }.singleOrNull()
            when (version) {
                null -> {
                    db.exec(
                        "CREATE TABLE events(device TEXT NOT NULL, seq INTEGER NOT NULL, id TEXT NOT NULL UNIQUE, " +
                            "wall_ms INTEGER NOT NULL, body TEXT NOT NULL, PRIMARY KEY(device, seq))",
                    )
                    db.exec("CREATE INDEX events_wall ON events(wall_ms)")
                    db.exec("CREATE TABLE heads(device TEXT PRIMARY KEY, seq INTEGER NOT NULL)")
                    db.exec("INSERT INTO meta(k, v) VALUES('schema', ?)", SCHEMA.toString())
                }
                SCHEMA.toString() -> Unit
                else -> error("event log schema $version is newer than this app ($SCHEMA)")
            }
        }
        vv = VersionVector(db.query("SELECT device, seq FROM heads") { DeviceId(it.string(0)) to it.long(1) }.toMap())
    }

    @Synchronized
    override fun append(event: Event): Boolean {
        val d = event.device.value
        val next = db.transaction {
            val existing = db.query("SELECT id FROM events WHERE device = ? AND seq = ?", d, event.seq) { it.string(0) }.singleOrNull()
            if (existing != null) {
                // Same device and seq but a different id would mean a corrupt or replayed device: refuse.
                require(existing == event.id.value) { "Conflicting event for ${event.device}#${event.seq}" }
                return@transaction null
            }
            if (event.seq <= vv[event.device]) return@transaction null // held before, since pruned
            if (contains(event.id)) return@transaction null
            db.exec(
                "INSERT INTO events(device, seq, id, wall_ms, body) VALUES(?, ?, ?, ?, ?)",
                d, event.seq, event.id.value, event.hlc.wallMs, Wire.encodeEvent(event),
            )
            var top = vv[event.device]
            if (event.seq == top + 1) {
                val after = db.query("SELECT seq FROM events WHERE device = ? AND seq > ? ORDER BY seq", d, top) { it.long(0) }
                for (s in after) if (s == top + 1) top = s else break
                db.exec("INSERT INTO heads(device, seq) VALUES(?, ?) ON CONFLICT(device) DO UPDATE SET seq = excluded.seq", d, top)
            }
            vv.with(event.device, top)
        } ?: return false
        vv = next // only once the transaction committed
        return true
    }

    override fun contains(id: EventId): Boolean =
        db.query("SELECT 1 FROM events WHERE id = ?", id.value) { it.long(0) }.isNotEmpty()

    override fun versionVector(): VersionVector = vv

    override fun missingFrom(peer: VersionVector, limit: Int): List<Event> {
        val out = ArrayList<Event>()
        val devices = db.query("SELECT DISTINCT device FROM events ORDER BY device") { it.string(0) }
        for (d in devices) {
            if (out.size >= limit) break
            out += db.query(
                "SELECT body FROM events WHERE device = ? AND seq > ? ORDER BY seq LIMIT ?",
                d, peer[DeviceId(d)], (limit - out.size).toLong(),
            ) { Wire.decodeEvent(it.string(0)) }
        }
        return out
    }

    /** Below the lowest seq we still hold, or our head if we hold none: what pruning removed. */
    override fun floor(): VersionVector {
        val lowest = db.query("SELECT device, MIN(seq) FROM events GROUP BY device") { DeviceId(it.string(0)) to it.long(1) }.toMap()
        return VersionVector(vv.entries.mapValues { (d, head) -> minOf(head, (lowest[d] ?: (head + 1)) - 1) }.filterValues { it > 0 })
    }

    @Synchronized
    override fun raiseFloor(floor: VersionVector) {
        val next = db.transaction {
            var out = vv
            for ((device, f) in floor.entries) {
                var top = maxOf(out[device], f)
                if (top == out[device]) continue
                val after = db.query("SELECT seq FROM events WHERE device = ? AND seq > ? ORDER BY seq", device.value, top) { it.long(0) }
                for (s in after) if (s == top + 1) top = s else break
                db.exec("INSERT INTO heads(device, seq) VALUES(?, ?) ON CONFLICT(device) DO UPDATE SET seq = excluded.seq", device.value, top)
                out = out.with(device, top)
            }
            out
        }
        vv = next
    }

    override fun maxHlc(): Hlc? =
        db.query("SELECT body FROM events WHERE wall_ms = (SELECT MAX(wall_ms) FROM events)") { Wire.decodeEvent(it.string(0)).hlc }.maxOrNull()

    override fun all(): List<Event> =
        db.query("SELECT body FROM events ORDER BY device, seq") { Wire.decodeEvent(it.string(0)) }

    override fun size(): Int = db.query("SELECT COUNT(*) FROM events") { it.long(0) }.single().toInt()

    /**
     * Deletes events older than [olderThanWallMs] (by HLC wall time) that the cloud has
     * acknowledged in [cloudAck]. Never deletes above our own gap-free head. Returns the count.
     */
    @Synchronized
    fun prune(olderThanWallMs: Long, cloudAck: VersionVector): Int = db.transaction {
        var n = 0
        for ((device, head) in vv.entries) {
            val upTo = minOf(head, cloudAck[device])
            if (upTo <= 0) continue
            val before = db.query("SELECT COUNT(*) FROM events WHERE device = ? AND seq <= ? AND wall_ms < ?", device.value, upTo, olderThanWallMs) { it.long(0) }.single()
            if (before > 0) db.exec("DELETE FROM events WHERE device = ? AND seq <= ? AND wall_ms < ?", device.value, upTo, olderThanWallMs)
            n += before.toInt()
        }
        n
    }

    override fun close() = db.close()

    companion object {
        const val SCHEMA = 1

        /** Opens the log in a SQLite file through JDBC (JVM and tests). */
        fun open(path: String) = SqliteEventLog(JdbcSqlDb.open(path))
    }
}
