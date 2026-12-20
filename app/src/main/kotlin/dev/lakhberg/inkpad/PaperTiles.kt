package dev.lakhberg.inkpad

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The paper pattern as ONE repeating image, so a page costs one draw call instead of ~2000 dot/line calls every frame.
 * Tiles are rendered for zoom buckets (quarter octaves) and scaled by the shader matrix in between, so pinching never
 * re-renders anything. The tile's feature sits at (pad, pad); the caller shifts the shader so that point lands on the lattice
 * origin (page x = 0, page y = [PAPER_ORIGIN_Y]).
 */
object PaperTiles {
    class Tile(val shader: BitmapShader, val sx: Float, val sy: Float, val pad: Float)

    private val cache = HashMap<String, Tile>()

    fun get(t: Template, bg: PageBg, level: Float, zoom: Float): Tile? {
        if (t == Template.Blank || zoom <= 0f) return null
        val bucket = (ln(zoom.toDouble()) / ln(2.0) * 4).roundToInt()
        val lv = (level.coerceIn(0f, 1f) * 20).roundToInt() / 20f
        return cache.getOrPut("${t.name}/${bg.name}/$lv/$bucket") { build(t, bg, lv, 2.0.pow(bucket / 4.0).toFloat()) }
    }

    private fun build(t: Template, bg: PageBg, level: Float, z: Float): Tile {
        val rowUnits = PAPER_STEP * t.k * paperFactor(level)
        val colUnits = if (t.kind == Template.Kind.Ruled) PAPER_STEP else rowUnits // ruled lines repeat sideways at any width
        val w = (colUnits * z).roundToInt().coerceAtLeast(10)
        val h = (rowUnits * z).roundToInt().coerceAtLeast(10)
        val sx = w / colUnits; val sy = h / rowUnits   // exact px per world unit after rounding the tile to whole pixels
        val r = 3.5f * sx
        val pad = ceil(r + 1.5f)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bg.line; strokeWidth = maxOf(1.2f, 2f * sx) }
        when (t.kind) {
            Template.Kind.Dots -> c.drawCircle(pad, pad, r, p)
            Template.Kind.Grid -> { c.drawLine(0f, pad, w.toFloat(), pad, p); c.drawLine(pad, 0f, pad, h.toFloat(), p) }
            Template.Kind.Ruled -> c.drawLine(0f, pad, w.toFloat(), pad, p)
            Template.Kind.Blank -> Unit
        }
        return Tile(BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT), sx, sy, pad)
    }
}
