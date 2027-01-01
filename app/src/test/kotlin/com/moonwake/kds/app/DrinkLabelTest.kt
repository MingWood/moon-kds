package com.moonwake.kds.app

import com.moonwake.kds.app.labels.DrinkLabel
import com.moonwake.kds.app.labels.TestLabels
import com.moonwake.kds.app.labels.lines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DrinkLabelTest {
    @Test
    fun `a label has the ticket, customer, item, then each modifier`() {
        val l = DrinkLabel("#42", "Sam", "Latte", listOf("Oat milk", "Decaf"), 1, 3)
        assertEquals(listOf("#42  1 of 3", "Sam", "Latte", "Oat milk", "Decaf"), l.lines().map { it.text })
    }

    @Test
    fun `length follows the content, with no blank lines`() {
        val short = TestLabels.short(1, "9:00").lines()
        val long = TestLabels.long(2, "9:00").lines()
        assertTrue(long.size > short.size)
        assertTrue((short + long).none { it.text.isBlank() })
    }
}
