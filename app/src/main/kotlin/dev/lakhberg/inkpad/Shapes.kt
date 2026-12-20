package dev.lakhberg.inkpad

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class Snap(val label: String, val hint: String) {
    Off("Off", "Shape snap off"), Hold("Hold", "Shape snap: hold the pen still at the end of a stroke"), Always("Always", "Shape snap: every stroke that looks like a shape");
    fun next() = entries[(ordinal + 1) % entries.size] }

sealed interface Shape {
    data class Line(val a: P, val b: P) : Shape
    data class Ellipse(val cx: Float, val cy: Float, val rx: Float, val ry: Float) : Shape
    /** Closed polygon (triangle or rectangle corners). */
    data class Polygon(val v: List<P>) : Shape
}

/** Turns a hand-drawn stroke into a clean line / ellipse / triangle / rectangle, or null when it is none of them. */
object Shapes {
    // Handwriting on the Pad is roughly 60-100 px tall, so anything below this is writing (an O, a D, an underline), never a shape.
    private const val MIN_DIAG = 150f

    fun classify(pts: List<P>): Shape? {
        if (pts.size < 6) return null
        val minX = pts.minOf { it.x }; val maxX = pts.maxOf { it.x }
        val minY = pts.minOf { it.y }; val maxY = pts.maxOf { it.y }
        val w = maxX - minX; val h = maxY - minY
        val diag = hypot(w, h)
        if (diag < MIN_DIAG) return null
        val a = pts.first(); val b = pts.last()
        val chord = Geom.dist(a, b)
        val path = pts.zipWithNext { p, q -> Geom.dist(p, q) }.sum()

        // line: nearly straight and clearly open
        if (chord > 0.6f * diag && path / chord < 1.12f && pts.maxOf { perpendicular(it, a, b) } < 0.05f * chord) return Shape.Line(a, b)

        if (chord > 0.3f * diag) return null // open curve: leave it alone

        // ellipse: every point near the ellipse inscribed in the bounding box
        val cx = (minX + maxX) / 2; val cy = (minY + maxY) / 2
        if (w > 0.2f * diag && h > 0.2f * diag) {
            val devs = pts.map { abs(sqrt(sq((it.x - cx) / (w / 2)) + sq((it.y - cy) / (h / 2))) - 1f) }
            if (devs.average() < 0.09 && devs.max() < 0.3f) return Shape.Ellipse(cx, cy, w / 2, h / 2)
        }

        // polygon: simplify the closed outline and look at the corners
        val corners = rdp(pts + pts.first(), 0.07f * diag).dropLast(1)
        if (corners.size == 3 && sidesLongEnough(corners, 0.2f * diag)) return Shape.Polygon(corners)
        if (corners.size == 4 && sidesLongEnough(corners, 0.2f * diag) && corners.indices.all { rightAngle(corners, it) }) {
            val axisAligned = corners.indices.all { val p = corners[it]; val q = corners[(it + 1) % 4]; min(abs(p.x - q.x), abs(p.y - q.y)) < 0.12f * Geom.dist(p, q) }
            return if (axisAligned) Shape.Polygon(listOf(P(minX, minY), P(maxX, minY), P(maxX, maxY), P(minX, maxY))) else Shape.Polygon(corners)
        }
        return null
    }

    /** True when the pen rested (within [radius]) at the end of the stroke for at least [holdMs]. */
    fun heldAtEnd(pts: List<P>, holdMs: Long = 350L, radius: Float = 10f): Boolean {
        if (pts.size < 2) return false
        val last = pts.last()
        var i = pts.lastIndex
        while (i > 0 && Geom.dist(pts[i - 1], last) < radius) i--
        return last.t - pts[i].t >= holdMs
    }

    /** Points along the clean shape (about [spacing] apart), carrying [pressure] and plausible timestamps. */
    fun outline(shape: Shape, pressure: Float, spacing: Float = 6f): List<P> {
        val out = ArrayList<P>()
        var t = 0L
        fun add(x: Float, y: Float) { out += P(x, y, t, pressure); t += 4 }
        fun seg(a: P, b: P) {
            val n = max(1, (Geom.dist(a, b) / spacing).toInt())
            for (k in 0 until n) add(a.x + (b.x - a.x) * k / n, a.y + (b.y - a.y) * k / n)
        }
        when (shape) {
            is Shape.Line -> { seg(shape.a, shape.b); add(shape.b.x, shape.b.y) }
            is Shape.Polygon -> { shape.v.indices.forEach { seg(shape.v[it], shape.v[(it + 1) % shape.v.size]) }; add(shape.v[0].x, shape.v[0].y) }
            is Shape.Ellipse -> {
                val n = max(32, (PI * (shape.rx + shape.ry) / spacing).toInt())
                for (k in 0..n) { val a = (2 * PI * k / n).toFloat(); add(shape.cx + shape.rx * cos(a), shape.cy + shape.ry * sin(a)) }
            }
        }
        return out
    }

    private fun sq(v: Float) = v * v
    private fun perpendicular(p: P, a: P, b: P): Float {
        val d = Geom.dist(a, b)
        return if (d == 0f) Geom.dist(p, a) else abs((b.x - a.x) * (a.y - p.y) - (a.x - p.x) * (b.y - a.y)) / d
    }
    private fun sidesLongEnough(c: List<P>, min: Float) = c.indices.all { Geom.dist(c[it], c[(it + 1) % c.size]) >= min }
    private fun rightAngle(c: List<P>, i: Int): Boolean {
        val p = c[(i + c.size - 1) % c.size]; val q = c[i]; val r = c[(i + 1) % c.size]
        val a1 = atan2(p.y - q.y, p.x - q.x); val a2 = atan2(r.y - q.y, r.x - q.x)
        var d = abs(a1 - a2); if (d > PI) d = (2 * PI).toFloat() - d
        return abs(d - PI / 2) < 0.45 // within about 26 degrees of square
    }

    /** Ramer-Douglas-Peucker polyline simplification. */
    private fun rdp(pts: List<P>, eps: Float): List<P> {
        if (pts.size < 3) return pts
        var idx = 0; var dmax = 0f
        for (i in 1 until pts.lastIndex) { val d = perpendicular(pts[i], pts.first(), pts.last()); if (d > dmax) { dmax = d; idx = i } }
        return if (dmax > eps) rdp(pts.subList(0, idx + 1), eps).dropLast(1) + rdp(pts.subList(idx, pts.size), eps) else listOf(pts.first(), pts.last())
    }
}
