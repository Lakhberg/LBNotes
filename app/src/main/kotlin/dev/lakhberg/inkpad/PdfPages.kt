package dev.lakhberg.inkpad

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * Platform PdfRenderer behind one lock: it is not thread-safe and allows a single open page at a time, while saves,
 * thumbnails and the editor all want pages. Never renders a whole page at high zoom: callers ask for exactly the
 * visible region, so memory stays at about one screen of pixels.
 */
class PdfPages(file: File) : AutoCloseable {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(fd)
    val count get() = renderer.pageCount

    /** Page size in PDF points. */
    @Synchronized fun size(i: Int): Pair<Float, Float> = renderer.openPage(i).use { it.width.toFloat() to it.height.toFloat() }

    /** The visible part of page [i] as a [w] x [h] bitmap: the page is [worldW] world units wide, shown at [zoom] and [pan]. */
    @Synchronized fun renderView(i: Int, w: Int, h: Int, worldW: Float, zoom: Float, panX: Float, panY: Float): Bitmap =
        renderer.openPage(i).use { p ->
            val k = worldW / p.width * zoom
            val m = Matrix().apply { setScale(k, k); postTranslate(panX, panY) }
            blank(w, h).also { p.render(it, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
        }

    /** Whole page [i] scaled to [widthPx] wide (thumbnails). */
    @Synchronized fun renderFit(i: Int, widthPx: Int): Bitmap =
        renderer.openPage(i).use { p ->
            val k = widthPx / p.width.toFloat()
            val m = Matrix().apply { setScale(k, k) }
            blank(widthPx, (p.height * k).toInt().coerceAtLeast(1)).also { p.render(it, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
        }

    private fun blank(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }

    @Synchronized override fun close() { renderer.close(); fd.close() }
}
