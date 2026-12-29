package com.moonwake.kds.core.ingest

/** One item as printed. [nameLines] are joined into [name]: Square wraps long names (FR-ORD-14). */
data class PrintedItem(
    val qty: Int,
    val nameLines: List<String>,
    val section: String?,
    val modifiers: List<String>,
    val notes: List<String>,
) {
    val name: String get() = nameLines.joinToString(" ")
}

/** A kitchen ticket as printed by Square to a Fresh KDS unit. */
data class PrintedTicket(
    val customer: String?,
    val date: String?,
    val time: String?,
    /** Fulfilment section headings in order, e.g. ["FOR HERE", "TO GO"]. */
    val sections: List<String>,
    val items: List<PrintedItem>,
    /** Footer lines: ticket profile, then the register that took the order. */
    val footer: List<String>,
    val headerOther: List<String>,
    /** Lines the parser couldn't place. Non-empty means "check ticket" (FR-ORD-12). */
    val unparsed: List<String>,
    /** Staff member printed after the time, when the Terminal has someone signed in. */
    val staff: String? = null,
) {
    val register: String? get() = footer.lastOrNull()
    val needsCheck: Boolean get() = unparsed.isNotEmpty() || items.isEmpty() || time == null
}

/**
 * Parses Square kitchen tickets (Star line mode, Fresh KDS model). Ported from
 * tools/printer-capture/ticket.py; see the layout description there and FR-ORD-14.
 *
 * @param knownModifiers modifier names from the Square catalog (lower case), used to decide
 *   whether a highlighted line is a wrapped modifier or a new one. Null when not known.
 */
class TicketParser(private val knownModifiers: Set<String>? = null) {

    fun parse(data: ByteArray): PrintedTicket = parse(StarLineDecoder.decode(data))

    fun parse(lines: List<StyledLine>): PrintedTicket {
        val texts = lines.map { it.text.trimEnd() }
        val itemRows = texts.indices.filter { ITEM.matches(texts[it]) && lines[it].bold }
        if (itemRows.isEmpty()) {
            return PrintedTicket(null, null, null, emptyList(), emptyList(), emptyList(), emptyList(),
                texts.filter { it.isNotBlank() })
        }
        val end = texts.indices.filter { SEP.matches(texts[it]) && it > itemRows.last() }.maxOrNull() ?: texts.size

        var customer: String? = null
        var date: String? = null
        var time: String? = null
        var staff: String? = null
        val sections = ArrayList<String>()
        val headerOther = ArrayList<String>()
        val unparsed = ArrayList<String>()
        val items = ArrayList<Builder>()
        var section: String? = null
        var cur: Builder? = null
        var inNote = false
        var prevFull = ""

        for (k in 0 until end) {
            val line = lines[k]
            val s = texts[k]
            val body = s.trim()
            if (body.isEmpty() || SEP.matches(s)) { inNote = false; continue }
            if (cur == null && k < itemRows.first() && date == null) {
                when {
                    DATE.matches(body) -> date = body
                    customer == null && line.bold -> customer = body
                    else -> headerOther += body
                }
                continue
            }
            if (cur == null && time == null) {
                val tm = TIME.matchEntire(body)
                if (tm != null) {     // "2:04:40 PM        Ming": the staff name can follow the time
                    time = tm.groupValues[1]
                    staff = tm.groupValues[2].takeIf { it.isNotEmpty() }
                    continue
                }
            }
            val m = ITEM.matchEntire(s)
            if (m != null && line.bold) {
                cur = Builder(m.groupValues[1].toInt(), mutableListOf(m.groupValues[2].trim()), section).also { items += it }
                inNote = false; prevFull = s
                continue
            }
            val prevSep = k > 0 && SEP.matches(texts[k - 1])
            val nextSep = k + 1 < texts.size && SEP.matches(texts[k + 1])
            if (line.bold && !line.highlight && prevSep && nextSep) {   // FOR HERE, TO GO, ...
                section = body
                if (body !in sections) sections += body
                cur = null
                continue
            }
            val c = cur
            if (c == null) {
                if (items.isEmpty()) headerOther += body else unparsed += body
                continue
            }
            when {
                body.startsWith("- ") && !line.bold -> { c.notes += body.removePrefix("- ").trim(); inNote = true }
                inNote && !line.bold && !line.highlight -> c.notes[c.notes.size - 1] = c.notes.last() + " " + body
                line.highlight -> {
                    if (c.modifiers.isNotEmpty() && wrapped(prevFull, body, c.modifiers.last() + " " + body)) {
                        c.modifiers[c.modifiers.size - 1] = c.modifiers.last() + " " + body
                    } else {
                        c.modifiers += body
                    }
                    inNote = false
                }
                line.bold && c.modifiers.isEmpty() && c.notes.isEmpty() -> c.nameLines += body
                else -> unparsed += body
            }
            prevFull = s
        }
        val footer = (end + 1 until texts.size).map { texts[it].trim() }.filter { it.isNotEmpty() }
        return PrintedTicket(customer, date, time, sections, items.map { it.build() }, footer, headerOther, unparsed, staff)
    }

    /**
     * Is [body] the rest of the line above, wrapped by Square? Square only wraps when the next
     * word didn't fit, so if it would have fitted, it's a new entry. Otherwise the catalog decides
     * when known; without it, join only if the line above has an open bracket or this one starts
     * in lower case.
     */
    internal fun wrapped(prevFull: String, body: String, joined: String): Boolean {
        val first = body.split(' ').firstOrNull { it.isNotEmpty() } ?: ""
        if (prevFull.trimEnd().length + 1 + first.length <= WIDTH) return false
        knownModifiers?.let { return joined.lowercase() in it }
        val p = prevFull
        return p.count { it == '(' } > p.count { it == ')' } || p.count { it == '[' } > p.count { it == ']' } ||
            body.firstOrNull()?.isLowerCase() == true
    }

    private class Builder(val qty: Int, val nameLines: MutableList<String>, val section: String?) {
        val modifiers = ArrayList<String>()
        val notes = ArrayList<String>()
        fun build() = PrintedItem(qty, nameLines.toList(), section, modifiers.toList(), notes.toList())
    }

    companion object {
        /** Characters a line at double width. */
        const val WIDTH = 20
        private val ITEM = Regex("""^\s*(\d+)\s*[xX×]\s+(.*\S)\s*$""")
        private val SEP = Regex("""^\s*-{8,}\s*$""")
        private val DATE = Regex("""^[A-Z][a-z]+ \d{1,2}, \d{4}$""")
        private val TIME = Regex("""^(\d{1,2}:\d{2}(?::\d{2})?\s*[AP]M)(?:\s+(.*\S))?$""")
    }
}
