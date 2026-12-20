package dev.lakhberg.inkpad

import androidx.ink.brush.BrushBehavior
import androidx.ink.brush.BrushCoat
import androidx.ink.brush.BrushFamily
import androidx.ink.brush.BrushPaint
import androidx.ink.brush.BrushTip
import androidx.ink.brush.behavior.DampingNode
import androidx.ink.brush.behavior.EasingFunction
import androidx.ink.brush.behavior.OutOfRange
import androidx.ink.brush.behavior.ProgressDomain
import androidx.ink.brush.behavior.ResponseNode
import androidx.ink.brush.behavior.SourceNode
import androidx.ink.brush.behavior.TargetNode
import androidx.ink.geometry.ImmutableVec

/**
 * Pressure sensitivity: 5 levels (the Focus Pen Pro has 5 too). Each is a cubic-bezier response curve from pen
 * pressure (0..1, the Pad reports 16384 raw levels) to line width. Level 0 = soft (light touch already thick),
 * 2 = linear, 4 = firm (needs real pressure for thick lines).
 */
object PenCurves {
    const val LEVELS = 5
    const val DEFAULT = 2
    val NAMES = listOf("Softest", "Soft", "Normal", "Firm", "Firmest")

    // (x1, y1, x2, y2) of the bezier; the curve runs from (0,0) to (1,1).
    val CTRL = listOf(
        floatArrayOf(0.10f, 0.70f, 0.30f, 1.00f),
        floatArrayOf(0.15f, 0.45f, 0.35f, 1.00f),
        floatArrayOf(0.33f, 0.33f, 0.66f, 0.66f),
        floatArrayOf(0.65f, 0.00f, 0.85f, 0.55f),
        floatArrayOf(0.70f, 0.00f, 0.90f, 0.30f),
    )

    // Width multiplier at zero and full pressure (times the chosen pen size).
    private const val MIN_WIDTH = 0.3f
    private const val MAX_WIDTH = 1.6f

    val families: List<BrushFamily> = List(LEVELS) { family(it) }

    fun widthBehavior(level: Int): BrushBehavior {
        val c = CTRL[level]
        return BrushBehavior(
            TargetNode(
                TargetNode.Target.SIZE_MULTIPLIER, MIN_WIDTH, MAX_WIDTH,
                ResponseNode(
                    EasingFunction.CubicBezier(ImmutableVec(c[0], c[1]), ImmutableVec(c[2], c[3])),
                    // light damping removes pressure jitter without adding visible lag
                    DampingNode(
                        ProgressDomain.TIME_IN_SECONDS, 0.02f,
                        SourceNode(SourceNode.Source.NORMALIZED_PRESSURE, 0f, 1f, OutOfRange.CLAMP),
                    ),
                ),
            ),
        )
    }

    private fun family(level: Int) = BrushFamily(listOf(BrushCoat(BrushTip(behaviors = listOf(widthBehavior(level))), BrushPaint())))

    /** Level of a stroke's family; unknown families (old saves) count as [DEFAULT]. */
    fun levelOf(f: BrushFamily) = families.indexOfFirst { it === f || it == f }.takeIf { it >= 0 } ?: DEFAULT

    /** y of the curve at x, for the settings preview (same bezier as the brush). */
    fun curveY(level: Int, x: Float): Float {
        val c = CTRL[level]
        var lo = 0f; var hi = 1f
        repeat(24) { // solve bezier x(t) = x by bisection, then read y(t)
            val t = (lo + hi) / 2
            if (bez(t, c[0], c[2]) < x) lo = t else hi = t
        }
        return bez((lo + hi) / 2, c[1], c[3])
    }

    private fun bez(t: Float, p1: Float, p2: Float): Float {
        val u = 1 - t
        return 3 * u * u * t * p1 + 3 * u * t * t * p2 + t * t * t
    }
}
