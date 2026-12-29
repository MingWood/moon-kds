package com.moonwake.kds.cloud

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.EventId
import com.moonwake.kds.core.model.Hlc
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.VersionVector
import com.moonwake.kds.core.sync.EventLog
import com.moonwake.kds.core.sync.Wire
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import javax.sql.DataSource

/**
 * The cloud's copy of the shop log, in Postgres (`kds.events`, `kds.device_cursors`). Same rules
 * as the tablet's SQLite log: an event is committed before [append] returns, and a device's head
 * only advances over gap-free seqs. So when the cloud acks a vector, every event under it is on
 * disk, and tablets may prune them (NFR-REL-07). The cloud itself never prunes.
 */
class PgEventLog(private val ds: DataSource) : EventLog {
    @Volatile private var vv: VersionVector =
        VersionVector(ds.query("SELECT device, seq FROM device_cursors") { DeviceId(it.getString(1)) to it.getLong(2) }.toMap())

    @Synchronized
    override fun append(event: Event): Boolean {
        val next = ds.tx { c ->
            val existing = c.query("SELECT event_id FROM events WHERE device = ? AND seq = ?", event.device.value, event.seq) { it.getString(1) }.singleOrNull()
            if (existing != null) {
                // Same device and seq but a different id would mean a corrupt or replayed device: refuse.
                require(existing == event.id.value) { "Conflicting event for ${event.device}#${event.seq}" }
                return@tx null
            }
            val p = event.payload
            val inserted = c.update(
                "INSERT INTO events(event_id, device, seq, hlc, wall_ms, type, order_key, number_day, body) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (event_id) DO NOTHING",
                event.id.value, event.device.value, event.seq, event.hlc.toString(), event.hlc.wallMs, typeOf(p),
                when (p) { is Payload.ForOrder -> p.order.value; is Payload.NumberAssigned -> p.order.value; else -> null },
                (p as? Payload.NumberAssigned)?.day,
                Wire.encodeEvent(event),
            )
            if (inserted == 0) return@tx null
            var top = vv[event.device]
            if (event.seq == top + 1) {
                val after = c.query("SELECT seq FROM events WHERE device = ? AND seq > ? ORDER BY seq", event.device.value, top) { it.getLong(1) }
                for (s in after) if (s == top + 1) top = s else break
                c.update(
                    "INSERT INTO device_cursors(device, seq) VALUES (?, ?) ON CONFLICT (device) DO UPDATE SET seq = excluded.seq, updated_at = now()",
                    event.device.value, top,
                )
            }
            vv.with(event.device, top)
        } ?: return false
        vv = next // only once the transaction committed
        return true
    }

    override fun contains(id: EventId): Boolean =
        ds.query("SELECT 1 FROM events WHERE event_id = ?", id.value) { it.getInt(1) }.isNotEmpty()

    override fun versionVector(): VersionVector = vv

    override fun missingFrom(peer: VersionVector, limit: Int): List<Event> {
        val out = ArrayList<Event>()
        val devices = ds.query("SELECT device FROM device_cursors ORDER BY device") { it.getString(1) }
        ds.connection.use { c ->
            for (d in devices) {
                if (out.size >= limit) break
                out += c.query(
                    "SELECT body FROM events WHERE device = ? AND seq > ? ORDER BY seq LIMIT ?",
                    d, peer[DeviceId(d)], (limit - out.size),
                ) { Wire.decodeEvent(it.getString(1)) }
            }
        }
        return out
    }

    /** The cloud never prunes, so it never has a floor of its own ([RelayLog] adds one for serving). */
    override fun raiseFloor(floor: VersionVector) = Unit

    override fun maxHlc(): Hlc? =
        ds.query("SELECT hlc FROM events WHERE wall_ms = (SELECT MAX(wall_ms) FROM events)") { Hlc.parse(it.getString(1)) }.maxOrNull()

    override fun all(): List<Event> =
        ds.query("SELECT body FROM events ORDER BY device, seq") { Wire.decodeEvent(it.getString(1)) }

    override fun size(): Int = ds.query("SELECT COUNT(*) FROM events") { it.getLong(1) }.single().toInt()

    /** Events for one order, any order (the fold sorts by HLC). */
    fun forOrder(key: String): List<Event> =
        ds.query("SELECT body FROM events WHERE order_key = ?", key) { Wire.decodeEvent(it.getString(1)) }

    /** The display-number claims made for one shop day. */
    fun numberClaims(day: String): List<Event> =
        ds.query("SELECT body FROM events WHERE number_day = ?", day) { Wire.decodeEvent(it.getString(1)) }

    /** Per device, the highest seq whose event is older than [wallMs] and at or under our head. */
    fun highestBefore(wallMs: Long): VersionVector {
        val raw = ds.query("SELECT device, MAX(seq) FROM events WHERE wall_ms < ? GROUP BY device", wallMs) { DeviceId(it.getString(1)) to it.getLong(2) }
        return VersionVector(raw.associate { (d, s) -> d to minOf(s, vv[d]) }.filterValues { it > 0 })
    }

    companion object {
        /** The payload's wire type, e.g. "ticket_bumped". */
        fun typeOf(p: Payload): String =
            if (p is Payload.Unknown) p.type else Regex(""""t":"([^"]+)"""").find(Wire.encodePayload(p))!!.groupValues[1]
    }
}

/**
 * What the cloud serves to tablets: everything it holds, except events older than [windowMs].
 * Those are below a floor, so a new or long-offline tablet catches up on recent days only
 * instead of downloading years of history (the cloud still keeps it all).
 */
class RelayLog(private val pg: PgEventLog, private val windowMs: Long, private val now: () -> Long) : EventLog by pg {
    override fun floor(): VersionVector = pg.highestBefore(now() - windowMs)

    override fun missingFrom(peer: VersionVector, limit: Int): List<Event> = pg.missingFrom(peer.merge(floor()), limit)
}

// ---------------------------------------------------------------------------------- tiny JDBC

internal fun bind(s: PreparedStatement, args: Array<out Any?>) {
    args.forEachIndexed { i, a ->
        when (a) {
            null -> s.setObject(i + 1, null)
            is Int -> s.setInt(i + 1, a)
            is Long -> s.setLong(i + 1, a)
            is Boolean -> s.setBoolean(i + 1, a)
            is String -> s.setString(i + 1, a)
            is Array<*> -> s.setArray(i + 1, s.connection.createArrayOf("text", a))
            else -> s.setObject(i + 1, a)
        }
    }
}

internal fun <T> Connection.query(sql: String, vararg args: Any?, row: (ResultSet) -> T): List<T> =
    prepareStatement(sql).use { s ->
        bind(s, args)
        s.executeQuery().use { rs -> buildList { while (rs.next()) add(row(rs)) } }
    }

internal fun Connection.update(sql: String, vararg args: Any?): Int =
    prepareStatement(sql).use { s -> bind(s, args); s.executeUpdate() }

internal fun <T> DataSource.query(sql: String, vararg args: Any?, row: (ResultSet) -> T): List<T> =
    connection.use { it.query(sql, *args, row = row) }

internal fun DataSource.update(sql: String, vararg args: Any?): Int = connection.use { it.update(sql, *args) }

/** Runs [block] in one transaction; commits if it returns, rolls back if it throws. */
internal fun <T> DataSource.tx(block: (Connection) -> T): T = connection.use { c ->
    val auto = c.autoCommit
    c.autoCommit = false
    try {
        block(c).also { c.commit() }
    } catch (e: Throwable) {
        runCatching { c.rollback() }
        throw e
    } finally {
        c.autoCommit = auto
    }
}
