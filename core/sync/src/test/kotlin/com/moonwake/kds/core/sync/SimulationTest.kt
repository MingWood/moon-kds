package com.moonwake.kds.core.sync

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** Runs the shop simulation (ShopSimulation, in test fixtures) over in-memory logs. */
class SimulationTest {
    @Test
    fun `every tablet converges with no lost events, across 40 random shop days`() {
        for (seed in 1..40) ShopSimulation().run(seed)
    }

    @Test
    fun `a long outage of the cloud and one ingest tablet still converges`() {
        ShopSimulation().run(seed = 7, steps = 3_000)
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
