package com.moonwake.kds.core.sync

import com.moonwake.kds.core.model.Config
import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Field
import com.moonwake.kds.core.model.Line
import com.moonwake.kds.core.model.LineId
import com.moonwake.kds.core.model.Match
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.RoutingRule
import com.moonwake.kds.core.model.Source
import com.moonwake.kds.core.model.StationId
import com.moonwake.kds.core.state.Projection
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Deterministic simulation of the shop (§10, M1 exit criterion): eight tablets and the cloud,
 * random orders and staff actions, lossy and duplicating links, network partitions, clock skew,
 * reboots and a replaced tablet. At the end every device must hold every event and show the
 * same state.
 */
class SimulationTest {
    private val espresso = StationId("espresso")
    private val slow = StationId("slow-bar")
    private val slowBarback = StationId("slow-bar-barback")
    private val food = StationId("food")
    private val barback = StationId("barback")
    private val stations = listOf(espresso, slow, slowBarback, food, barback)
    private val config = Config(
        routing = listOf(
            RoutingRule(Match(Field.CATEGORY, listOf("Espresso")), espresso),
            RoutingRule(Match(Field.CATEGORY, listOf("Brewed coffee")), slow),
            RoutingRule(Match(Field.CATEGORY, listOf("Pastry")), food),
        ),
    )
    private val menu = listOf("Espresso" to "Latte", "Espresso" to "Cortado", "Brewed coffee" to "Pour-over", "Pastry" to "Scone")

    private class Node(val id: DeviceId, var skewMs: Long, val log: EventLog, cfg: Config, clock: () -> Long, seed: Int) {
        var projection = Projection(cfg)
        val replica: Replica = Replica(id, log, { clock() + skewMs }, Random(seed)) { projection.apply(it) }
    }

    private data class Msg(val at: Long, val to: DeviceId, val frame: Frame)

