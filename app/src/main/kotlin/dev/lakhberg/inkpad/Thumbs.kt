package dev.lakhberg.inkpad

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import java.io.File

/** Paper colours shared by the editor and the thumbnails. */
const val PAPER_ARGB = 0xFFF6F3EA.toInt()
/** The area around the pages in the editor: neutral grey in the light theme, dark grey (not black, so black pages keep an edge) in the dark theme. */
fun deskColor(dark: Boolean) = androidx.compose.ui.graphics.Color(if (dark) 0xFF17181B else 0xFFDADBDE)

enum class Layer { Highlighter, Ink, All }

/**
 * Draws strokes the way the editor does onto [c], whose current matrix already maps world -> canvas. Highlighter strokes
 * go UNDER the ink (like Notewise) so highlighted handwriting stays crisp, whatever order they were drawn in. The matrix
 * goes on the canvas itself: the renderer's own transform argument ignored translations on the Pad.
 */
fun drawStrokes(c: Canvas, renderer: CanvasStrokeRenderer, strokes: List<Stroke>, layer: Layer = Layer.All) {
    val identity = Matrix()
    if (layer != Layer.Ink) for (s in strokes) if (Pens.toolOf(s.brush.family) == Tool.Highlighter) renderer.draw(c, s, identity)
    if (layer != Layer.Highlighter) for (s in strokes) if (Pens.toolOf(s.brush.family) != Tool.Highlighter) renderer.draw(c, s, identity)
}

object Thumbs {
    /** Writes a PNG of the page (paper + strokes) about [widthPx] wide. Runs on the IO thread. */
    fun render(strokes: List<Stroke>, page: PageMeta, out: File, background: Bitmap? = null, widthPx: Int = 420) {
        val bmp = renderBitmap(strokes, page, background, widthPx)
        val tmp = File(out.parentFile, out.name + ".tmp")
        tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
        tmp.renameTo(out)
        bmp.recycle()
    }

    /** The page as a bitmap: PDF page or paper, then the strokes (highlighter multiplies). */
    fun renderBitmap(strokes: List<Stroke>, page: PageMeta, background: Bitmap?, widthPx: Int): Bitmap {
        val scale = widthPx / page.w
        val h = (page.h * scale).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        if (background != null) c.drawBitmap(background, null, android.graphics.Rect(0, 0, widthPx, h), null)
        else {
            c.drawColor(page.bg.argb)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(c), Size(widthPx.toFloat(), h.toFloat())) {
                withTransform({ scale(scale, scale, Offset.Zero) }) { page.paper.draw(this, 0f, 0f, page.w, page.h, 1f / scale, page.bg.line, page.level) }
            }
        }
        c.save(); c.scale(scale, scale)
        drawStrokes(c, CanvasStrokeRenderer.create(), strokes)
        c.restore()
        return bmp
    }
}
