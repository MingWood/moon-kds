package com.moonwake.kds.core.sync

import com.moonwake.kds.core.model.Config
import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.EventId
import com.moonwake.kds.core.model.Field
import com.moonwake.kds.core.model.FormatRule
import com.moonwake.kds.core.model.Fulfillment
import com.moonwake.kds.core.model.Hlc
import com.moonwake.kds.core.model.Line
import com.moonwake.kds.core.model.LineId
import com.moonwake.kds.core.model.Match
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.RoutingRule
import com.moonwake.kds.core.model.Source
import com.moonwake.kds.core.model.StationId
import com.moonwake.kds.core.model.TimerThresholds
import com.moonwake.kds.core.model.VersionVector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

/**
 * Locks the wire format. If a golden string here has to change, the change breaks every
 * tablet and every stored log: add an optional field instead.
 */
class WireTest {
    private val k = OrderKey("tkt:abc")
    private val l = LineId("li-0")
    private val esp = StationId("espresso")
    private val dev = DeviceId("tab-expo")

    private val config = Config(
        routing = listOf(RoutingRule(Match(Field.CATEGORY, listOf("Espresso"), exact = true), esp)),
        defaultStation = StationId.EXPO,
        formatting = listOf(
            FormatRule("decaf", Match(Field.MODIFIER, listOf("decaf")), "DECAF", "#7c4dff", priority = 1, stations = setOf(esp)),
            FormatRule("allergy", Match(Field.NOTE, listOf("nut")), "NOTE", "#ff2e4d", enabled = false),
        ),
        timers = mapOf("Pastry" to TimerThresholds(120, 240)),
        defaultTimers = TimerThresholds(180, 300),
    )

    private val golden: List<Pair<Payload, String>> = listOf(
        Payload.OrderReceived(k, Source.PRINTER, "", "Sam", Fulfillment.MIXED, listOf(
            Line(l, "CryoMilk Cortado", 2, "Espresso", listOf("Hot"), null, Fulfillment.HERE),
            Line(LineId("li-1"), "Matcha Latte", note = "some note", fulfillment = Fulfillment.TO_GO),
        )) to """{"t":"order_received","order":"tkt:abc","source":"printer","ticket":"","customer":"Sam","fulfillment":"mixed","lines":[{"id":"li-0","name":"CryoMilk Cortado","qty":2,"category":"Espresso","modifiers":["Hot"],"fulfillment":"here"},{"id":"li-1","name":"Matcha Latte","qty":1,"note":"some note","fulfillment":"to_go"}]}""",
        Payload.OrderReceived(k, Source.SQUARE_API, "1042", null, Fulfillment.TO_GO, listOf(Line(l, "Latte")), "sq-123")
            to """{"t":"order_received","order":"tkt:abc","source":"square_api","ticket":"1042","fulfillment":"to_go","lines":[{"id":"li-0","name":"Latte","qty":1}],"square_order_id":"sq-123"}""",
        Payload.ItemBumped(k, l, esp) to """{"t":"item_bumped","order":"tkt:abc","line":"li-0","station":"espresso"}""",
        Payload.ItemUnbumped(k, l, esp) to """{"t":"item_unbumped","order":"tkt:abc","line":"li-0","station":"espresso"}""",
        Payload.TicketBumped(k, esp) to """{"t":"ticket_bumped","order":"tkt:abc","station":"espresso"}""",
        Payload.TicketRecalled(k, StationId.EXPO) to """{"t":"ticket_recalled","order":"tkt:abc","station":"expo"}""",
        Payload.ItemChecked(k, l) to """{"t":"item_checked","order":"tkt:abc","line":"li-0"}""",
        Payload.ItemUnchecked(k, l) to """{"t":"item_unchecked","order":"tkt:abc","line":"li-0"}""",
        Payload.TicketCleared(k) to """{"t":"ticket_cleared","order":"tkt:abc"}""",
        Payload.NumberAssigned(k, "2026-12-28", 7) to """{"t":"number_assigned","order":"tkt:abc","day":"2026-12-28","number":7}""",
        Payload.ItemMoved(k, l, StationId("slow-bar")) to """{"t":"item_moved","order":"tkt:abc","line":"li-0","to":"slow-bar"}""",
        Payload.ConfigChanged(7, config) to """{"t":"config_changed","version":7,"config":{"routing":[{"match":{"field":"category","any_of":["Espresso"],"exact":true},"station":"espresso"}],"default_station":"expo","formatting":[{"id":"decaf","match":{"field":"modifier","any_of":["decaf"]},"label":"DECAF","color":"#7c4dff","priority":1,"stations":["espresso"],"enabled":true},{"id":"allergy","match":{"field":"note","any_of":["nut"]},"label":"NOTE","color":"#ff2e4d","priority":0,"stations":null,"enabled":false}],"timers":{"Pastry":{"yellow_s":120,"red_s":240}},"default_timers":{"yellow_s":180,"red_s":300}}}""",
    )

