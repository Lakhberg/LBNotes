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
    Off("Off", "Shape snap off"), Hold("Hold", "Shape snap: hold the pen still at the end of a stroke, drag on to adjust"), Always("Always", "Shape snap: every stroke that looks like a shape");
    fun next() = entries[(ordinal + 1) % entries.size] }

sealed interface Shape {
    data class Line(val a: P, val b: P) : Shape
    /** Line from [a] with an arrowhead at [b]. */
    data class Arrow(val a: P, val b: P) : Shape
    /** [rot] turns the rx axis away from the x axis (radians). */
    data class Ellipse(val cx: Float, val cy: Float, val rx: Float, val ry: Float, val rot: Float = 0f) : Shape
    /** Closed polygon (triangle or rectangle corners). */
    data class Polygon(val v: List<P>) : Shape
}

/** What the shape tool draws. The ordinal is stored in prefs: only append. */
enum class ShapeKind(val label: String) { Line("Line"), Arrow("Arrow"), Rect("Rectangle"), Ellipse("Ellipse"), Triangle("Triangle") }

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
            is Shape.Arrow -> {
                val (h1, h2) = head(shape.a, shape.b)
                seg(shape.a, shape.b); seg(shape.b, h1); seg(h1, shape.b); seg(shape.b, h2); add(h2.x, h2.y)
            }
            is Shape.Ellipse -> {
                val n = max(32, (PI * (shape.rx + shape.ry) / spacing).toInt())
                val c = cos(shape.rot); val s = sin(shape.rot)
                for (k in 0..n) { val a = (2 * PI * k / n).toFloat(); val x = shape.rx * cos(a); val y = shape.ry * sin(a); add(shape.cx + x * c - y * s, shape.cy + x * s + y * c) }
            }
        }
        return out
    }

    // ---- editing: the shape tool and hold-to-shape. [step] is the angle snap in radians, 0 = free.

    /** The shape a drag from [from] to [to] makes; [equal] = square, circle, equilateral. */
    fun drawn(kind: ShapeKind, from: P, to: P, equal: Boolean, step: Float): Shape {
        if (kind == ShapeKind.Line) return Shape.Line(from, snapAngle(from, to, step))
        if (kind == ShapeKind.Arrow) return Shape.Arrow(from, snapAngle(from, to, step))
        val sx = if (to.x < from.x) -1f else 1f; val sy = if (to.y < from.y) -1f else 1f
        var w = max(4f, abs(to.x - from.x)); var h = max(4f, abs(to.y - from.y))
        val ratio = if (kind == ShapeKind.Triangle) sqrt(3f) / 2f else 1f
        if (equal) { w = max(w, h / ratio); h = w * ratio }
        val x0 = min(from.x, from.x + sx * w); val x1 = x0 + w; val y0 = min(from.y, from.y + sy * h); val y1 = y0 + h
        return when (kind) {
            ShapeKind.Ellipse -> Shape.Ellipse((x0 + x1) / 2, (y0 + y1) / 2, w / 2, h / 2)
            ShapeKind.Triangle -> Shape.Polygon(listOf(P((x0 + x1) / 2, y0), P(x1, y1), P(x0, y1)))
            else -> Shape.Polygon(listOf(P(x0, y0), P(x1, y0), P(x1, y1), P(x0, y1)))
        }
    }

    fun center(s: Shape): P = when (s) {
        is Shape.Line -> P((s.a.x + s.b.x) / 2, (s.a.y + s.b.y) / 2)
        is Shape.Arrow -> P((s.a.x + s.b.x) / 2, (s.a.y + s.b.y) / 2)
        is Shape.Ellipse -> P(s.cx, s.cy)
        is Shape.Polygon -> P(s.v.map { it.x }.average().toFloat(), s.v.map { it.y }.average().toFloat())
    }

    /** Drag points. For closed shapes the LAST one is the rotate handle. */
    fun handles(s: Shape, gap: Float = 70f): List<P> = when (s) {
        is Shape.Line -> listOf(s.a, s.b)
        is Shape.Arrow -> listOf(s.a, s.b)
        is Shape.Ellipse -> {
            val c = center(s)
            fun at(x: Float, y: Float) = turn(P(c.x + x, c.y + y), c, s.rot)
            listOf(at(s.rx, 0f), at(0f, s.ry), at(-s.rx, 0f), at(0f, -s.ry), at(0f, -s.ry - gap))
        }
        is Shape.Polygon -> {
            val c = center(s)
            val top = if (s.v.size == 3) s.v[0] else P((s.v[0].x + s.v[1].x) / 2, (s.v[0].y + s.v[1].y) / 2)
            val k = 1f + gap / max(1f, Geom.dist(c, top))
            s.v + P(c.x + (top.x - c.x) * k, c.y + (top.y - c.y) * k)
        }
    }

    /** [s] with handle [i] dragged to [p]. */
    fun dragHandle(s: Shape, i: Int, p: P, equal: Boolean, step: Float): Shape {
        if (s is Shape.Line) return if (i == 0) s.copy(a = snapAngle(s.b, p, step)) else s.copy(b = snapAngle(s.a, p, step))
        if (s is Shape.Arrow) return if (i == 0) s.copy(a = snapAngle(s.b, p, step)) else s.copy(b = snapAngle(s.a, p, step))
        val c = center(s); val hs = handles(s)
        if (i == hs.lastIndex) {
            val now = angle(c, hs[i]); var next = angle(c, p)
            if (step > 0f) next = Math.round(next / step) * step
            return rotated(s, next - now)
        }
        if (s is Shape.Ellipse) {
            val q = turn(p, c, -s.rot)
            val r = max(4f, if (i % 2 == 0) abs(q.x - c.x) else abs(q.y - c.y))
            return if (equal) s.copy(rx = r, ry = r) else if (i % 2 == 0) s.copy(rx = r) else s.copy(ry = r)
        }
        val v = (s as Shape.Polygon).v
        if (v.size != 4) return Shape.Polygon(v.mapIndexed { k, q -> if (k == i) p else q })
        // rectangle: the opposite corner stays put and the sides keep their direction
        val o = v[(i + 2) % 4]
        val len = max(0.001f, Geom.dist(v[0], v[1]))
        val ux = (v[1].x - v[0].x) / len; val uy = (v[1].y - v[0].y) / len
        var a = (p.x - o.x) * ux + (p.y - o.y) * uy
        var b = -(p.x - o.x) * uy + (p.y - o.y) * ux
        if (equal) { val m = max(abs(a), abs(b)); a = if (a < 0) -m else m; b = if (b < 0) -m else m }
        if (abs(a) < 4f) a = if (a < 0) -4f else 4f
        if (abs(b) < 4f) b = if (b < 0) -4f else 4f
        val cu = intArrayOf(0, 1, 1, 0); val cw = intArrayOf(0, 0, 1, 1) // corner k in (u, w) units
        val j = (i + 2) % 4
        return Shape.Polygon(List(4) { k ->
            val du = if (cu[k] != cu[j]) a else 0f; val dw = if (cw[k] != cw[j]) b else 0f
            P(o.x + du * ux - dw * uy, o.y + du * uy + dw * ux)
        })
    }

    fun moved(s: Shape, dx: Float, dy: Float): Shape = mapped(s) { P(it.x + dx, it.y + dy) }

    fun rotated(s: Shape, angle: Float): Shape {
        val c = center(s)
        return if (s is Shape.Ellipse) s.copy(rot = s.rot + angle) else mapped(s) { turn(it, c, angle) }
    }

    /** The pen keeps dragging after hold-to-shape, from [grab] to [p]: a line's end follows; a closed shape scales and turns about its centre. */
    fun adjustHeld(s: Shape, grab: P, p: P, step: Float): Shape {
        if (s is Shape.Line) return s.copy(b = snapAngle(s.a, p, step))
        if (s is Shape.Arrow) return s.copy(b = snapAngle(s.a, p, step))
        val c = center(s)
        val from = Geom.dist(c, grab)
        if (from < 1f) return s
        val k = max(0.1f, Geom.dist(c, p) / from)
        var turnBy = angle(c, p) - angle(c, grab)
        if (step > 0f) turnBy = Math.round(turnBy / step) * step
        val scaled = if (s is Shape.Ellipse) s.copy(rx = s.rx * k, ry = s.ry * k)
            else mapped(s) { P(c.x + (it.x - c.x) * k, c.y + (it.y - c.y) * k) }
        return rotated(scaled, turnBy)
    }

    /**
     * Reads a shape back from the points of a stroke made by [outline], so saved pages need no extra data.
     * Null for handwriting: it has varying pressure, and it does not fit this closely.
     */
    fun recognise(pts: List<P>): Shape? {
        if (pts.size < 3 || pts.maxOf { it.pressure } - pts.minOf { it.pressure } > 0.01f) return null
        val closed = pts.size > 16 && Geom.dist(pts.first(), pts.last()) < 3f
        if (!closed) {
            val c = rdp(pts, 1.5f).map { P(it.x, it.y) }
            if (c.size == 2 && Geom.dist(c[0], c[1]) >= 12f) return Shape.Line(c[0], c[1])
            if (c.size == 5 && Geom.dist(c[1], c[3]) < 3f) {
                val (h1, h2) = head(c[0], c[1])
                if (Geom.dist(c[2], h1) < 3f && Geom.dist(c[4], h2) < 3f) return Shape.Arrow(c[0], c[1])
            }
            return null
        }
        ellipseOf(pts)?.let { return it }
        val c = rdp(pts, 1.5f).dropLast(1).map { P(it.x, it.y) }
        return if (c.size == 3 || c.size == 4) Shape.Polygon(c) else null
    }

    /** First harmonic of points evenly spaced in the ellipse's parameter (as [outline] makes them). */
    private fun ellipseOf(pts: List<P>): Shape.Ellipse? {
        val n = pts.size - 1
        var cx = 0f; var cy = 0f
        for (k in 0 until n) { cx += pts[k].x; cy += pts[k].y }
        cx /= n; cy /= n
        var ax = 0f; var ay = 0f; var bx = 0f; var by = 0f
        for (k in 0 until n) {
            val t = (2 * PI * k / n).toFloat()
            ax += (pts[k].x - cx) * cos(t); ay += (pts[k].y - cy) * cos(t); bx += (pts[k].x - cx) * sin(t); by += (pts[k].y - cy) * sin(t)
        }
        ax *= 2f / n; ay *= 2f / n; bx *= 2f / n; by *= 2f / n
        val rx = hypot(ax, ay); val ry = hypot(bx, by)
        if (rx < 2f || ry < 2f || abs(ax * bx + ay * by) > 0.05f * rx * ry) return null
        for (k in 0 until n) {
            val t = (2 * PI * k / n).toFloat()
            if (hypot(pts[k].x - cx - ax * cos(t) - bx * sin(t), pts[k].y - cy - ay * cos(t) - by * sin(t)) > 2f) return null
        }
        return Shape.Ellipse(cx, cy, rx, ry, atan2(ay, ax))
    }

    private fun head(a: P, b: P): Pair<P, P> {
        val len = (Geom.dist(a, b) * 0.2f).coerceIn(18f, 60f)
        val back = angle(b, a)
        fun at(off: Float) = P(b.x + len * cos(back + off), b.y + len * sin(back + off))
        return at(0.5f) to at(-0.5f)
    }
    private fun angle(from: P, to: P) = atan2(to.y - from.y, to.x - from.x)
    private fun turn(p: P, c: P, a: Float) = P(c.x + (p.x - c.x) * cos(a) - (p.y - c.y) * sin(a), c.y + (p.x - c.x) * sin(a) + (p.y - c.y) * cos(a))
    /** [to] swung about [from] onto the nearest multiple of [step], same distance. */
    private fun snapAngle(from: P, to: P, step: Float): P {
        if (step <= 0f) return to
        val a = Math.round(angle(from, to) / step) * step; val d = Geom.dist(from, to)
        return P(from.x + d * cos(a), from.y + d * sin(a))
    }
    private fun mapped(s: Shape, f: (P) -> P): Shape = when (s) {
        is Shape.Line -> Shape.Line(f(s.a), f(s.b))
        is Shape.Arrow -> Shape.Arrow(f(s.a), f(s.b))
        is Shape.Polygon -> Shape.Polygon(s.v.map(f))
        is Shape.Ellipse -> f(P(s.cx, s.cy)).let { s.copy(cx = it.x, cy = it.y) }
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
