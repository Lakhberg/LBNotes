package dev.lakhberg.inkpad

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.mutableStateMapOf
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.WeakHashMap
import kotlin.math.roundToInt

/**
 * Dense pages are rasterised once, on a background thread, and scrolling then just moves a picture (one draw call) instead of
 * re-issuing thousands of stroke draws every frame: with 1500 strokes on each of three visible pages that cost 150 ms per
 * frame. Strokes added after the bake are drawn live on top until the next bake replaces the picture.
 * Used only up to 100% zoom (the picture is rendered at the zoom it was baked for); zoomed in, strokes are culled instead.
 */
class PageBitmapCache(private val scope: CoroutineScope) {
    /** [spare] is the previous picture of this page: it is no longer shown, so the next bake can paint into it instead of allocating. */
    class Entry(val bmp: Bitmap, val strokes: List<Stroke>, val zoom: Float, val spare: Bitmap? = null)

    val entries = mutableStateMapOf<String, Entry>()   // read while drawing: a finished bake redraws
    private val busy = HashSet<String>()
    /** Pages whose bake failed (out of memory): they are drawn live instead of waiting for a picture that never comes. */
    val failed = HashSet<String>()
    private val bakeRenderer = CanvasStrokeRenderer.create() // only ever used on the bake thread
    @OptIn(ExperimentalCoroutinesApi::class)
    private val bakeThread = Dispatchers.Default.limitedParallelism(1)
    private val bounds = WeakHashMap<Stroke, FloatArray>()

    /** Is [list] exactly the baked strokes, in order, plus (possibly) newer ones appended? Full identity compare (a few microseconds). */
    fun isPrefixOf(e: Entry, list: List<Stroke>): Boolean {
        val b = e.strokes
        if (list.size < b.size) return false
        for (k in b.indices) if (list[k] !== b[k]) return false
        return true
    }

    fun request(pg: PageMeta, list: List<Stroke>, zoom: Float) {
        if (!busy.add(pg.id)) return
        val reuse = entries[pg.id]?.spare
        scope.launch {
            try {
                val bmp = withContext(bakeThread) {
                    val w = (pg.w * zoom).roundToInt().coerceAtLeast(1); val h = (pg.h * zoom).roundToInt().coerceAtLeast(1)
                    val b = if (reuse != null && !reuse.isRecycled && reuse.width == w && reuse.height == h) reuse.also { it.eraseColor(0) }
                            else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    val c = Canvas(b); c.scale(zoom, zoom)
                    drawStrokes(c, bakeRenderer, list)
                    b
                }
                entries[pg.id] = Entry(bmp, list, zoom, spare = entries[pg.id]?.bmp)
            } catch (e: Throwable) { failed.add(pg.id); android.util.Log.w("InkPad", "page bake failed: $e") } // out of memory etc.: the page just draws live
            finally { busy.remove(pg.id) }
        }
    }

    fun retainOnly(ids: Set<String>) { entries.keys.filter { it !in ids }.forEach { entries.remove(it) }; failed.retainAll(ids) }

    /** Page-local bounding box (l, t, r, b) of a stroke, cached; null when it cannot be computed. */
    fun boundsOf(s: Stroke): FloatArray? = bounds.getOrPut(s) {
        val b = s.shape.computeBoundingBox() ?: return null
        floatArrayOf(b.xMin, b.yMin, b.xMax, b.yMax)
    }
}