    @Test
    fun `every payload type encodes to its locked wire form and back`() {
        for ((p, wire) in golden) {
            assertEquals(wire, Wire.encodePayload(p), "encoding ${p::class.simpleName}")
            assertEquals(p, Wire.decodePayload(wire), "decoding ${p::class.simpleName}")
        }
    }

    @Test
    fun `events and frames have locked wire forms`() {
        val e = Event(EventId("018f0000-0000-7000-8000-000000000001"), dev, 3, Hlc(1730459422137, 2, dev), Payload.TicketCleared(k))
        val ew = """{"id":"018f0000-0000-7000-8000-000000000001","dev":"tab-expo","seq":3,"hlc":"1730459422137.0002@tab-expo","p":{"t":"ticket_cleared","order":"tkt:abc"}}"""
        assertEquals(ew, Wire.encodeEvent(e))
        assertEquals(e, Wire.decodeEvent(ew))

        val vv = VersionVector().with(DeviceId("b"), 2).with(DeviceId("a"), 5)
        val frames = listOf(
            Frame.Hello(dev, vv) to """{"t":"hello","v":1,"from":"tab-expo","vv":{"a":5,"b":2}}""",
            Frame.Ack(dev, vv) to """{"t":"ack","v":1,"from":"tab-expo","vv":{"a":5,"b":2}}""",
            Frame.Events(dev, listOf(e)) to """{"t":"events","v":1,"from":"tab-expo","events":[$ew]}""",
            Frame.Events(dev, emptyList(), vv) to """{"t":"events","v":1,"from":"tab-expo","events":[],"floor":{"a":5,"b":2}}""",
        )
        for ((f, w) in frames) {
            assertEquals(w, Wire.encodeFrame(f))
            assertEquals(f, Wire.decodeFrame(w))
        }
    }

    @Test
    fun `unknown event types from newer tablets pass through unchanged`() {
        val raw = """{"t":"ticket_split","order":"tkt:abc","into":["x","y"],"extra":{"n":1}}"""
        val p = assertIs<Payload.Unknown>(Wire.decodePayload(raw))
        assertEquals("ticket_split", p.type)
        assertEquals(raw, Wire.encodePayload(p))
        val ew = """{"id":"e1","dev":"tab-new","seq":1,"hlc":"5.0000@tab-new","p":$raw}"""
        val e = Wire.decodeEvent(ew)
        assertIs<Payload.Unknown>(e.payload)
        assertEquals(ew, Wire.encodeEvent(e))
    }

    @Test
    fun `new optional fields are ignored and missing optional fields default`() {
        val p = Wire.decodePayload("""{"t":"order_received","order":"k","source":"printer","lines":[{"id":"li-0","name":"Latte","new_field":true}],"future":1}""")
        val o = assertIs<Payload.OrderReceived>(p)
        assertEquals(1, o.lines.single().qty)
        assertEquals(Fulfillment.UNKNOWN, o.fulfillment)
        assertEquals(Fulfillment.UNKNOWN, Wire.decodePayload("""{"t":"order_received","order":"k","source":"printer","fulfillment":"curbside","lines":[]}""")
            .let { (it as Payload.OrderReceived).fulfillment })
    }

    @Test
    fun `garbage is rejected with a WireException`() {
        assertFailsWith<WireException> { Wire.decodeFrame("not json") }
        assertFailsWith<WireException> { Wire.decodeFrame("""{"t":"nope","from":"a"}""") }
        assertFailsWith<WireException> { Wire.decodeEvent("""{"id":"e","dev":"a","seq":1,"hlc":"bad","p":{"t":"ticket_cleared","order":"k"}}""") }
        assertFailsWith<WireException> { Wire.decodePayload("""{"t":"item_bumped","order":"k"}""") }
    }
}

class ReplicaGapTest {
    private val a = DeviceId("tab-a")

    private fun ev(seq: Long) =
        Event(EventId("a-$seq"), a, seq, Hlc(1_000 + seq, 0, a), Payload.TicketCleared(OrderKey("k$seq")))

    @Test
    fun `a peer with a gap of its own sends the far side once per Hello, not in a loop`() {
        val holder = InMemoryEventLog().apply { (1L..3L).forEach { append(ev(it)) }; (6L..8L).forEach { append(ev(it)) } }
        val r1 = Replica(DeviceId("tab-b"), holder, { 5_000 }, kotlin.random.Random(1))
        val r2 = Replica(DeviceId("tab-c"), InMemoryEventLog(), { 5_000 }, kotlin.random.Random(2))
        var toR1 = listOf<Frame>(r2.hello())
        var frames = 0
        while (toR1.isNotEmpty()) {
            val toR2 = toR1.flatMap { r1.handle(it) }
            frames += toR2.size
            toR1 = toR2.flatMap { r2.handle(it) }
            check(frames < 20) { "ping-pong loop" }
        }
        assertEquals(3, r2.log.versionVector()[a], "stops at the gap")
        assertEquals(6, r2.log.size(), "but keeps what came after it, ready for when the gap fills")
        assertEquals(VersionVector(), holder.floor(), "an in-memory log never prunes, so it has no floor")
    }
}
