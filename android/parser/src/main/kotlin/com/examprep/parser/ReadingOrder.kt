package com.examprep.parser

/**
 * Puts one page's line pieces into reading order.
 *
 * The extractor splits every text row wherever there is a wide horizontal gap, so a row can arrive as
 * several pieces (two columns, an option grid "(a) X    (b) Y", justified text with a wide space).
 *
 * - **Two columns** are recognised from the page itself: a vertical gutter that almost no line
 *   crosses, with text on both sides over a tall stretch of the page, and lines on each side that run
 *   up to that side's edge (wrapped prose does; a short option grid does not). Such a page is read band
 *   by band: a line crossing the gutter (title, wide figure) closes a band, and inside a band the
 *   whole left column comes before the right one.
 * - Otherwise the page is read row by row, left to right, which keeps option grids in order.
 *
 * Pieces of one row on the same side that are close together are joined back into one line.
 */
object ReadingOrder {
    private const val EPS = 0.005f
    private const val ROW_TOLERANCE = 0.004f
    private const val JOIN_GAP = 0.045f

    fun order(page: List<TextLine>): List<TextLine> {
        if (page.size < 2) return page
        val gutter = findGutter(page.filter { it.image == null })
        fun side(l: TextLine) = when {
            gutter == null -> 0
            l.x1 <= gutter + EPS -> -1
            l.x0 >= gutter - EPS -> 1
            else -> 0 // crosses the gutter
        }

        // Rows, then neighbouring pieces of a row joined.
        val rows = mutableListOf<MutableList<TextLine>>()
        for (l in page.sortedWith(compareBy({ it.y }, { it.x0 }))) {
            val row = rows.lastOrNull()
            if (row != null && l.y - row.first().y <= ROW_TOLERANCE) row += l else rows += mutableListOf(l)
        }
        val pieces = rows.flatMap { row ->
            val out = mutableListOf<TextLine>()
            for (l in row.sortedBy { it.x0 }) {
                val prev = out.lastOrNull()
                if (prev != null && prev.image == null && l.image == null && l.x0 - prev.x1 < JOIN_GAP && side(prev) == side(l)) {
                    out[out.lastIndex] = prev.copy(
                        text = prev.text + " " + l.text, x1 = l.x1, bold = prev.bold && l.bold,
                        color = prev.color.takeIf { it == l.color },
                    )
                } else out += l
            }
            out
        }
        if (gutter == null) return pieces

        val ordered = ArrayList<TextLine>(pieces.size)
        val left = ArrayList<TextLine>()
        val right = ArrayList<TextLine>()
        for (l in pieces) {
            when (side(l)) {
                -1 -> left += l
                1 -> right += l
                else -> { ordered += left; ordered += right; left.clear(); right.clear(); ordered += l }
            }
        }
        ordered += left
        ordered += right
        return ordered
    }

    /** x of the column gutter, or null for a single-column page. */
    private fun findGutter(text: List<TextLine>): Float? {
        if (text.size < 12) return null
        var best = 0f
        var bestCross = Int.MAX_VALUE
        var g = 0.30f
        while (g <= 0.701f) {
            val cross = text.count { it.x0 < g - EPS && it.x1 > g + EPS }
            if (cross < bestCross) { bestCross = cross; best = g }
            g += 0.01f
        }
        if (bestCross > text.size * 0.12f) return null
        val left = text.filter { it.x1 <= best + EPS }
        val right = text.filter { it.x0 >= best - EPS }
        fun tall(side: List<TextLine>) = side.size >= 6 && side.maxOf { it.y } - side.minOf { it.y } >= 0.3f
        // Wrapped prose reaches the column's right edge on many lines; a grid of short options doesn't.
        fun filled(side: List<TextLine>): Boolean {
            val edge = side.maxOf { it.x1 }
            return side.count { it.x1 >= edge - 0.06f } >= side.size * 0.25f
        }
        if (!tall(left) || !tall(right) || !filled(left) || !filled(right)) return null
        // Snap to the middle of the empty band between the columns.
        return (left.maxOf { it.x1 } + right.minOf { it.x0 }) / 2
    }
}
