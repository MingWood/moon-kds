package com.moonwake.kds.core.ingest

/** A run of text with one style. */
data class Span(val text: String, val bold: Boolean, val highlight: Boolean, val wide: Boolean)

/** One printed line. Style checks look only at non-blank characters. */
data class StyledLine(val spans: List<Span>) {
    val text: String get() = spans.joinToString("") { it.text }
    val bold: Boolean get() = all { it.bold }
    val highlight: Boolean get() = all { it.highlight }

    private fun all(f: (Span) -> Boolean): Boolean {
        val styled = spans.filter { it.text.isNotBlank() }
        return styled.isNotEmpty() && styled.all(f)
    }

    /** Text with style marks, for logs and diagnostics: **bold**, [highlight]. */
    fun marked(): String = spans.joinToString("") { s ->
        var t = s.text
        if (s.bold && t.isNotBlank()) t = "**$t**"
        if (s.highlight && t.isNotBlank()) t = "[$t]"
        t
    }
}

/**
 * Decodes Star line-mode text as Square sends it to a Fresh KDS unit (D-026).
 * Mirrors tools/printer-capture/starline.py, which was built from real captures.
 */
object StarLineDecoder {
    private const val ESC = 0x1B
    private const val GS = 0x1D
    private const val RS = 0x1E
    private const val LF = 0x0A
    private const val ETB = 0x17

    /** Star document or ETB-counter commands mark a Star line-mode stream. */
    fun isStarLineMode(data: ByteArray): Boolean =
        indexOf(data, byteArrayOf(0x1B, 0x1D, 0x03)) >= 0 || indexOf(data, byteArrayOf(0x1B, 0x1E, 0x45)) >= 0

    /** True if the stream contains Star raster graphics (an image ticket, not text). */
    fun hasRaster(data: ByteArray): Boolean = indexOf(data, byteArrayOf(0x1B, 0x2A, 0x72, 0x41)) >= 0

    fun decode(data: ByteArray): List<StyledLine> {
        val lines = ArrayList<MutableList<Span>>().apply { add(ArrayList()) }
        var bold = false
        var highlight = false
        var wide = false
        val cur = StringBuilder()

        fun flushSpan() {
            if (cur.isEmpty()) return
            val l = lines.last()
            val last = l.lastOrNull()
            if (last != null && last.bold == bold && last.highlight == highlight && last.wide == wide) {
                l[l.size - 1] = last.copy(text = last.text + cur)
            } else {
                l += Span(cur.toString(), bold, highlight, wide)
            }
            cur.clear()
        }

        fun u(i: Int) = data[i].toInt() and 0xFF
        var i = 0
        val n = data.size
        while (i < n) {
            val b = u(i)
            if (b == ESC && i + 1 < n) {
                val c = u(i + 1)
                when {
                    c == 0x45 -> { flushSpan(); bold = true; i += 2 }            // ESC E: bold on
                    c == 0x46 -> { flushSpan(); bold = false; i += 2 }           // ESC F: bold off
                    c == 0x34 -> { flushSpan(); highlight = true; i += 2 }       // ESC 4: highlight on
                    c == 0x35 -> { flushSpan(); highlight = false; i += 2 }      // ESC 5: highlight off
                    (c == 0x57 || c == 0x68) && i + 2 < n -> {                   // ESC W n / ESC h n: size
                        flushSpan()
                        if (c == 0x57) wide = u(i + 2) == 1 || u(i + 2) == 0x31
                        i += 3
                    }
                    c == 0x69 && i + 3 < n -> i += 4                              // ESC i n1 n2: size
                    c == 0x64 && i + 2 < n -> i += 3                              // ESC d n: cut
                    c == 0x61 && i + 2 < n -> {                                   // ESC a n: feed n lines
                        flushSpan(); repeat(u(i + 2)) { lines.add(ArrayList()) }; i += 3
                    }
                    c == GS && i + 2 < n -> i += when {
                        u(i + 2) == 0x03 && i + 5 < n -> 6                        // ESC GS ETX s n1 n2: document start/end
                        u(i + 2) == 0x61 && i + 3 < n -> 4                        // ESC GS a n: alignment
                        else -> 3
                    }
                    c == RS && i + 3 < n -> i += 4                                // ESC RS x n: status control
                    c == 0x2A && i + 3 < n && u(i + 2) == 0x72 -> i += 4          // ESC * r X: raster settings
                    else -> i += 2
                }
                continue
            }
            when {
                b == LF -> { flushSpan(); lines.add(ArrayList()) }
                b == ETB || b < 0x20 -> Unit
                else -> cur.append(if (b < 0x80) b.toChar() else CP1252_HIGH.getOrElse(b - 0x80) { '\uFFFD' })
            }
            i++
        }
        flushSpan()
        val out = lines.map { StyledLine(it) }.toMutableList()
        while (out.isNotEmpty() && out.last().text.isBlank()) out.removeAt(out.size - 1)
        while (out.isNotEmpty() && out.first().text.isBlank()) out.removeAt(0)
        return out
    }

    private fun indexOf(data: ByteArray, pat: ByteArray): Int {
        outer@ for (i in 0..data.size - pat.size) {
            for (j in pat.indices) if (data[i + j] != pat[j]) continue@outer
            return i
        }
        return -1
    }

    /** Windows-1252 0x80..0x9F, then Latin-1 for 0xA0..0xFF. */
    private val CP1252_HIGH: String =
        "€\uFFFD‚ƒ„…†‡ˆ‰Š‹Œ\uFFFDŽ\uFFFD\uFFFD‘’“”•–—˜™š›œ\uFFFDžŸ" +
            (0xA0..0xFF).map { it.toChar() }.joinToString("")
}
