package com.moonwake.kds.app

import com.moonwake.kds.app.ui.BoardPacking
import org.junit.Assert.assertEquals
import org.junit.Test

class BoardPackingTest {
    @Test fun shortTicketKeepsOneColumn() =
        assertEquals(listOf(listOf(0, 1, 2)), BoardPacking.columns(listOf(100, 100, 100), 1000))

    @Test fun longTicketSpillsIntoMoreColumnsInOrder() =
        assertEquals(listOf(listOf(0, 1, 2), listOf(3, 4, 5), listOf(6)), BoardPacking.columns(List(7) { 100 }, 300))

    @Test fun anItemTallerThanTheScreenStillShows() =
        assertEquals(listOf(listOf(0), listOf(1)), BoardPacking.columns(listOf(500, 100), 300))

    @Test fun ticketsStackThenWrapToTheNextColumn() {
        val b = BoardPacking.board(listOf(260 to 400, 260 to 400, 260 to 400), col = 260, gap = 12, height = 900)
        assertEquals(listOf(0, 0, 272), b.x.toList())
        assertEquals(listOf(0, 412, 0), b.y.toList())
        assertEquals(532, b.width)
    }

    @Test fun wideTicketGetsItsOwnColumns() {
        val b = BoardPacking.board(listOf(260 to 200, 533 to 900, 260 to 200), col = 260, gap = 12, height = 900)
        assertEquals(listOf(0, 272, 817), b.x.toList())
        assertEquals(listOf(0, 0, 0), b.y.toList())
    }
}
