package dev.lakhberg.inkpad

import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput

/** Ink-library side of lasso and shape snapping: strokes <-> plain points. Needs the native Ink lib (device tests only). */
object StrokeOps {
    fun points(s: Stroke): List<P> {
        val inp = StrokeInput()
        return List(s.inputs.size) { s.inputs.populate(it, inp); P(inp.x, inp.y, inp.elapsedTimeMillis, if (inp.pressure < 0f) 1f else inp.pressure) }
    }

    /** Same stroke shifted by (dx, dy) world units; brush, pressure, tilt and timing are kept. */
    fun translate(s: Stroke, dx: Float, dy: Float): Stroke {
        val b = MutableStrokeInputBatch()
        val inp = StrokeInput()
        for (i in 0 until s.inputs.size) {
            s.inputs.populate(i, inp)
            b.add(inp.toolType, inp.x + dx, inp.y + dy, inp.elapsedTimeMillis, inp.strokeUnitLengthCm, inp.pressure, inp.tiltRadians, inp.orientationRadians)
        }
        return Stroke(s.brush, b)
    }

    /** Same stroke with x/y replaced by [pts] (same count); pressure, tilt and timing are kept. */
    fun withXY(s: Stroke, pts: List<P>): Stroke {
        val b = MutableStrokeInputBatch()
        val inp = StrokeInput()
        for (i in 0 until s.inputs.size) { s.inputs.populate(i, inp); b.add(inp.toolType, pts[i].x, pts[i].y, inp.elapsedTimeMillis, inp.strokeUnitLengthCm, inp.pressure, inp.tiltRadians, inp.orientationRadians) }
        return Stroke(s.brush, b)
    }

    /** Same stroke turned 90 degrees clockwise about (cx, cy). */
    fun rotate90(s: Stroke, cx: Float, cy: Float): Stroke = withXY(s, points(s).map { it.copy(x = cx - (it.y - cy), y = cy + (it.x - cx)) })

    /** A stroke with [s]'s brush that follows [pts] (used for snapped shapes). */
    fun fromPoints(s: Stroke, pts: List<P>): Stroke {
        val first = s.inputs.get(0)
        return build(s.brush, first.toolType, first.strokeUnitLengthCm, pts)
    }

    /** A new stylus stroke along [pts] (the shape tool, which has no hand-drawn source). */
    fun fromPoints(brush: Brush, pts: List<P>): Stroke = build(brush, InputToolType.STYLUS, StrokeInput.NO_STROKE_UNIT_LENGTH, pts)

    private fun build(brush: Brush, type: InputToolType, unit: Float, pts: List<P>): Stroke {
        val b = MutableStrokeInputBatch()
        for (p in pts) b.add(type, p.x, p.y, p.t, unit, p.pressure, StrokeInput.NO_TILT, StrokeInput.NO_ORIENTATION)
        return Stroke(brush, b)
    }
}
