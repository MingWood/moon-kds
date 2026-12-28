package com.moonwake.kds.app

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

class TicketMapperTest {
    private fun fixture(name: String) = javaClass.getResourceAsStream("/tickets/$name")!!.readBytes()

    @Test
    fun mapsARealTicket() {
        val ui = TicketMapper.map("1", 0, "192.168.4.210", fixture("fresh_kitchen_ticket_1.bin"))
        assertEquals("Ming", ui.customer)
        assertEquals("10:48:48 PM", ui.time)
        assertEquals(listOf("TO GO"), ui.sections)
        assertEquals(4, ui.items.size)
        assertEquals(listOf("No Trout Roe"), ui.items[1].modifiers)
        assertNull(ui.items[0].section, "single-section tickets don't repeat the section per item")
        assertEquals(listOf("some custom notess"), ui.items[3].notes)
        assertFalse(ui.needsCheck)
        assertNull(ui.problem)
        assertNotNull(ui.orderKey)
        assertTrue(ui.rawLines.any { it.contains("[**No Trout Roe**]") })
    }

    @Test
    fun mixedTicketShowsSectionPerItem() {
        val ui = TicketMapper.map("2", 0, "x", fixture("fresh_kitchen_ticket_2_mixed.bin"))
        assertEquals(listOf("FOR HERE", "TO GO"), ui.items.map { it.section })
        assertEquals(2, ui.items[0].qty)
    }

    @Test
    fun nonTicketIsShownWithAReason() {
        val ui = TicketMapper.map("3", 0, "x", byteArrayOf(0x1B, 0x23, 0x2A, 0x0A, 0x00))
        assertTrue(ui.needsCheck)
        assertNotNull(ui.problem)
        assertTrue(ui.items.isEmpty())
    }

    @Test
    fun pillColours() {
        assertEquals(0xFF7C4DFF, TicketMapper.pillColor("Decaf"))
        assertEquals(0xFF2E8B57, TicketMapper.pillColor("Almond Milk"))
    }
}
