package com.moonwake.kds.app.ui

/** Pure layout rules for the ticket board, so they can be tested off the device. */
object BoardPacking {
    /**
     * Splits a ticket's item heights into columns of at most [budget] each, in order. An item
     * taller than the budget still gets a column of its own (never dropped, never split).
     */
    fun columns(heights: List<Int>, budget: Int): List<List<Int>> {
        val cols = ArrayList<MutableList<Int>>().apply { add(ArrayList()) }
        var used = 0
        heights.forEachIndexed { k, h ->
            if (cols.last().isNotEmpty() && used + h > budget) { cols += ArrayList<Int>(); used = 0 }
            cols.last() += k; used += h
        }
        return cols
    }

    class Board(val x: IntArray, val y: IntArray, val width: Int)

    /**
     * Places tickets (width to height) oldest first: down a column while they fit in [height],
     * then the next column. A ticket wider than one column takes its own columns.
     */
    fun board(sizes: List<Pair<Int, Int>>, col: Int, gap: Int, height: Int): Board {
        val xs = IntArray(sizes.size); val ys = IntArray(sizes.size)
        var x = 0; var y = 0; var colUsed = false
        sizes.forEachIndexed { k, (w, h) ->
            if (w > col + 1) {
                if (colUsed) { x += col + gap; colUsed = false }
                xs[k] = x; ys[k] = 0
                x += w + gap; y = 0
            } else {
                if (colUsed && y + h > height) { x += col + gap; y = 0 }
                xs[k] = x; ys[k] = y
                y += h + gap; colUsed = true
            }
        }
        val width = if (colUsed) x + col else (x - gap).coerceAtLeast(0)
        return Board(xs, ys, width)
    }
}
