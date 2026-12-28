package com.moonwake.kds.core.state

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.EventId
import com.moonwake.kds.core.model.Hlc
import com.moonwake.kds.core.model.Line
import com.moonwake.kds.core.model.LineId
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.Source
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DisplayNumbersTest {
    private val a = DeviceId("a")
    private val b = DeviceId("b")
    private var n = 0
    private fun claim(dev: DeviceId, ms: Long, order: String, num: Int, day: String = "2026-12-28") =
        Event(EventId("c${n++}"), dev, n.toLong(), Hlc(ms, 0, dev), Payload.NumberAssigned(OrderKey(order), day, num))

    @Test
    fun `numbers go up and wrap after 999 to the lowest free`() {
        val d = DisplayNumbers(max = 3)
        assertEquals(1, d.nextFree("x"))
        d.add(claim(a, 1, "o1", 1, "x")); d.add(claim(a, 2, "o2", 2, "x"))
        assertEquals(3, d.nextFree("x"))
        d.add(claim(a, 3, "o3", 3, "x"))
        assertEquals(1, d.nextFree("x"), "all taken: repeats from 1")
        assertEquals(1, d.nextFree("y"), "each day starts again")
    }

    @Test
    fun `same number on the same day - the earlier HLC keeps it, in any arrival order`() {
        val c1 = claim(a, 100, "o1", 5)
        val c2 = claim(b, 200, "o2", 5)
        for (order in listOf(listOf(c1, c2), listOf(c2, c1))) {
            val d = DisplayNumbers()
            order.forEach { d.add(it) }
            assertEquals(5, d.numberOf(OrderKey("o1")))
            assertNull(d.numberOf(OrderKey("o2")), "the loser must be numbered again")
            assertEquals(6, d.nextFree("2026-12-28"))
        }
    }

    @Test
    fun `two claims for one order - the earlier stands and frees the other number`() {
        val d = DisplayNumbers()
        d.add(claim(b, 300, "o1", 9))
        d.add(claim(a, 100, "o1", 4))
        assertEquals(4, d.numberOf(OrderKey("o1")))
        d.add(claim(a, 400, "o2", 9))
        assertEquals(9, d.numberOf(OrderKey("o2")), "9 was never really taken")
    }

    @Test
    fun `random claims resolve the same on every tablet`() {
        val r = Random(7)
        val claims = (0 until 300).map { claim(if (r.nextBoolean()) a else b, r.nextLong(1, 10_000), "o${r.nextInt(80)}", r.nextInt(1, 40)) }
        val ref = DisplayNumbers().also { d -> claims.forEach { d.add(it) } }
        repeat(5) { s ->
            val d = DisplayNumbers()
            claims.shuffled(Random(s)).forEach { d.add(it); d.add(it) }
            for (o in 0 until 80) assertEquals(ref.numberOf(OrderKey("o$o")), d.numberOf(OrderKey("o$o")))
        }
    }

    @Test
    fun `projection says which orders this tablet must number`() {
        val p = Projection()
        fun recv(dev: DeviceId, ms: Long, order: String) = Event(EventId("r${n++}"), dev, n.toLong(), Hlc(ms, 0, dev),
            Payload.OrderReceived(OrderKey(order), Source.PRINTER, "", lines = listOf(Line(LineId("li-0"), "Latte"))))
        p.apply(recv(a, 10, "o1")); p.apply(recv(b, 20, "o1")); p.apply(recv(b, 30, "o2"))
        assertEquals(listOf("o1"), p.ordersToNumber(a).map { it.key.value }, "a saw o1 first")
        assertEquals(listOf("o2"), p.ordersToNumber(b).map { it.key.value })
        p.apply(claim(a, 40, "o1", 1))
        assertEquals(1, p.displayNumber(OrderKey("o1")))
        assertEquals(emptyList(), p.ordersToNumber(a))
    }

    @Test
    fun `shop day uses local time`() {
        val ms = 1798502400000L // 2026-12-29T00:00Z = 2026-12-28 16:00 in Los Angeles
        assertEquals("2026-12-28", DisplayNumbers.dayOf(ms, ZoneId.of("America/Los_Angeles")))
        assertEquals("2026-12-29", DisplayNumbers.dayOf(ms, ZoneId.of("UTC")))
    }
}