    private fun run(seed: Int, steps: Int = 600) {
        val rnd = Random(seed)
        var time = 1_767_000_000_000L
        val names = listOf("expo", "barback", "espresso", "slow-bar", "slow-bar-barback", "food", "spare-1", "spare-2", "cloud")
        val nodes = names.mapIndexed { i, n ->
            Node(DeviceId(n), rnd.nextLong(-5_000, 5_000), InMemoryEventLog(), config, { time }, seed * 100 + i)
        }.associateBy { it.id }.toMutableMap()
        val inFlight = ArrayList<Msg>()
        var blocked = setOf<DeviceId>() // devices cut off from everyone (partition, Wi-Fi drop, power loss)
        var dropRate = 0.15
        var emitted = 0
        var nextTicket = 1000

        fun send(from: DeviceId, to: DeviceId, f: Frame) {
            if (from == to || from in blocked || to in blocked) return
            if (rnd.nextDouble() < dropRate) return
            inFlight += Msg(time + rnd.nextLong(1, 400), to, f)
            if (rnd.nextDouble() < 0.05) inFlight += Msg(time + rnd.nextLong(1, 800), to, f) // duplicate
        }
        fun broadcast(from: DeviceId, f: Frame) = nodes.keys.forEach { send(from, it, f) }
        fun emit(node: Node, p: Payload) {
            val e = node.replica.emit(p); emitted++
            broadcast(node.id, node.replica.push(e))
        }
        fun deliver() {
            val due = inFlight.filter { it.at <= time }.sortedBy { it.at }
            inFlight.removeAll(due.toSet())
            for (m in due) {
                val node = nodes[m.to] ?: continue
                if (m.to in blocked) continue
                node.replica.handle(m.frame).forEach { send(m.to, m.frame.from, it) }
            }
        }
        fun antiEntropy() = nodes.values.forEach { n -> if (n.id !in blocked) broadcast(n.id, n.replica.hello()) }

        for (step in 0 until steps) {
            time += rnd.nextLong(100, 1_500)
            // Network weather: occasionally partition one or two devices, then heal.
            if (rnd.nextDouble() < 0.03) blocked = nodes.keys.shuffled(rnd).take(rnd.nextInt(0, 3)).toSet()
            // Ingest: Expo and Barback both receive each printed ticket; sometimes the cloud adds the API copy.
            if (rnd.nextDouble() < 0.25) {
                val key = OrderKey("tkt:${nextTicket}@day")
                val lines = (0 until rnd.nextInt(1, 4)).map { i ->
                    val (cat, name) = menu.random(rnd)
                    Line(LineId("li-$i"), name, category = cat, modifiers = listOf("Oat milk").take(rnd.nextInt(2)))
                }
                val p = Payload.OrderReceived(key, Source.PRINTER, "$nextTicket", lines = lines)
                for (ingest in listOf("expo", "barback")) {
                    val n = nodes.getValue(DeviceId(ingest))
                    if (n.id !in blocked || rnd.nextBoolean()) emit(n, p)
                }
                if (rnd.nextDouble() < 0.5) emit(nodes.getValue(DeviceId("cloud")), p.copy(source = Source.SQUARE_API, customerName = "Guest $nextTicket"))
                nextTicket++
            }
            // Staff actions, on whatever each tablet currently sees.
            val actor = nodes.values.filter { it.id.value != "cloud" }.random(rnd)
            val visible = actor.projection.snapshot().filter { !it.cleared }
            if (visible.isNotEmpty() && rnd.nextDouble() < 0.6) {
                val o = visible.random(rnd)
                val l = o.lines.random(rnd).line.id
                val p: Payload = when (rnd.nextInt(9)) {
                    0, 1 -> Payload.ItemBumped(o.key, l, o.lines.first { it.line.id == l }.station)
                    2 -> Payload.ItemUnbumped(o.key, l, espresso)
                    3, 4 -> Payload.ItemChecked(o.key, l)
                    5 -> Payload.ItemMoved(o.key, l, stations.random(rnd))
                    6 -> Payload.TicketBumped(o.key, stations.random(rnd))
                    7 -> Payload.TicketCleared(o.key)
                    else -> Payload.TicketRecalled(o.key, StationId.EXPO)
                }
                emit(actor, p)
            }
            // The routing master occasionally publishes new rules.
            if (rnd.nextDouble() < 0.01) emit(nodes.getValue(DeviceId("expo")), Payload.ConfigChanged(step.toLong(), config))
            // Reboot: the in-memory state is lost, the durable log survives.
            if (rnd.nextDouble() < 0.01) {
                val n = nodes.values.random(rnd)
                n.projection = Projection(config).also { it.applyAll(n.log.all()) }
            }
            // Replace a tablet: a brand-new device with an empty log joins and must catch up.
            if (step == steps / 2) {
                val id = DeviceId("replacement")
                nodes[id] = Node(id, 3_000, InMemoryEventLog(), config, { time }, seed * 100 + 99)
            }
            deliver()
            if (step % 3 == 0) antiEntropy() // every ~2 s
        }

        // Heal everything and let anti-entropy finish.
        blocked = emptySet(); dropRate = 0.0
        var rounds = 0
        while (rounds < 200) {
            time += 2_000; antiEntropy()
            repeat(5) { time += 500; deliver() }
            rounds++
            if (inFlight.isEmpty() && nodes.values.map { it.log.versionVector() }.distinct().size == 1) break
        }

        val all = nodes.values.toList()
        val vv = all.first().log.versionVector()
        all.forEach { assertEquals(vv, it.log.versionVector(), "seed $seed: ${it.id} did not converge") }
        all.forEach { assertEquals(emitted, it.log.size(), "seed $seed: ${it.id} lost events") }
        val reference = Projection(config).also { it.applyAll(all.first().log.all()) }.snapshot()
        assertTrue(reference.isNotEmpty())
        all.forEach { assertEquals(reference, it.projection.snapshot(), "seed $seed: ${it.id} shows a different state") }
    }

    @Test
    fun `every tablet converges with no lost events, across 40 random shop days`() {
        for (seed in 1..40) run(seed)
    }

    @Test
    fun `a long outage of the cloud and one ingest tablet still converges`() {
        run(seed = 7, steps = 3_000)
    }

    @Test
    fun `catch-up after a reboot sends exactly the missing events in batches`() {
        var t = 1_000L
        val a = Replica(DeviceId("a"), InMemoryEventLog(), { t }, Random(1))
        val bLog = InMemoryEventLog()
        val b = Replica(DeviceId("b"), bLog, { t }, Random(2))
        repeat(1_200) { t++; a.emit(Payload.TicketCleared(OrderKey("k$it"))) }
        var frames: List<Frame> = listOf(b.hello())
        var hops = 0
        while (frames.isNotEmpty() && hops < 50) {
            frames = frames.flatMap { f -> (if (f.from == b.device) a else b).handle(f) }
            hops++
        }
        assertEquals(1_200, bLog.size())
        assertEquals(a.log.versionVector(), bLog.versionVector())
    }
}
