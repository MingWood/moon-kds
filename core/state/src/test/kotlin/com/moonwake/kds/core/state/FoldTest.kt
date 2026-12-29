package com.moonwake.kds.core.state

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
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val ESPRESSO = StationId("espresso")
val SLOW = StationId("slow-bar")
val FOOD = StationId("food")
val EXPO = StationId.EXPO

/** The shop's day-one setup: routing by Square category, milk and espresso labels (D-009). */
val SHOP_CONFIG = Config(
    routing = listOf(
        RoutingRule(Match(Field.CATEGORY, listOf("Espresso")), ESPRESSO),
        RoutingRule(Match(Field.CATEGORY, listOf("Brewed coffee")), SLOW),
        RoutingRule(Match(Field.CATEGORY, listOf("Pastry", "Food")), FOOD),
    ),
    formatting = listOf(
        FormatRule("decaf", Match(Field.MODIFIER, listOf("decaf")), "DECAF", "#7c4dff", priority = 0),
        FormatRule("oat", Match(Field.MODIFIER, listOf("oat")), "OAT", "#c77a12", priority = 2),
        FormatRule("whole", Match(Field.MODIFIER, listOf("whole")), "WHOLE", "#4b5563", priority = 3, stations = setOf(ESPRESSO)),
        FormatRule("allergy", Match(Field.NOTE, listOf("allergy", "nut")), "NOTE", "#ff2e4d", priority = -1),
    ),
    timers = mapOf("Pastry" to TimerThresholds(120, 240), "Espresso" to TimerThresholds(180, 300)),
)

class Builder {
    private var wall = 1_000_000L
    private var n = 0
    private val seqs = HashMap<DeviceId, Long>()
    val events = ArrayList<Event>()

    fun at(device: String, payload: Payload, afterMs: Long = 1_000): Event {
        wall += afterMs
        val d = DeviceId(device)
        val seq = (seqs[d] ?: 0) + 1
        seqs[d] = seq
        return Event(EventId("e${n++}"), d, seq, Hlc(wall, 0, d), payload).also { events += it }
    }
}

val K = OrderKey("tkt:1042@2026-12-28")
val L0 = LineId("li-0")
val L1 = LineId("li-1")
val L2 = LineId("li-2")
val PRINTED = listOf(
    Line(L0, "Cortado", category = "Espresso", modifiers = listOf("Decaf", "Oat milk")),
    Line(L1, "Pour-over", category = "Brewed coffee", modifiers = listOf("Kenya")),
    Line(L2, "Butter croissant", category = "Pastry", note = "nut allergy"),
)

fun received(source: Source, lines: List<Line> = PRINTED, name: String? = null) =
    Payload.OrderReceived(K, source, "1042", name, Fulfillment.TO_GO, lines)

class FoldTest {
    private fun projection(events: List<Event>) = Projection(SHOP_CONFIG).also { it.applyAll(events) }

    @Test
    fun `two printed copies and the API copy become one order, and the API data wins`() {
        val b = Builder()
        b.at("expo", received(Source.PRINTER))
        b.at("barback", received(Source.PRINTER))
        val apiLines = PRINTED.map { if (it.id == L0) it.copy(name = "Cortado (4 oz)") else it }
        b.at("cloud", received(Source.SQUARE_API, apiLines, name = "Sam"))
        val p = projection(b.events)
        assertEquals(1, p.snapshot().size)
        val o = assertNotNull(p.order(K))
        assertEquals(setOf(Source.PRINTER, Source.SQUARE_API), o.sources)
        assertEquals("Cortado (4 oz)", o.lines[0].line.name)
        assertEquals("Sam", o.customerName)
        assertEquals(b.events[0].hlc, o.firstSeen, "keeps the first-seen time")
    }

    @Test
    fun `items route by category, and Expo sees every item`() {
        val b = Builder(); b.at("expo", received(Source.PRINTER))
        val o = projection(b.events).order(K)!!
        assertEquals(listOf(ESPRESSO, SLOW, FOOD), o.lines.map { it.station })
        assertEquals(3, o.linesAt(EXPO).size)
        assertEquals(1, o.linesAt(ESPRESSO).size)
    }

    @Test
    fun `a station bump shows as ready but Expo still has to check items and clear explicitly`() {
        val b = Builder()
        b.at("expo", received(Source.PRINTER))
        b.at("espresso", Payload.TicketBumped(K, ESPRESSO))
        b.at("slow", Payload.ItemBumped(K, L1, SLOW))
        b.at("food", Payload.ItemBumped(K, L2, FOOD))
        listOf(L0, L1, L2).forEach { b.at("expo", Payload.ItemChecked(K, it)) }
        val p = projection(b.events)
        val o = p.order(K)!!
        assertTrue(o.lines.all { it.bumped })
        assertTrue(o.allChecked)
        assertFalse(o.cleared, "checking every item never clears the ticket by itself (FR-UI-16)")
        assertEquals(listOf(K), p.queue(EXPO).map { it.key })
        assertTrue(p.queue(ESPRESSO).isEmpty())

        b.at("expo", Payload.TicketCleared(K))
        assertTrue(projection(b.events).queue(EXPO).isEmpty())
    }

    @Test
    fun `the fold records when each station last finished the ticket, for Recall`() {
        val b = Builder()
        b.at("expo", received(Source.PRINTER))
        val bump = b.at("espresso", Payload.TicketBumped(K, ESPRESSO))
        val item = b.at("food", Payload.ItemBumped(K, L2, FOOD))
        val clear = b.at("expo", Payload.TicketCleared(K))
        val o = projection(b.events).order(K)!!
        assertEquals(mapOf(ESPRESSO to bump.hlc.wallMs, FOOD to item.hlc.wallMs, EXPO to clear.hlc.wallMs), o.doneAtMs)
    }

