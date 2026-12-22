package dev.lakhberg.inkpad

import androidx.compose.ui.graphics.Color
import androidx.ink.brush.Brush
import androidx.ink.brush.BrushBehavior
import androidx.ink.brush.BrushCoat
import androidx.ink.brush.BrushFamily
import androidx.ink.brush.BrushPaint
import androidx.ink.brush.BrushTip
import androidx.ink.brush.SelfOverlap
import androidx.ink.brush.StockBrushes
import androidx.ink.brush.behavior.ConstantNode
import androidx.ink.brush.behavior.DampingNode
import androidx.ink.brush.behavior.EasingFunction
import androidx.ink.brush.behavior.OutOfRange
import androidx.ink.brush.behavior.ProgressDomain
import androidx.ink.brush.behavior.ResponseNode
import androidx.ink.brush.behavior.SourceNode
import androidx.ink.brush.behavior.TargetNode
import androidx.ink.brush.compose.createWithComposeColor
import androidx.ink.geometry.ImmutableVec

/** What the pen writes with. The ordinal is stored in page files: only ever append new tools. */
enum class Tool(val label: String) {
    Pen("Pen"), Highlighter("Highlighter"), Marker("Marker"),
    Ball("Ball pen"), Fountain("Fountain pen"); // Ball and Fountain are pen types: they share the Pen's colours and sizes

    /** The tool whose colours and sizes this one uses. */
    val base: Tool get() = if (this == Ball || this == Fountain) Pen else this
}

/** How a pen line is drawn. The ordinal is stored in page files (high nibble of the tool byte): append only. */
enum class LineStyle(val label: String) { Solid("Normal"), Dashed("Dashed"), DashDot("Dash-dot") }

object Pens {
    // Round-ended, constant width, no pressure behaviour; DISCARD keeps the opacity uniform where a stroke crosses itself.
    private val highlighter: BrushFamily = BrushFamily(listOf(BrushCoat(BrushTip(cornerRounding = 1f), BrushPaint(selfOverlap = SelfOverlap.DISCARD))))
    private val marker: BrushFamily = StockBrushes.marker()
    const val HIGHLIGHTER_ALPHA = 0.4f

    // Dashes and dots are particles stamped along the line: dashes are stretched tips turned to follow the direction of travel.
    // shortcut: gap/length factors are guesses tuned by eye on the Pad; adjust after pen testing.
    private val follow = BrushBehavior(TargetNode(TargetNode.Target.ROTATION_OFFSET_IN_RADIANS, 0f, 6.2831855f,
        SourceNode(SourceNode.Source.DIRECTION_IN_RADIANS, 0f, 6.2831855f, OutOfRange.REPEAT)))
    private fun dashes(period: Float, len: Float, b: List<BrushBehavior>) = BrushCoat(BrushTip(scaleX = len, cornerRounding = 1f, particleGapDistanceScale = period, behaviors = b + follow), BrushPaint())
    // the dots are a second layer with the same spacing, pushed forward by half a period so they land between the dashes
    private fun dots(period: Float, b: List<BrushBehavior>) = BrushCoat(BrushTip(particleGapDistanceScale = period, behaviors = b +
        BrushBehavior(TargetNode(TargetNode.Target.POSITION_OFFSET_FORWARD_IN_MULTIPLES_OF_BRUSH_SIZE, 0f, period / 2f, ConstantNode(1f)))), BrushPaint())
    private fun fam(style: LineStyle, b: List<BrushBehavior>) = BrushFamily(when (style) {
        LineStyle.Solid -> listOf(BrushCoat(BrushTip(behaviors = b), BrushPaint()))
        LineStyle.Dashed -> listOf(dashes(3.6f, 2.2f, b))
        LineStyle.DashDot -> listOf(dashes(6f, 2.4f, b), dots(6f, b))
    })

    // Pen: pressure sensitivity in 5 levels (PenCurves). Ball: nearly constant width. Fountain: strong pressure response plus speed thinning.
    private fun ballBehaviors() = listOf(BrushBehavior(TargetNode(TargetNode.Target.SIZE_MULTIPLIER, 0.85f, 1.15f, SourceNode(SourceNode.Source.NORMALIZED_PRESSURE, 0f, 1f, OutOfRange.CLAMP))))
    private fun fountainBehaviors(lv: Int): List<BrushBehavior> {
        val c = PenCurves.CTRL[lv]
        val pressure = BrushBehavior(TargetNode(TargetNode.Target.SIZE_MULTIPLIER, 0.2f, 2.0f,
            ResponseNode(EasingFunction.CubicBezier(ImmutableVec(c[0], c[1]), ImmutableVec(c[2], c[3])),
                DampingNode(ProgressDomain.TIME_IN_SECONDS, 0.03f, SourceNode(SourceNode.Source.NORMALIZED_PRESSURE, 0f, 1f, OutOfRange.CLAMP)))))
        val speed = BrushBehavior(TargetNode(TargetNode.Target.SIZE_MULTIPLIER, 1f, 0.55f,
            DampingNode(ProgressDomain.TIME_IN_SECONDS, 0.06f, SourceNode(SourceNode.Source.SPEED_IN_CENTIMETERS_PER_SECOND, 0f, 25f, OutOfRange.CLAMP))))
        return listOf(pressure, speed)
    }

    private class Entry(val f: BrushFamily, val tool: Tool, val level: Int, val style: LineStyle)
    private val catalog: List<Entry> = buildList {
        add(Entry(highlighter, Tool.Highlighter, PenCurves.DEFAULT, LineStyle.Solid)); add(Entry(marker, Tool.Marker, PenCurves.DEFAULT, LineStyle.Solid))
        for (st in LineStyle.entries) {
            for (lv in 0 until PenCurves.LEVELS) { add(Entry(fam(st, listOf(PenCurves.widthBehavior(lv))), Tool.Pen, lv, st)); add(Entry(fam(st, fountainBehaviors(lv)), Tool.Fountain, lv, st)) }
            add(Entry(fam(st, ballBehaviors()), Tool.Ball, PenCurves.DEFAULT, st))
        }
    }

    fun family(tool: Tool, level: Int, style: LineStyle = LineStyle.Solid): BrushFamily {
        if (tool == Tool.Highlighter) return highlighter
        if (tool == Tool.Marker) return marker
        val lv = if (tool == Tool.Ball) PenCurves.DEFAULT else level.coerceIn(0, PenCurves.LEVELS - 1)
        return catalog.first { it.tool == tool && it.level == lv && it.style == style }.f
    }

    private fun entryOf(f: BrushFamily) = catalog.firstOrNull { it.f === f } ?: catalog.firstOrNull { it.f == f }
    fun toolOf(f: BrushFamily) = entryOf(f)?.tool ?: Tool.Pen
    fun styleOf(f: BrushFamily) = entryOf(f)?.style ?: LineStyle.Solid
    /** Pressure level of a pen or fountain stroke; unknown families (old saves) count as the default. */
    fun levelOf(f: BrushFamily) = entryOf(f)?.level ?: PenCurves.DEFAULT

    fun brush(tool: Tool, color: Color, size: Float, level: Int, style: LineStyle = LineStyle.Solid, hlAlpha: Float = HIGHLIGHTER_ALPHA): Brush {
        val hi = tool == Tool.Highlighter
        return Brush.createWithComposeColor(
            family(tool, level, style), color.copy(alpha = if (hi) hlAlpha else 1f), size, 0.1f)
    }
}
