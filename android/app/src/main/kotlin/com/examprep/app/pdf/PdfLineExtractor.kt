package com.examprep.app.pdf

import com.examprep.parser.ReadingOrder
import com.examprep.parser.TextLine
import com.tom_roush.pdfbox.contentstream.operator.DrawObject
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.OperatorProcessor
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * Reads a PDF's text layer into [TextLine]s in reading order, one page at a time, together with
 * where its pictures are:
 *  - rotated text (diagonal watermarks) and mostly transparent text are dropped,
 *  - glyphs on the same baseline form a row, split where there is a wide gap (columns, option grids),
 *  - a space is inserted where glyphs have a visible gap but the PDF has no space character,
 *  - pictures become image lines at their position, so the parser attaches each one to the
 *    question it sits in; logos repeated on many pages, tiny icons and full-page backgrounds are
 *    left out, and pictures split into tiles are merged,
 *  - [ReadingOrder] orders each page (two-column pages: left column first).
 */
object PdfLineExtractor {
    /** A picture's box on its page, as fractions of the page (0,0 = top left). */
    data class PageImage(val id: Int, val page: Int, val x0: Float, val y0: Float, val x1: Float, val y1: Float)

    class Extraction(val pageCount: Int, val lines: List<TextLine>, val images: List<PageImage>)

    fun extract(file: File, onPage: (page: Int, pages: Int) -> Unit = { _, _ -> }): Extraction {
        // Temp-file buffering keeps memory low on 4 GB phones.
        PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val collector = LineCollector(doc.numberOfPages, onPage)
            collector.getText(doc) // drives processTextPosition / endPage for every page
            return collector.finish()
        }
    }
}

private class Glyph(
    val x: Float,
    val baseline: Float,
    val width: Float,
    val size: Float,
    val text: String,
    var bold: Boolean,
    val color: Int?, // 0xRRGGBB, null when black/grey or unknown
)

/** An image drawing on a page: its box (fractions) and what identifies the picture across pages. */
private class Placement(val page: Int, var x0: Float, var y0: Float, var x1: Float, var y1: Float, val key: String)

