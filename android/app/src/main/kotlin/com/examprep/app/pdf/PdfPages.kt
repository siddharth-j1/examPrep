package com.examprep.app.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/**
 * Page rendering with Android's built-in PDF renderer. One page may be open at a time and the
 * renderer isn't thread-safe, so every call goes through one lock.
 */
class PdfPages private constructor(private val fd: ParcelFileDescriptor, private val renderer: PdfRenderer) : Closeable {
    private val lock = Mutex()
    @Volatile private var closed = false
    val pageCount: Int = renderer.pageCount

    /** Page size in points (1/72 inch). */
    suspend fun pageSize(index: Int): Pair<Int, Int> = lock.withLock {
        check(!closed) { "closed" }
        withContext(Dispatchers.IO) { renderer.openPage(index).use { it.width to it.height } }
    }

    /** The whole page [index] (0-based), [widthPx] wide, on white. */
    suspend fun renderPage(index: Int, widthPx: Int): Bitmap = lock.withLock {
        check(!closed) { "closed" }
        withContext(Dispatchers.IO) {
            renderer.openPage(index).use { page ->
                val scale = widthPx.toFloat() / page.width
                val bmp = Bitmap.createBitmap(widthPx, (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        }
    }

    /**
     * The part of page [index] between [x0]..[x1] and [y0]..[y1] (fractions of the page),
     * [widthPx] wide: a question's original snippet.
     */
    suspend fun renderRegion(index: Int, x0: Float, y0: Float, x1: Float, y1: Float, widthPx: Int): Bitmap = lock.withLock {
        check(!closed) { "closed" }
        withContext(Dispatchers.IO) {
            renderer.openPage(index).use { page ->
                val bx = x0 * page.width
                val by = y0 * page.height
                val scale = widthPx / ((x1 - x0) * page.width)
                val h = ((y1 - y0) * page.height * scale).toInt().coerceIn(1, 4000)
                val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                val m = Matrix().apply { setScale(scale, scale); postTranslate(-bx * scale, -by * scale) }
                page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        }
    }

    /** Closes once no page is being rendered (a render that is running finishes first). */
    override fun close() {
        if (closed) return
        closed = true
        @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
        kotlinx.coroutines.GlobalScope.launch(Dispatchers.IO) {
            lock.withLock {
                runCatching { renderer.close() }
                runCatching { fd.close() }
            }
        }
    }

    companion object {
        // Snippets: the last couple of PDFs stay open, and recent snippets are kept in memory.
        private val openLock = Mutex()
        private val openPdfs = LinkedHashMap<String, PdfPages>()
        private val snippets = android.util.LruCache<String, Bitmap>(16)

        private suspend fun shared(file: File): PdfPages = openLock.withLock {
            openPdfs[file.path]?.takeIf { !it.closed }?.let { return it }
            val p = withContext(Dispatchers.IO) { open(file) }
            openPdfs[file.path] = p
            while (openPdfs.size > 2) openPdfs.remove(openPdfs.keys.first())?.close()
            p
        }

        /** A region of a page of [file] (see [renderRegion]); null if the PDF can't be rendered. */
        suspend fun region(file: File, page: Int, x0: Float, y0: Float, x1: Float, y1: Float, widthPx: Int): Bitmap? {
            val key = "${file.path}#$page:$x0,$y0,$x1,$y1@$widthPx"
            snippets.get(key)?.let { return it }
            repeat(2) { // a PDF closed in between is opened again
                try {
                    val pdf = shared(file)
                    if (page - 1 !in 0 until pdf.pageCount) return null
                    return pdf.renderRegion(page - 1, x0, y0, x1, y1, widthPx).also { snippets.put(key, it) }
                } catch (e: IllegalStateException) {
                    // closed while we waited: retry
                } catch (e: Exception) {
                    Log.w("PdfPages", "Snippet failed", e)
                    return null
                }
            }
            return null
        }

        fun open(file: File): PdfPages {
            val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            return try { PdfPages(fd, PdfRenderer(fd)) } catch (e: Throwable) { fd.close(); throw e }
        }

        /**
         * Saves each picture's area of its page as a JPEG in [outDir]: the page is rendered, not the
         * embedded image, so arrows and labels drawn over the picture are kept. Returns id → file;
         * pictures that fail are left out.
         */
        fun cropImages(pdf: File, images: List<PdfLineExtractor.PageImage>, outDir: File, maxSidePx: Int = 1400): Map<Int, File> {
            if (images.isEmpty()) return emptyMap()
            outDir.mkdirs()
            val out = HashMap<Int, File>()
            try {
                ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    PdfRenderer(fd).use { renderer ->
                        for ((page, onPage) in images.groupBy { it.page }) {
                            if (page - 1 !in 0 until renderer.pageCount) continue
                            renderer.openPage(page - 1).use { p ->
                                for (img in onPage) {
                                    runCatching { out[img.id] = crop(p, img, outDir, maxSidePx) }
                                        .onFailure { Log.w("PdfPages", "Picture ${img.id} on page $page failed", it) }
                                }
                            }
                        }
                    }
                }
            } catch (e: Throwable) {
                Log.w("PdfPages", "Can't render pictures from ${pdf.name}", e)
            }
            return out
        }

        private fun crop(page: PdfRenderer.Page, img: PdfLineExtractor.PageImage, outDir: File, maxSidePx: Int): File {
            val pad = 0.002f // just enough not to clip the picture's edge
            val x0 = (img.x0 - pad).coerceAtLeast(0f) * page.width
            val y0 = (img.y0 - pad).coerceAtLeast(0f) * page.height
            val x1 = (img.x1 + pad).coerceAtMost(1f) * page.width
            val y1 = (img.y1 + pad).coerceAtMost(1f) * page.height
            val w = x1 - x0
            val h = y1 - y0
            val scale = minOf(maxSidePx / maxOf(w, h), 3f) // sharp on phones, never huge
            val bmp = Bitmap.createBitmap((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            try {
                bmp.eraseColor(Color.WHITE)
                val m = Matrix().apply { setScale(scale, scale); postTranslate(-x0 * scale, -y0 * scale) }
                page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val file = File(outDir, "img_${img.id}.jpg")
                file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                return file
            } finally {
                bmp.recycle()
            }
        }
    }
}
