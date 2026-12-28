package com.moonwake.kds.core.engine

import com.moonwake.kds.core.ingest.IngestResult
import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.store.SqliteEventLog
import com.moonwake.kds.core.sync.Frame
import com.moonwake.kds.core.sync.Link
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

private fun fixture(name: String) = KdsEngineTest::class.java.getResourceAsStream("/tickets/$name")!!.readBytes()

private class MemLink(override val remote: DeviceId, private val out: Channel<Frame>, override val incoming: Channel<Frame>) : Link {
    override suspend fun send(frame: Frame) { out.send(frame) }
    override fun close() { out.close(); incoming.close() }
}

class KdsEngineTest {
    private val dir: File = Files.createTempDirectory("engine").toFile()
    private val scopes = ArrayList<CoroutineScope>()
    private val logs = ArrayList<SqliteEventLog>()
    private val t1 = fixture("fresh_kitchen_ticket_1.bin")
    private val t2 = fixture("fresh_kitchen_ticket_2_mixed.bin")
    private val zone = ZoneId.of("America/Los_Angeles")

    @AfterTest
    fun cleanup() { scopes.forEach { it.cancel() }; logs.forEach { runCatching { it.close() } }; dir.deleteRecursively() }

    private fun engine(name: String, clock: AtomicLong = AtomicLong(System.currentTimeMillis())): KdsEngine {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
        val log = SqliteEventLog.open(File(dir, "$name.db").path).also { logs += it }
        return KdsEngine(DeviceId(name), log, scope, zone, now = { clock.get() }, antiEntropyMs = 200).also { it.start() }
    }

    private fun connect(a: KdsEngine, b: KdsEngine): List<Job> {
        val ab = Channel<Frame>(Channel.UNLIMITED); val ba = Channel<Frame>(Channel.UNLIMITED)
        return listOf(a.node.attach(MemLink(b.device, ab, ba)), b.node.attach(MemLink(a.device, ba, ab)))
    }

    private fun waitUntil(what: String, cond: () -> Boolean) = runBlocking {
        val end = System.currentTimeMillis() + 10_000
        while (!cond()) { if (System.currentTimeMillis() > end) fail("timed out: $what"); delay(20) }
    }

    private fun numbers(e: KdsEngine) = e.state.value.orders.associate { it.view.key to it.displayNumber }

    @Test
    fun `a printed ticket becomes a numbered order that survives a restart`() {
        val e = engine("tab-a")
        assertTrue(e.startedEmpty)
        assertIs<IngestResult.Order>(e.ingest(t1))
        waitUntil("numbered") { e.state.value.orders.singleOrNull()?.displayNumber == 1 }
        val size = e.log.size()
        logs.single().close(); logs.clear(); scopes.forEach { it.cancel() }; scopes.clear()

        val again = engine("tab-a")
        assertEquals(false, again.startedEmpty)
        val o = again.state.value.orders.single()
        assertEquals(1, o.displayNumber)
        assertEquals("Ming", o.view.customerName)
        runBlocking { delay(300) }
        assertEquals(size, again.log.size(), "no second claim after a restart")
    }

    @Test
    fun `both ingest tablets print the same ticket - one order, one number, on both`() {
        val a = engine("tab-a"); val b = engine("tab-b")
        connect(a, b)
        a.ingest(t1); b.ingest(t1)
        waitUntil("converged") {
            listOf(a, b).all { it.state.value.orders.size == 1 && it.state.value.orders.single().displayNumber != null } &&
                a.log.versionVector() == b.log.versionVector()
        }
        assertEquals(numbers(a), numbers(b))
        b.ingest(t2)
        waitUntil("second order") { listOf(a, b).all { e -> e.state.value.orders.size == 2 && e.state.value.orders.all { it.displayNumber != null } } }
        assertEquals(setOf(1, 2), numbers(a).values.toSet())
        assertEquals(numbers(a), numbers(b))
    }

    @Test
    fun `a clash made while apart is settled when the tablets meet - the earlier order keeps its number`() {
        val a = engine("tab-a", AtomicLong(1_000_000)); val b = engine("tab-b", AtomicLong(2_000_000))
        a.ingest(t1); b.ingest(t2)
        waitUntil("both numbered alone") { listOf(a, b).all { e -> e.state.value.orders.singleOrNull()?.displayNumber == 1 } }
        val first = a.state.value.orders.single().view.key
        connect(a, b)
        waitUntil("settled") {
            listOf(a, b).all { e -> e.state.value.orders.size == 2 && e.state.value.orders.all { it.displayNumber != null } } &&
                a.log.versionVector() == b.log.versionVector()
        }
        assertEquals(numbers(a), numbers(b))
        assertEquals(1, numbers(a)[first], "the earlier order keeps #1")
        assertEquals(setOf(1, 2), numbers(a).values.toSet())
    }

    @Test
    fun `local actions are durable and change the state`() {
        val e = engine("tab-a")
        val key = (e.ingest(t2) as IngestResult.Order).payload.order
        e.submit(Payload.TicketCleared(key))
        assertTrue(e.state.value.orders.single().view.cleared)
        assertEquals(0, e.prune(), "nothing is pruned without a cloud acknowledgement")
    }
}
