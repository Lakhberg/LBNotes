package dev.lakhberg.inkpad

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/** Paper types. Drawn behind the strokes, never saved into them (so switching paper never touches the writing). */
/** Grid spacing in world units, and where the pattern's lattice starts vertically (page-local). */
const val PAPER_STEP = 64f
const val PAPER_ORIGIN_Y = 240f

/** Paper density slider 0..1 (0.5 = standard) -> spacing factor: right = more lines / dots / smaller boxes (0.5x .. 2x apart). */
fun paperFactor(level: Float) = Math.pow(2.0, -(level.coerceIn(0f, 1f) - 0.5) * 2.0).toFloat()

/** Page colour. Stored by name in meta.json (append only). [line] is the ruling/grid/dot colour that suits it. */
enum class PageBg(val label: String, val argb: Int, val line: Int) {
    Cream("Cream", 0xFFF6F3EA.toInt(), 0xFFCFC9B8.toInt()),
    White("White", 0xFFFFFFFF.toInt(), 0xFFD5D8DD.toInt()),
    Black("Black", 0xFF000000.toInt(), 0xFF3A3C42.toInt());

}

/** Pattern [kind] with line/grid spacing [k] x PAPER_STEP. Names are stored in meta.json and prefs: append only. */
enum class Template(val label: String, val kind: Kind = Kind.Blank, val k: Float = 1f) {
    Blank("Blank"), Ruled("Ruled", Kind.Ruled, 1.5f), Grid("Grid", Kind.Grid), Dots("Dots", Kind.Dots);

    enum class Kind { Blank, Ruled, Grid, Dots }

    fun next() = entries[(ordinal + 1) % entries.size]

    // shortcut: fixed spacing in world pixels (about 6 mm on the Pad 8); make it a setting when asked.
    /** Draws the pattern for the visible world rectangle; [px] is one screen pixel in world units. */
    fun draw(scope: DrawScope, l: Float, t: Float, r: Float, b: Float, px: Float, lineArgb: Int = PageBg.Cream.line, level: Float = 0.5f) = with(scope) {
        val line = Color(lineArgb)
        fun first(from: Float, origin: Float, step: Float) = origin + kotlin.math.floor((from - origin) / step) * step
        val st = STEP * k * paperFactor(level)
        when (kind) {
            Kind.Blank -> Unit
            Kind.Ruled -> { var y = first(t, 240f, st); while (y <= b) { drawLine(line, Offset(l, y), Offset(r, y), 2f * px); y += st } }
            Kind.Grid -> {
                var y = first(t, 240f, st); while (y <= b) { drawLine(line, Offset(l, y), Offset(r, y), 2f * px); y += st }
                var x = first(l, 0f, st); while (x <= r) { drawLine(line, Offset(x, t), Offset(x, b), 2f * px); x += st }
            }
            Kind.Dots -> { var y = first(t, 240f, st); while (y <= b) { var x = first(l, 0f, st); while (x <= r) { drawCircle(line, 3.5f * px, Offset(x, y)); x += st }; y += st } }
        }
    }

    private companion object { const val STEP = PAPER_STEP }
}