private class LineCollector(
    private val pageCount: Int,
    private val onPage: (Int, Int) -> Unit,
) : PDFTextStripper() {
    private val pages = ArrayList<List<TextLine>>()
    private val placements = ArrayList<Placement>()
    private val glyphs = ArrayList<Glyph>()
    private val pageImages = ArrayList<Placement>()
    private var pageW = 1f
    private var pageH = 1f
    private var pageLeft = 0f
    private var pageTop = 0f

    init {
        // Text extraction normally skips images ("Do" on an image does nothing); record where they are.
        addOperator(ImageRecorder("Do"))
        addOperator(ImageRecorder("BI")) // inline images
    }

    override fun startPage(page: PDPage) {
        glyphs.clear()
        pageImages.clear()
        val box = page.cropBox
        pageW = box.width
        pageH = box.height
        pageLeft = box.lowerLeftX
        pageTop = box.upperRightY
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
        val rgb = try { graphicsState.nonStrokingColor?.toRGB() } catch (e: Exception) { null }
        glyphs += Glyph(
            x = text.xDirAdj,
            baseline = text.yDirAdj,
            width = text.widthDirAdj,
            size = size,
            text = unicode,
            // A bold font, or "fake bold": a regular font drawn with an outline stroke.
            bold = text.font?.name?.contains("Bold", ignoreCase = true) == true || graphicsState.textState.renderingMode in STROKED,
            color = rgb?.takeIf { isColoured(it) },
        )
    }

    override fun endPage(page: PDPage) {
        pages += buildLines(currentPageNo, page.cropBox.width, page.cropBox.height)
        placements += pageImages // filtered and merged in finish(), once logos repeated across pages are known
        glyphs.clear()
        pageImages.clear()
        onPage(currentPageNo, pageCount)
        super.endPage(page)
    }

    /** Pictures that are part of the content (see class doc), numbered, then every page in reading order. */
    fun finish(): PdfLineExtractor.Extraction {
        // 1. Leave out page furniture: logos/watermarks (the same picture in the same place on many
        //    pages), tiny icons and spacer pixels, full-page backgrounds.
        val repeatLimit = maxOf(3, pageCount / 3)
        val pagesPerKey = placements.groupBy { it.key }.mapValues { (_, v) -> v.map { it.page }.toSet().size }
        val content = placements.filter { p ->
            val w = p.x1 - p.x0
            val h = p.y1 - p.y0
            val tiny = w < 0.04f || h < 0.025f || w * h < 0.004f
            val background = w > 0.85f && h > 0.85f
            !tiny && !background && (pagesPerKey[p.key] ?: 0) < repeatLimit
        }
        // 2. Then join pictures that are really one: tiles and overlays.
        val merged = content.groupBy { it.page }.toSortedMap().values.flatMap(::mergeTiles)
        val images = merged.mapIndexed { i, p -> PdfLineExtractor.PageImage(i, p.page, p.x0, p.y0, p.x1, p.y1) }
        val byPage = images.groupBy { it.page }
        val lines = pages.flatMapIndexed { index, text ->
            val page = index + 1
            // A picture takes its place in the reading order at its bottom edge: it comes after the
            // text that starts beside it ("A." next to an option picture) and before what follows it.
            val pictures = byPage[page].orEmpty().map { TextLine(page, it.y1 - 0.002f, "", x0 = it.x0, x1 = it.x1, image = it.id) }
            ReadingOrder.order(text + pictures)
        }
        return PdfLineExtractor.Extraction(pageCount, lines, images)
    }

    /**
     * Pictures that are really one: one inside the other (a label or arrow image over a photo), or
     * tiles/strips laid edge to edge. Pictures that merely sit near each other stay separate.
     */
    private fun mergeTiles(list: List<Placement>): List<Placement> {
        val out = ArrayList<Placement>()
        fun area(x0: Float, y0: Float, x1: Float, y1: Float) = maxOf(0f, x1 - x0) * maxOf(0f, y1 - y0)
        fun belongsTogether(o: Placement, p: Placement): Boolean {
            val inter = area(maxOf(o.x0, p.x0), maxOf(o.y0, p.y0), minOf(o.x1, p.x1), minOf(o.y1, p.y1))
            val smaller = minOf(area(o.x0, o.y0, o.x1, o.y1), area(p.x0, p.y0, p.x1, p.y1))
            if (smaller > 0 && inter >= 0.9f * smaller) return true // nested
            val xOverlap = minOf(o.x1, p.x1) - maxOf(o.x0, p.x0)
            val yOverlap = minOf(o.y1, p.y1) - maxOf(o.y0, p.y0)
            // Tiles of one picture line up exactly: strips share both side edges, columns both top and bottom.
            // Tiles touch (< 0.1% of the page); separate pictures stacked as options have a small gap.
            val stacked = (kotlin.math.abs(p.y0 - o.y1) < 0.001f || kotlin.math.abs(o.y0 - p.y1) < 0.001f) &&
                xOverlap > 0 && kotlin.math.abs(p.x0 - o.x0) < 0.01f && kotlin.math.abs(p.x1 - o.x1) < 0.01f
            val sideBySide = (kotlin.math.abs(p.x0 - o.x1) < 0.001f || kotlin.math.abs(o.x0 - p.x1) < 0.001f) &&
                yOverlap > 0 && kotlin.math.abs(p.y0 - o.y0) < 0.01f && kotlin.math.abs(p.y1 - o.y1) < 0.01f
            return stacked || sideBySide
        }
        for (p in list.sortedWith(compareBy({ it.y0 }, { it.x0 }))) {
            val near = out.firstOrNull { belongsTogether(it, p) }
            if (near == null) out += Placement(p.page, p.x0, p.y0, p.x1, p.y1, p.key)
            else { near.x0 = minOf(near.x0, p.x0); near.y0 = minOf(near.y0, p.y0); near.x1 = maxOf(near.x1, p.x1); near.y1 = maxOf(near.y1, p.y1) }
        }
        return out
    }

    /** Records the box of a drawn image (the unit square under the current transform); forms are drawn as usual. */
    private inner class ImageRecorder(private val op: String) : OperatorProcessor() {
        private val forms = DrawObject()

        override fun getName() = op

        override fun process(operator: Operator, operands: List<COSBase>) {
            if (op == "Do") {
                val name = operands.firstOrNull() as? COSName ?: return
                val resources = resources ?: return
                if (!resources.isImageXObject(name)) {
                    forms.setContext(this@LineCollector)
                    forms.process(operator, operands)
                    return
                }
                val image = resources.getXObject(name) as? PDImageXObject ?: return
                record("${image.width}x${image.height}:${image.cosObject.length}")
            } else {
                record("inline")
            }
        }

        private fun record(id: String) {
            if (graphicsState.nonStrokeAlphaConstant < 0.5) return // faint watermark
            val m = graphicsState.currentTransformationMatrix
            val xs = floatArrayOf(m.translateX, m.translateX + m.scaleX, m.translateX + m.shearX, m.translateX + m.scaleX + m.shearX)
            val ys = floatArrayOf(m.translateY, m.translateY + m.shearY, m.translateY + m.scaleY, m.translateY + m.shearY + m.scaleY)
            val x0 = ((xs.min() - pageLeft) / pageW).coerceIn(0f, 1f)
            val x1 = ((xs.max() - pageLeft) / pageW).coerceIn(0f, 1f)
            val y0 = ((pageTop - ys.max()) / pageH).coerceIn(0f, 1f)
            val y1 = ((pageTop - ys.min()) / pageH).coerceIn(0f, 1f)
            if (x1 <= x0 || y1 <= y0) return
            // Same picture in the same place on many pages = logo/watermark. Position in 2% steps.
            val key = "$id@${(x0 * 50).roundToInt()},${(y0 * 50).roundToInt()}"
            pageImages += Placement(currentPageNo, x0, y0, x1, y1, key)
        }
    }

    private fun buildLines(page: Int, pageWidth: Float, pageHeight: Float): List<TextLine> {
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
        return rows.flatMap { r -> segments(r.sortedBy { it.x }).map { toLine(page, pageWidth, pageHeight, it) } }
            .filter { it.text.isNotBlank() }
    }

    /**
     * Split a row where there's a gap wider than ~1.5 characters: column gutters and option grids.
     * [ReadingOrder] joins pieces of one column back together.
     */
    private fun segments(row: List<Glyph>): List<List<Glyph>> {
        val out = mutableListOf(mutableListOf(row.first()))
        for (g in row.drop(1)) {
            val prev = out.last().last()
            val gap = g.x - (prev.x + prev.width)
            if (gap > 1.5f * maxOf(g.size, prev.size)) out += mutableListOf(g) else out.last() += g
        }
        return out
    }

    private fun toLine(page: Int, pageWidth: Float, pageHeight: Float, seg: List<Glyph>): TextLine {
        val sb = StringBuilder()
        var prev: Glyph? = null
        for (g in seg) {
            if (prev != null) {
                // Some PDFs fake bold by drawing each glyph twice at almost the same spot.
                if (g.text == prev.text && abs(g.x - prev.x) < prev.width * 0.3f) { prev.bold = true; continue }
                val gap = g.x - (prev.x + prev.width)
                if (gap > 0.15f * maxOf(g.size, prev.size) && !sb.endsWith(" ") && g.text != " ") sb.append(' ')
            }
            sb.append(g.text)
            prev = g
        }
        val top = seg.minOf { it.baseline - it.size * 0.8f }
        val visible = seg.filter { it.text.isNotBlank() }
        // The line's colour: one non-grey colour on most of its letters (answers are often green/blue/red).
        val colour = visible.mapNotNull { it.color }.groupingBy { it }.eachCount().maxByOrNull { it.value }
            ?.takeIf { it.value * 2 > visible.size }?.key
        return TextLine(
            page = page,
            y = (top / pageHeight).coerceIn(0f, 1f),
            text = sb.toString().replace(WHITESPACE, " ").trim(),
            // Bold when most letters are ("C. Ketosis" with only the answer text bold counts).
            bold = visible.isNotEmpty() && visible.count { it.bold } >= visible.size * 0.6f,
            x0 = (seg.first().x / pageWidth).coerceIn(0f, 1f),
            x1 = ((seg.last().x + seg.last().width) / pageWidth).coerceIn(0f, 1f),
            color = colour,
        )
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
        val STROKED = setOf(RenderingMode.STROKE, RenderingMode.FILL_STROKE, RenderingMode.STROKE_CLIP, RenderingMode.FILL_STROKE_CLIP)

        /** Not black, white or grey: the channels differ noticeably. */
        fun isColoured(rgb: Int): Boolean {
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            return maxOf(r, g, b) - minOf(r, g, b) > 60
        }
    }
}