    @Test
    fun `recall brings a cleared ticket back to Expo`() {
        val b = Builder()
        b.at("expo", received(Source.PRINTER))
        b.at("expo", Payload.TicketCleared(K))
        b.at("expo", Payload.TicketRecalled(K, EXPO))
        assertFalse(projection(b.events).order(K)!!.cleared)
    }

    @Test
    fun `a moved item goes to its new station and starts unbumped`() {
        val b = Builder()
        b.at("expo", received(Source.PRINTER))
        b.at("espresso", Payload.ItemBumped(K, L0, ESPRESSO))
        b.at("espresso", Payload.ItemMoved(K, L0, SLOW))
        val p = projection(b.events)
        val l = p.order(K)!!.lines[0]
        assertEquals(SLOW, l.station)
        assertFalse(l.bumped)
        assertTrue(p.queue(ESPRESSO).isEmpty())
        assertEquals(2, p.queue(SLOW).single().linesAt(SLOW).size)
    }

    @Test
    fun `conflicting bump and unbump resolve to the later one on every tablet`() {
        val b = Builder()
        b.at("expo", received(Source.PRINTER))
        b.at("espresso", Payload.ItemBumped(K, L0, ESPRESSO))
        b.at("expo", Payload.ItemUnbumped(K, L0, ESPRESSO))
        assertFalse(projection(b.events).order(K)!!.lines[0].bumped)
    }

    @Test
    fun `orders are routed with the rules in effect when they arrived`() {
        val b = Builder()
        b.at("expo", received(Source.PRINTER))
        val newRules = SHOP_CONFIG.copy(routing = listOf(RoutingRule(Match(Field.CATEGORY, listOf("Brewed coffee")), ESPRESSO)) + SHOP_CONFIG.routing)
        b.at("expo", Payload.ConfigChanged(2, newRules))
        val k2 = OrderKey("tkt:1043@2026-12-28")
        b.at("barback", Payload.OrderReceived(k2, Source.PRINTER, "1043", lines = listOf(Line(L0, "Pour-over", category = "Brewed coffee"))))
        val p = projection(b.events)
        assertEquals(SLOW, p.order(K)!!.lines[1].station, "the earlier order keeps its routing")
        assertEquals(ESPRESSO, p.order(k2)!!.lines[0].station, "the next order uses the new rule")
    }

    @Test
    fun `unmatched items go to the default station instead of disappearing`() {
        val b = Builder()
        b.at("expo", Payload.OrderReceived(K, Source.PRINTER, "1042", lines = listOf(Line(L0, "Gift card"))))
        assertEquals(EXPO, projection(b.events).order(K)!!.lines[0].station)
    }

    @Test
    fun `labels follow the formatting rules and their station scope`() {
        val b = Builder(); b.at("expo", received(Source.PRINTER))
        val p = projection(b.events)
        assertEquals(listOf("DECAF", "OAT"), p.labels(K, L0, ESPRESSO).map { it.label })
        assertEquals(listOf("NOTE"), p.labels(K, L2, FOOD).map { it.label })
    }

    @Test
    fun `timer uses the shortest threshold among the items shown at the station`() {
        val b = Builder(); b.at("expo", received(Source.PRINTER))
        val o = projection(b.events).order(K)!!
        val t0 = o.firstSeen.wallMs
        // Expo shows the pastry too, whose thresholds (2 and 4 min) are shorter than espresso's (3 and 5).
        assertEquals(TimerColor.YELLOW, timerColor(o, EXPO, t0 + 150_000, SHOP_CONFIG))
        assertEquals(TimerColor.GREEN, timerColor(o, ESPRESSO, t0 + 150_000, SHOP_CONFIG))
        assertEquals(TimerColor.RED, timerColor(o, ESPRESSO, t0 + 300_000, SHOP_CONFIG))
    }

    @Test
    fun `any arrival order and any duplicates give the same state`() {
        val rnd = Random(42)
        repeat(200) {
            val b = Builder()
            b.at("expo", received(Source.PRINTER))
            b.at("barback", received(Source.PRINTER))
            repeat(12) {
                val line = listOf(L0, L1, L2).random(rnd)
                val p = when (rnd.nextInt(7)) {
                    0 -> Payload.ItemBumped(K, line, ESPRESSO)
                    1 -> Payload.ItemUnbumped(K, line, ESPRESSO)
                    2 -> Payload.ItemChecked(K, line)
                    3 -> Payload.ItemUnchecked(K, line)
                    4 -> Payload.ItemMoved(K, line, listOf(ESPRESSO, SLOW, FOOD).random(rnd))
                    5 -> Payload.TicketBumped(K, listOf(ESPRESSO, SLOW, FOOD).random(rnd))
                    else -> if (rnd.nextBoolean()) Payload.TicketCleared(K) else Payload.TicketRecalled(K, EXPO)
                }
                b.at(listOf("expo", "espresso", "slow").random(rnd), p, afterMs = rnd.nextLong(0, 2_000))
            }
            val reference = projection(b.events).snapshot()
            val shuffled = (b.events + b.events.shuffled(rnd).take(5)).shuffled(rnd)
            assertEquals(reference, projection(shuffled).snapshot())
        }
    }
}
