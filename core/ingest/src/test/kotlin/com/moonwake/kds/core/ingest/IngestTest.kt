package com.moonwake.kds.core.ingest

import com.moonwake.kds.core.model.Config
import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Event
import com.moonwake.kds.core.model.EventId
import com.moonwake.kds.core.model.Field
import com.moonwake.kds.core.model.Fulfillment
import com.moonwake.kds.core.model.Hlc
import com.moonwake.kds.core.model.Match
import com.moonwake.kds.core.model.RoutingRule
import com.moonwake.kds.core.model.StationId
import com.moonwake.kds.core.state.Projection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private fun fixture(name: String): ByteArray =
    IngestTest::class.java.getResourceAsStream("/tickets/$name")!!.readBytes()

/** Real kitchen tickets a Square Terminal sent to a Fresh KDS unit (S1, 2026-12-27). */
class IngestTest {
    private val t1 = fixture("fresh_kitchen_ticket_1.bin")
    private val t2 = fixture("fresh_kitchen_ticket_2_mixed.bin")

    @Test
    fun `decodes Star line-mode styles`() {
        assertTrue(StarLineDecoder.isStarLineMode(t1))
        val byText = StarLineDecoder.decode(t1).associateBy { it.text.trim() }
        assertTrue(byText.getValue("Ming").bold)
        assertTrue(byText.getValue("No Trout Roe").highlight)
        assertFalse(byText.getValue("Tomato Toast").highlight)
        assertFalse(byText.getValue("- some custom").bold)
        assertEquals("     [**No Trout Roe**]", byText.getValue("No Trout Roe").marked())
    }

    @Test
    fun `parses ticket 1`() {
        val t = TicketParser().parse(t1)
        assertEquals(listOf("Ming", "December 27, 2026", "10:48:48 PM"), listOf(t.customer, t.date, t.time))
        assertEquals(listOf("TO GO"), t.sections)
        assertEquals(
            listOf("Hummus Roasted Tomato Toast", "Egg Sando", "CryoMilk Cortado", "Cardamom Orange Latte"),
            t.items.map { it.name })
        assertEquals(listOf("No Trout Roe"), t.items[1].modifiers)
        assertEquals(listOf("Extra Hot", "Dark Roast"), t.items[2].modifiers)
        assertEquals(listOf("Regular Ice", "0% Sweet", "Almond Milk", "Add Single shot"), t.items[3].modifiers)
        assertEquals(listOf("some custom notess"), t.items[3].notes)
        assertEquals("Square Register 0273", t.register)
        assertEquals(emptyList(), t.unparsed)
        assertFalse(t.needsCheck)
    }

    @Test
    fun `parses ticket 2 with FOR HERE and TO GO sections`() {
        val t = TicketParser().parse(t2)
        assertEquals(listOf("FOR HERE", "TO GO"), t.sections)
        assertEquals(listOf(Triple(2, "CryoMilk Cortado", "FOR HERE"), Triple(1, "Matcha Latte", "TO GO")),
            t.items.map { Triple(it.qty, it.name, it.section) })
        assertEquals(listOf("Extra Hot", "Honey (20g)", "Apple  (1/2 Dose) (11g)", "Personal cup"), t.items[1].modifiers)
        assertEquals(emptyList(), t.unparsed)
    }

    @Test
    fun `wrapped modifiers use the catalog when known`() {
        val p = TicketParser()
        assertFalse(p.wrapped("     Oat", "Hot", "Oat Hot"), "would have fitted, so it's a new modifier")
        assertTrue(p.wrapped("     Apple  (1/2", "Dose) (11g)", "Apple  (1/2 Dose) (11g)"))
        assertFalse(p.wrapped("     Add Single shot", "Oat Milk", "Add Single shot Oat Milk"))
        assertTrue(TicketParser(setOf("add single shot oat milk")).wrapped("     Add Single shot", "Oat Milk", "Add Single shot Oat Milk"))
    }

    @Test
    fun `sha256 matches the standard test vector`() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hex("abc".encodeToByteArray()))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Sha256.hex(ByteArray(0)))
    }

    @Test
    fun `both printed copies give the same order key, different tickets do not`() {
        val ingest = TicketIngest()
        val a = assertIs<IngestResult.Order>(ingest.ingest(t1)).payload.order
        val b = assertIs<IngestResult.Order>(ingest.ingest(t1.copyOf())).payload.order
        val c = assertIs<IngestResult.Order>(ingest.ingest(t2)).payload.order
        assertEquals(a, b)
        assertNotEquals(a, c)
        assertTrue(a.value.startsWith("tkt:"))
    }

    @Test
    fun `mixed ticket becomes a MIXED order with per-item fulfilment`() {
        val p = assertIs<IngestResult.Order>(TicketIngest().ingest(t2)).payload
        assertEquals(Fulfillment.MIXED, p.fulfillment)
        assertEquals(listOf(Fulfillment.HERE, Fulfillment.TO_GO), p.lines.map { it.fulfillment })
        assertEquals(listOf(2, 1), p.lines.map { it.qty })
        val p1 = assertIs<IngestResult.Order>(TicketIngest().ingest(t1)).payload
        assertEquals(Fulfillment.TO_GO, p1.fulfillment)
        assertEquals("some custom notess", p1.lines[3].note)
    }

    @Test
    fun `images and probes are not tickets`() {
        assertIs<IngestResult.NotATicket>(TicketIngest().ingest(byteArrayOf(0x1B, 0x2A, 0x72, 0x41, 0x62, 1, 0, 0x7F)))
        assertIs<IngestResult.NotATicket>(TicketIngest().ingest(byteArrayOf(0x1B, 0x23, 0x2A, 0x0A, 0x00)))
    }

    @Test
    fun `printed ticket routes to the right stations via the catalog`() {
        val espresso = StationId("espresso")
        val food = StationId("food")
        val catalog = MapCatalog(mapOf(
            "CryoMilk Cortado" to "Espresso", "Cardamom Orange Latte" to "Espresso", "Matcha Latte" to "Espresso",
            "Egg Sando" to "Food", "Hummus Roasted Tomato Toast" to "Food"))
        val config = Config(routing = listOf(
            RoutingRule(Match(Field.CATEGORY, listOf("Espresso"), exact = true), espresso),
            RoutingRule(Match(Field.CATEGORY, listOf("Food"), exact = true), food)))
        val payload = assertIs<IngestResult.Order>(TicketIngest(catalog).ingest(t1)).payload
        val p = Projection(config)
        val dev = DeviceId("expo")
        p.apply(Event(EventId("e1"), dev, 1, Hlc(1, 0, dev), payload))
        // The Barback copy of the same ticket merges into the same order (FR-ORD-10).
        val bb = DeviceId("barback")
        p.apply(Event(EventId("e2"), bb, 1, Hlc(2, 0, bb), assertIs<IngestResult.Order>(TicketIngest(catalog).ingest(t1)).payload))
        assertEquals(1, p.snapshot().size)
        assertEquals(listOf("CryoMilk Cortado", "Cardamom Orange Latte"), p.queue(espresso).single().linesAt(espresso).map { it.line.name })
        assertEquals(listOf("Hummus Roasted Tomato Toast", "Egg Sando"), p.queue(food).single().linesAt(food).map { it.line.name })
    }
}
