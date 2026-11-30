package com.examprep.parser

import kotlin.math.roundToInt

/** Removes page furniture (running headers, footers, page numbers) from extracted lines. */
object LineCleaner {
    private const val TOP_BAND = 0.06f
    private const val BOTTOM_BAND = 0.94f
    private const val EDGE_TOP = 0.12f
    private const val EDGE_BOTTOM = 0.88f

    fun clean(lines: List<TextLine>, pageCount: Int): List<TextLine> {
        val inBody = lines.filter { it.image != null || (it.text.isNotBlank() && it.y >= TOP_BAND && it.y <= BOTTOM_BAND) }
        return dropRepeated(inBody, pageCount)
    }

    /**
     * Running headers/footers are the same text at the same height on many pages, near the edge.
     * Headings like "Concept:" or "Final Answer:" also repeat, but at varying heights, so they stay.
     */
    private fun dropRepeated(lines: List<TextLine>, pageCount: Int): List<TextLine> {
        fun key(l: TextLine) = l.text to (l.y * 50).roundToInt() // 2%-of-page height buckets
        val counts = lines.groupingBy(::key).eachCount()
        val limit = maxOf(3, pageCount / 3)
        return lines.filter { it.image != null || (counts[key(it)] ?: 0) < limit || (it.y > EDGE_TOP && it.y < EDGE_BOTTOM) }
    }
}
