package com.moonwake.kds.app.labels

/** What goes on one drink label (FR-LBL-01). */
data class DrinkLabel(
    val ticket: String,
    val customer: String,
    val item: String,
    val modifiers: List<String>,
    val index: Int,
    val count: Int,
    val footer: String? = null,
)

/** One printed line. [scale] is the printer's text magnification. */
data class LabelLine(val text: String, val scale: Int = 1, val bold: Boolean = false)

/** Plain lines, no padding, so a label is only as long as its content (FR-LBL-03). */
fun DrinkLabel.lines(): List<LabelLine> = buildList {
    add(LabelLine("$ticket  $index of $count", bold = true))
    add(LabelLine(customer, scale = 2, bold = true))
    add(LabelLine(item, scale = 2))
    modifiers.forEach { add(LabelLine(it, bold = true)) }
    footer?.let { add(LabelLine(it)) }
}

/** Labels for the S8 test. Two lengths, to see the cut follow the content. */
object TestLabels {
    fun short(n: Int, time: String) =
        DrinkLabel("TEST $n", "Ming", "Latte", emptyList(), 1, 2, "Moon KDS $time")

    fun long(n: Int, time: String) = DrinkLabel(
        "TEST $n", "Alexandra", "Iced Mocha",
        listOf("Oat milk", "Half sweet", "Extra shot", "Light ice", "No whip"), 2, 2, "Moon KDS $time",
    )
}
