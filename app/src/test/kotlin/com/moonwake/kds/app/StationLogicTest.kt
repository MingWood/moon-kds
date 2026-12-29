package com.moonwake.kds.app

import com.moonwake.kds.app.data.InMemoryKdsRepository
import com.moonwake.kds.core.model.DefaultConfig
import com.moonwake.kds.app.ui.RecallLogic
import com.moonwake.kds.app.ui.StationActions
import com.moonwake.kds.app.ui.StationLogic
import com.moonwake.kds.core.ingest.IngestResult
import com.moonwake.kds.core.ingest.TicketIngest
import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Fulfillment
import com.moonwake.kds.core.model.Line
import com.moonwake.kds.core.model.LineId
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.Source
import com.moonwake.kds.core.model.StationId
import com.moonwake.kds.core.model.TimerThresholds
import com.moonwake.kds.core.state.TimerColor
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

class StationLogicTest {
    private var clock = 1_000_000L
    private val repo = InMemoryKdsRepository(DeviceId("test"), DefaultConfig.config, now = { clock })
    private val espresso = DefaultConfig.ESPRESSO
    private val food = DefaultConfig.FOOD
    private val expo = StationId.EXPO

    private fun fixture(name: String) = javaClass.getResourceAsStream("/tickets/$name")!!.readBytes()
    private fun ticket1(): Payload.OrderReceived =
        (TicketIngest().ingest(fixture("fresh_kitchen_ticket_1.bin")) as IngestResult.Order).payload

    private fun order(n: Int, vararg items: String) = Payload.OrderReceived(
        OrderKey("o$n"), Source.PRINTER, "", "C$n", Fulfillment.TO_GO,
        items.mapIndexed { i, it -> Line(LineId("li-$i"), it, 1, null, emptyList(), null) },
    )

    private fun open(station: StationId) = StationLogic.open(repo.orders.value, station, repo.config.value, clock)

    @Test
    fun routesARealTicketToItsStations() {
        repo.submit(ticket1())
        assertEquals(listOf("CryoMilk Cortado", "Cardamom Orange Latte"), open(espresso).single().lines.map { it.line.name })
        assertEquals(listOf("Hummus Roasted Tomato Toast", "Egg Sando"), open(food).single().lines.map { it.line.name })
        assertEquals(4, open(expo).single().lines.size)
        assertTrue(open(DefaultConfig.BATCH).isEmpty(), "a station with nothing routed to it shows no ticket")
        assertEquals(1, repo.orders.value.single().displayNumber)
    }

    @Test
    fun oldestFirst() {
        repo.submit(order(1, "Latte")); clock += 5_000
        repo.submit(order(2, "Mocha")); clock += 5_000
        assertEquals(listOf("C1", "C2"), open(espresso).map { it.order.view.customerName })
        assertEquals(listOf(10L, 5L), open(espresso).map { it.elapsedS })
    }

    @Test
    fun timerColoursFollowThresholds() {
        val t = TimerThresholds(180, 300)
        assertEquals(TimerColor.GREEN, StationLogic.color(179, t))
        assertEquals(TimerColor.YELLOW, StationLogic.color(180, t))
        assertEquals(TimerColor.RED, StationLogic.color(300, t))
        repo.submit(order(1, "Latte"))
        clock += 200_000
        assertEquals(TimerColor.YELLOW, open(espresso).single().color)
        clock += 100_000
        assertEquals(TimerColor.RED, open(espresso).single().color)
        assertEquals("5:00", StationLogic.timerText(open(espresso).single().elapsedS))
    }

    @Test
    fun itemTapsBumpAndUnbumpThenTicketLeavesAndCanBeRecalled() {
        repo.submit(ticket1())
        val a = StationActions(repo, espresso)
        val t = open(espresso).single()
        a.tapLine(t.order.view, t.lines[0])
        assertTrue(open(espresso).single().lines[0].bumped)
        a.tapLine(t.order.view, open(espresso).single().lines[0])
        assertFalse(open(espresso).single().lines[0].bumped, "a second tap unbumps")
        open(espresso).single().lines.forEach { a.tapLine(t.order.view, it) }
        assertTrue(open(espresso).isEmpty(), "all items bumped: the ticket leaves the station")
        assertEquals(1, open(food).size, "other stations are unaffected")
        assertEquals(listOf(t.order.view.key), StationLogic.recall(repo.orders.value, espresso).map { it.view.key })
        a.recall(t.order.view)
        assertEquals(1, open(espresso).size)
        assertTrue(open(espresso).single().lines.none { it.bumped })
    }

