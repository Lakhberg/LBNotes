package dev.lakhberg.inkpad

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object Exporter {
    private const val PDF_W = 595 // A4 width in points; the height follows each page's aspect ratio

    /**
     * Whole notebook as a PDF. Strokes stay vector (the PDF canvas is not hardware accelerated, so the Ink renderer
     * draws paths); imported PDF pages are embedded as images at about 200 dpi.
     */
    fun writePdf(out: OutputStream, meta: NotebookMeta, store: NotebookStore, pdf: PdfPages?, current: Map<String, List<Stroke>>, onProgress: (Int, Int) -> Unit) {
        val doc = PdfDocument()
        val renderer = CanvasStrokeRenderer.create()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        try {
            meta.pages.forEachIndexed { i, pg ->
                onProgress(i + 1, meta.pages.size)
                val h = (PDF_W * pg.h / pg.w).toInt().coerceAtLeast(1)
                val page = doc.startPage(PdfDocument.PageInfo.Builder(PDF_W, h, i + 1).create())
                val c = page.canvas
                val k = PDF_W / pg.w
                if (pg.pdfPage >= 0 && pdf != null) {
                    val bg = pdf.renderFit(pg.pdfPage, 1650)
                    c.drawBitmap(bg, null, Rect(0, 0, PDF_W, h), paint); bg.recycle()
                } else {
                    c.drawColor(pg.bg.argb)
                    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(c), Size(PDF_W.toFloat(), h.toFloat())) {
                        withTransform({ scale(k, k, Offset.Zero) }) { pg.paper.draw(this, 0f, 0f, pg.w, pg.h, 1f / k, pg.bg.line, pg.level) }
                    }
                }
                val strokes = current[pg.id] ?: PageFile.load(store.pageFile(meta.id, pg.id))
                c.save(); c.scale(k, k)
                drawStrokes(c, renderer, strokes) // highlighter first, so it sits under the ink in the PDF too
                c.restore()
                doc.finishPage(page)
            }
            doc.writeTo(out)
        } finally { doc.close() }
    }

    // ---- backup: every notebook as <id>/<file> inside one zip (thumbnails are regenerated, so they are left out)
    fun writeBackup(out: OutputStream, store: NotebookStore, notebooks: List<NotebookMeta>) {
        ZipOutputStream(out).use { z ->
            for (nb in notebooks) store.dir(nb.id).walkTopDown().filter { it.isFile && !it.name.endsWith(".png") && !it.name.endsWith(".tmp") }.forEach { f ->
                z.putNextEntry(ZipEntry("${nb.id}/${f.relativeTo(store.dir(nb.id)).path}")); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
            }
        }
    }

    /** Restores notebooks that are not here yet (existing ones are never overwritten). Returns (restored, skipped). */
    fun readBackup(input: java.io.InputStream, store: NotebookStore): Pair<Int, Int> {
        val tmpRoot = File(store.dir("restoring-tmp").path).also { it.deleteRecursively(); it.mkdirs() }
        try {
            ZipInputStream(input).use { z ->
                generateSequence { z.nextEntry }.forEach { e ->
                    val parts = e.name.split('/')
                    // accept only <id>/<file> or <id>/trash/<file>; anything else (absolute paths, "..") is ignored
                    val ok = !e.isDirectory && parts.size in 2..3 && parts.none { it.isEmpty() || it == ".." || it == "." || '\\' in it } && (parts.size == 2 || parts[1] == "trash")
                    if (ok) File(tmpRoot, e.name).also { it.parentFile.mkdirs() }.outputStream().use { z.copyTo(it) }
                }
            }
            var restored = 0; var skipped = 0
            tmpRoot.listFiles { f -> f.isDirectory }?.forEach { d ->
                if (store.load(d.name, tmpRoot) == null) return@forEach            // not a notebook
                if (store.dir(d.name).exists()) skipped++ else { d.copyRecursively(store.dir(d.name), true); restored++ }
            }
            return restored to skipped
        } finally { tmpRoot.deleteRecursively() }
    }

    fun writePng(out: OutputStream, bmp: Bitmap) { bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
}
