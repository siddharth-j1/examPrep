package com.examprep.app.pdf

import com.examprep.parser.TextLine
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2

/**
 * Reads a PDF's text layer into [TextLine]s (one per visual line), one page at a time.
 * Mirrors what tools/parse_pyq.py gets from PyMuPDF:
 *  - rotated text (diagonal watermarks) and mostly transparent text are dropped,
 *  - glyphs on the same baseline become one line; a big horizontal gap starts a new line (columns),
 *  - a space is inserted where glyphs have a visible gap but the PDF has no space character.
 */
object PdfLineExtractor {
    class Extraction(val pageCount: Int, val lines: List<TextLine>)

    fun extract(file: File, onPage: (page: Int, pages: Int) -> Unit = { _, _ -> }): Extraction {
        // Temp-file buffering keeps memory low on 4 GB phones.
        PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val collector = LineCollector(doc.numberOfPages, onPage)
            collector.getText(doc) // drives processTextPosition / endPage for every page
            return Extraction(doc.numberOfPages, collector.lines)
        }
    }
}

private class Glyph(
    val x: Float,
    val baseline: Float,
    val width: Float,
    val size: Float,
    val text: String,
    val bold: Boolean,
)

private class LineCollector(
    private val pageCount: Int,
    private val onPage: (Int, Int) -> Unit,
) : PDFTextStripper() {
    val lines = ArrayList<TextLine>()
    private val glyphs = ArrayList<Glyph>()

    override fun startPage(page: PDPage) {
        glyphs.clear()
        super.startPage(page)
    }

    override fun processTextPosition(text: TextPosition) {
        val unicode = text.unicode
        if (unicode.isNullOrEmpty()) return
        // Keep only text aligned to 0/90/180/270°; diagonal text is a watermark.
        val m = text.textMatrix
        val angle = Math.toDegrees(atan2(m.shearY.toDouble(), m.scaleX.toDouble()))
        val offAxis = ((angle % 90) + 90) % 90
        if (offAxis > 2 && offAxis < 88) return
        if (graphicsState.nonStrokeAlphaConstant < 0.8) return // faint overlay text
        val size = text.fontSizeInPt.takeIf { it > 0f } ?: text.heightDir
        glyphs += Glyph(
            x = text.xDirAdj,
            baseline = text.yDirAdj,
            width = text.widthDirAdj,
            size = size,
            text = unicode,
            bold = text.font?.name?.contains("Bold", ignoreCase = true) == true,
        )
    }

    override fun endPage(page: PDPage) {
        lines += buildLines(currentPageNo, page.cropBox.height)
        glyphs.clear()
        onPage(currentPageNo, pageCount)
        super.endPage(page)
    }

    private fun buildLines(page: Int, pageHeight: Float): List<TextLine> {
        if (glyphs.isEmpty()) return emptyList()
        val rows = ArrayList<MutableList<Glyph>>()
        var row = ArrayList<Glyph>()
        var rowBaseline = 0f
        for (g in glyphs.sortedWith(compareBy({ it.baseline }, { it.x }))) {
            if (row.isNotEmpty() && abs(g.baseline - rowBaseline) > maxOf(1f, g.size * 0.35f)) {
                rows += row
                row = ArrayList()
            }
            if (row.isEmpty()) rowBaseline = g.baseline
            row += g
        }
        rows += row
        return rows.flatMap { r -> segments(r.sortedBy { it.x }).map { toLine(page, pageHeight, it) } }
            .filter { it.text.isNotBlank() }
    }

    /** Split a row where there's a gap wider than ~3 characters (multi-column layouts). */
    private fun segments(row: List<Glyph>): List<List<Glyph>> {
        val out = mutableListOf(mutableListOf(row.first()))
        for (g in row.drop(1)) {
            val prev = out.last().last()
            val gap = g.x - (prev.x + prev.width)
            if (gap > 3f * maxOf(g.size, prev.size)) out += mutableListOf(g) else out.last() += g
        }
        return out
    }

    private fun toLine(page: Int, pageHeight: Float, seg: List<Glyph>): TextLine {
        val sb = StringBuilder()
        var prev: Glyph? = null
        for (g in seg) {
            if (prev != null) {
                // Some PDFs fake bold by drawing each glyph twice at almost the same spot.
                if (g.text == prev.text && abs(g.x - prev.x) < prev.width * 0.3f) continue
                val gap = g.x - (prev.x + prev.width)
                if (gap > 0.15f * maxOf(g.size, prev.size) && !sb.endsWith(" ") && g.text != " ") sb.append(' ')
            }
            sb.append(g.text)
            prev = g
        }
        val top = seg.minOf { it.baseline - it.size * 0.8f }
        val visible = seg.filter { it.text.isNotBlank() }
        return TextLine(
            page = page,
            y = (top / pageHeight).coerceIn(0f, 1f),
            text = sb.toString().replace(WHITESPACE, " ").trim(),
            bold = visible.isNotEmpty() && visible.all { it.bold },
        )
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}