    @Test
    fun ticketBumpIsOneEventPerStation() {
        repo.submit(ticket1())
        StationActions(repo, food).bumpTicket(open(food).single().order.view)
        assertTrue(open(food).isEmpty())
        assertEquals(1, open(espresso).size)
        val expoTicket = open(expo).single()
        assertEquals(listOf(true, true, false, false), expoTicket.lines.map { it.bumped }, "Expo sees food ready, drinks waiting")
        assertFalse(expoTicket.allReady)
    }

    @Test
    fun expoChecksItemsAndClearsTickets() {
        repo.submit(ticket1())
        StationActions(repo, espresso).bumpTicket(open(espresso).single().order.view)
        StationActions(repo, food).bumpTicket(open(food).single().order.view)
        val a = StationActions(repo, expo)
        val t = open(expo).single()
        assertTrue(t.allReady, "every station done: Expo shows Clear")
        a.tapLine(t.order.view, t.lines[0])
        assertTrue(open(expo).single().lines[0].checked)
        a.bumpTicket(t.order.view)
        assertTrue(open(expo).isEmpty(), "Expo bump clears the ticket")
        assertEquals(1, StationLogic.recall(repo.orders.value, expo).size)
        a.recall(t.order.view)
        assertEquals(1, open(expo).size, "recall at Expo un-clears")
    }

    @Test
    fun recallKeepsTheTenMostRecentNewestFirst() {
        for (n in 1..12) { repo.submit(order(n, "Latte")); clock += 1_000 }
        val a = StationActions(repo, espresso)
        open(espresso).forEach { a.bumpTicket(it.order.view) }
        val r = StationLogic.recall(repo.orders.value, espresso)
        assertEquals(10, r.size)
        assertEquals("C12", r.first().view.customerName)
        assertEquals("C3", r.last().view.customerName)
    }

    @Test
    fun recallListsMostRecentlyFinishedFirstWithTimeSince() {
        repo.submit(order(1, "Latte")); repo.submit(order(2, "Mocha"))
        val a = StationActions(repo, espresso)
        val (first, second) = open(espresso)
        a.bumpTicket(second.order.view); clock += 60_000
        a.bumpTicket(first.order.view); clock += 60_000
        val r = RecallLogic.finished(repo.orders.value, espresso)
        assertEquals(listOf("C1", "C2"), r.map { it.view.customerName }, "C1 was finished last")
        assertEquals("1 min ago", RecallLogic.ago(clock, r[0].view.doneAtMs[espresso]))
        assertEquals("2 min ago", RecallLogic.ago(clock, r[1].view.doneAtMs[espresso]))
        assertEquals("just now", RecallLogic.ago(clock, clock - 5_000))
    }

    @Test
    fun recallSearchMatchesNameNumberAndItems() {
        repo.submit(ticket1())
        val o = repo.orders.value.single()
        assertTrue(RecallLogic.matches(o, expo, "ming"))
        assertTrue(RecallLogic.matches(o, expo, "cortado"))
        assertTrue(RecallLogic.matches(o, expo, "almond latte"), "every word, anywhere on the ticket")
        assertTrue(RecallLogic.matches(o, expo, "#1"))
        assertFalse(RecallLogic.matches(o, expo, "matcha"))
        assertFalse(RecallLogic.matches(o, espresso, "egg"), "only items at this station count")
    }

    @Test
    fun recallOnlySomeItems() {
        repo.submit(ticket1())
        val a = StationActions(repo, espresso)
        val t = open(espresso).single()
        a.bumpTicket(t.order.view)
        a.recall(t.order.view, setOf(t.lines[1].line.id))
        assertEquals(listOf(true, false), open(espresso).single().lines.map { it.bumped }, "only the chosen item comes back")

        val x = StationActions(repo, expo)
        val e = open(expo).single()
        e.lines.forEach { x.tapLine(e.order.view, it) }
        x.bumpTicket(e.order.view)
        assertTrue(open(expo).isEmpty())
        x.recall(e.order.view, setOf(e.lines[0].line.id))
        assertEquals(listOf(false, true, true, true), open(expo).single().lines.map { it.checked }, "Expo gets the ticket back with that item unchecked")
    }
}
