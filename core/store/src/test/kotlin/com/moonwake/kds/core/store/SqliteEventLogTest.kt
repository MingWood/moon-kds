package com.moonwake.kds.core.store

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.EventId
import com.moonwake.kds.core.model.Hlc
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.VersionVector
import com.moonwake.kds.core.sync.LogOpener
import com.moonwake.kds.core.sync.ShopSimulation
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SqliteEventLogTest {
    @TempDir lateinit var dir: Path
    private val a = DeviceId("tab-a")
    private val b = DeviceId("tab-b")
    private val day = 86_400_000L

    private fun ev(d: DeviceId, seq: Long, wall: Long = 1_000 + seq) =
        Event(EventId("${d.value}-$seq"), d, seq, Hlc(wall, 0, d), Payload.TicketCleared(OrderKey("k$seq")))

    private fun open() = SqliteEventLog.open(dir.resolve("events.db").toString())

    @Test
    fun `opens in WAL mode with synchronous FULL`() {
        JdbcSqlDb.open(dir.resolve("p.db").toString()).use { db ->
            assertEquals("wal", db.query("PRAGMA journal_mode") { it.string(0) }.single().lowercase())
            assertEquals(2L, db.query("PRAGMA synchronous") { it.long(0) }.single()) // 2 = FULL
        }
    }

    @Test
    fun `events and the version vector survive close and reopen`() {
        open().use { log ->
            (1L..5L).forEach { assertTrue(log.append(ev(a, it))) }
            assertTrue(log.append(ev(b, 1)))
        }
        open().use { log ->
            assertEquals(VersionVector().with(a, 5).with(b, 1), log.versionVector())
            assertEquals(6, log.size())
            assertEquals((1L..5L).map { ev(a, it) } + ev(b, 1), log.all())
            assertFalse(log.append(ev(a, 3)), "still a duplicate after reopen")
            assertTrue(log.append(ev(a, 6)))
            assertEquals(6, log.versionVector()[a])
        }
    }

    @Test
    fun `the vector only advances over gap-free seqs, and a filled gap catches up`() {
        open().use { log ->
            log.append(ev(a, 1)); log.append(ev(a, 3)); log.append(ev(a, 4))
            assertEquals(1, log.versionVector()[a])
            assertEquals(listOf(3L, 4L), log.missingFrom(VersionVector().with(a, 1)).map { it.seq }, "events past a gap are still served")
        }
        open().use { log ->
            assertEquals(1, log.versionVector()[a], "persisted head respects the gap")
            log.append(ev(a, 2))
            assertEquals(4, log.versionVector()[a])
        }
        open().use { assertEquals(4, it.versionVector()[a]) }
    }

    @Test
    fun `duplicates are no-ops and conflicting events are refused`() {
        open().use { log ->
            assertTrue(log.append(ev(a, 1)))
            assertFalse(log.append(ev(a, 1)))
            assertEquals(1, log.size())
            val forged = ev(a, 1).copy(id = EventId("other"))
            assertFailsWith<IllegalArgumentException> { log.append(forged) }
            assertEquals(1, log.size())
            assertTrue(log.contains(EventId("tab-a-1")))
            assertFalse(log.contains(EventId("other")))
        }
    }

    @Test
    fun `missingFrom honours the limit and the peer vector`() {
        open().use { log ->
            (1L..10L).forEach { log.append(ev(a, it)); log.append(ev(b, it)) }
            val got = log.missingFrom(VersionVector().with(a, 8), limit = 5)
            assertEquals(listOf(a to 9L, a to 10L, b to 1L, b to 2L, b to 3L), got.map { it.device to it.seq })
        }
    }

    @Test
    fun `prune deletes only old events that the cloud acknowledged`() {
        val now = 30 * day
        open().use { log ->
            (1L..6L).forEach { log.append(ev(a, it, wall = now - 10 * day + it)) } // old
            (7L..8L).forEach { log.append(ev(a, it, wall = now - 1 * day)) } // recent
            (1L..3L).forEach { log.append(ev(b, it, wall = now - 10 * day)) } // old, never acked
            log.append(ev(a, 10, wall = now - 10 * day)) // old but after a gap: above our head

            val cutoff = now - 7 * day
            val ack = VersionVector().with(a, 4).with(DeviceId("tab-c"), 99)
            assertEquals(4, log.prune(cutoff, ack))
            assertEquals((5L..8L).toList() + 10L, log.all().filter { it.device == a }.map { it.seq }, "unacked and recent stay")
            assertEquals(3, log.all().count { it.device == b }, "unacked device untouched")

            // Even a full ack never prunes recent events, or anything above our gap-free head.
            assertEquals(3, log.prune(cutoff, VersionVector().with(a, 100).with(b, 1))) // a#5, a#6, b#1
            assertEquals(listOf(7L, 8L, 10L), log.all().filter { it.device == a }.map { it.seq })
            assertEquals(listOf(2L, 3L), log.all().filter { it.device == b }.map { it.seq })
            assertEquals(8, log.versionVector()[a])

            // A pruned event that arrives again (peer still had it) is a no-op, not a re-insert.
            assertFalse(log.append(ev(a, 2, wall = now - 10 * day + 2)))
            assertEquals(5, log.size())
        }
        open().use { assertEquals(8, it.versionVector()[a], "head survives pruning and reopen") }
    }

    @Test
    fun `a new tablet joining after pruning skips to the floor instead of looping`() {
        val now = 30 * day
        val old = open().apply {
            (1L..6L).forEach { append(ev(a, it, wall = now - 10 * day)) }
            (7L..9L).forEach { append(ev(a, it, wall = now)) }
            prune(now - 7 * day, VersionVector().with(a, 9))
        }
        assertEquals(VersionVector().with(a, 6), old.floor())
        val fresh = SqliteEventLog.open(dir.resolve("new.db").toString())
        val r1 = com.moonwake.kds.core.sync.Replica(DeviceId("tab-old"), old, { now }, kotlin.random.Random(1))
        val r2 = com.moonwake.kds.core.sync.Replica(DeviceId("tab-new"), fresh, { now }, kotlin.random.Random(2))
        // Pump frames both ways until quiet; a loop would never get there.
        var toR1 = listOf<com.moonwake.kds.core.sync.Frame>(r2.hello())
        var rounds = 0
        while (toR1.isNotEmpty()) {
            val toR2 = toR1.flatMap { r1.handle(it) }
            toR1 = toR2.flatMap { r2.handle(it) }
            check(++rounds < 20) { "sync did not settle" }
        }
        assertEquals(9, fresh.versionVector()[a], "head moved over the floor and the served events")
        assertEquals(listOf(7L, 8L, 9L), fresh.all().map { it.seq })
        fresh.close(); old.close()
        SqliteEventLog.open(dir.resolve("new.db").toString()).use { assertEquals(9, it.versionVector()[a], "raised floor is durable") }
    }

    @Test
    fun `a failed transaction leaves nothing behind`() {
        JdbcSqlDb.open(dir.resolve("t.db").toString()).use { db ->
            db.exec("CREATE TABLE t(x INTEGER)")
            assertFailsWith<IllegalStateException> {
                db.transaction { db.exec("INSERT INTO t VALUES(1)"); error("power cut") }
            }
            assertEquals(0L, db.query("SELECT COUNT(*) FROM t") { it.long(0) }.single())
        }
    }

    @Test
    fun `the shop simulation converges over SQLite, with reboots reopening the database file`() {
        for (seed in listOf(3, 11, 29)) {
            val opener = LogOpener { d -> SqliteEventLog.open(dir.resolve("sim-$seed-${d.value}.db").toString()) }
            ShopSimulation(opener).run(seed, steps = 400)
        }
    }
}
