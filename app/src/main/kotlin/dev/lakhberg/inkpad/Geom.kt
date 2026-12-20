package dev.lakhberg.inkpad

import kotlin.math.hypot

/** A stroke input point: world position, time since the stroke began (ms), pen pressure 0..1. */
data class P(val x: Float, val y: Float, val t: Long = 0L, val pressure: Float = 1f)

/** Plain geometry (no Ink or Compose types) so it can be unit-tested on the JVM. */
object Geom {
    /** Ray casting: is (x, y) inside the closed polygon [poly]? */
    fun inside(x: Float, y: Float, poly: List<P>): Boolean {
        var c = false
        var j = poly.lastIndex
        for (i in poly.indices) {
            val a = poly[i]; val b = poly[j]
            if ((a.y > y) != (b.y > y) && x < (b.x - a.x) * (y - a.y) / (b.y - a.y) + a.x) c = !c
            j = i
        }
        return c
    }

    /** The parts of the polyline [pts] inside the rectangle (0,0)-(w,h): runs of points, with new ends interpolated on the border. Strokes fully outside give none. */
    fun clipRect(pts: List<P>, w: Float, h: Float): List<List<P>> {
        fun inside(p: P) = p.x in 0f..w && p.y in 0f..h
        if (pts.all { inside(it) }) return listOf(pts)
        val out = ArrayList<List<P>>(); var cur = ArrayList<P>()
        fun edge(a: P, b: P): P { // point where the segment a->b crosses the border (a inside, b outside), by bisection
            var lo = 0f; var hi = 1f
            repeat(18) { val m = (lo + hi) / 2; val q = P(a.x + (b.x - a.x) * m, a.y + (b.y - a.y) * m); if (inside(q)) lo = m else hi = m }
            return P(a.x + (b.x - a.x) * lo, a.y + (b.y - a.y) * lo, (a.t + (b.t - a.t) * lo).toLong(), a.pressure + (b.pressure - a.pressure) * lo)
        }
        for (i in pts.indices) {
            val p = pts[i]
            if (inside(p)) { if (cur.isEmpty() && i > 0 && !inside(pts[i - 1])) cur.add(edge(p, pts[i - 1])); cur.add(p) }
            else { if (cur.isNotEmpty()) { cur.add(edge(pts[i - 1], p)); out.add(cur); cur = ArrayList() } }
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out.filter { it.size >= 2 }
    }

    /** 1-2-1 moving average of x and y, [passes] times; the two end points stay put, time and pressure are untouched. */
    fun smooth(pts: List<P>, passes: Int): List<P> {
        if (pts.size < 5 || passes <= 0) return pts
        var cur = pts
        repeat(passes) { cur = List(cur.size) { i -> if (i == 0 || i == cur.lastIndex) cur[i] else cur[i].copy(x = (cur[i - 1].x + 2 * cur[i].x + cur[i + 1].x) / 4f, y = (cur[i - 1].y + 2 * cur[i].y + cur[i + 1].y) / 4f) } }
        return cur
    }

    /** Indices of the strokes with at least [minFraction] of their points inside the lasso. */
    fun selected(strokes: List<List<P>>, lasso: List<P>, minFraction: Float = 0.5f): List<Int> {
        if (lasso.size < 3) return emptyList()
        return strokes.indices.filter { i ->
            val pts = strokes[i]
            pts.isNotEmpty() && pts.count { inside(it.x, it.y, lasso) }.toFloat() / pts.size >= minFraction
        }
    }

    /**
     * Erases the part of the polyline [pts] that lies inside the circle (cx, cy, r). Returns null when the circle misses it,
     * else the remaining pieces (>= 2 points each). New ends sit exactly on the circle: x, y, time and pressure are interpolated.
     */
    fun cut(pts: List<P>, cx: Float, cy: Float, r: Float): List<List<P>>? {
        if (pts.isEmpty()) return null
        if (pts.size == 1) return if (hypot(pts[0].x - cx, pts[0].y - cy) <= r) emptyList() else null
        val out = ArrayList<List<P>>()
        var cur: MutableList<P>? = if (hypot(pts[0].x - cx, pts[0].y - cy) <= r) null else mutableListOf(pts[0])
        var hit = cur == null
        for (k in 1 until pts.size) {
            val a = pts[k - 1]; val b = pts[k]
            val dx = b.x - a.x; val dy = b.y - a.y; val fx = a.x - cx; val fy = a.y - cy
            val qa = dx * dx + dy * dy; val qb = 2 * (fx * dx + fy * dy); val qc = fx * fx + fy * fy - r * r
            val disc = qb * qb - 4 * qa * qc
            var s = 0f; var e = 0f; var any = false
            if (qa > 1e-9f && disc > 0f) {
                val root = kotlin.math.sqrt(disc)
                s = maxOf((-qb - root) / (2 * qa), 0f); e = minOf((-qb + root) / (2 * qa), 1f); any = s < e
            }
            if (!any) { cur?.add(b); continue }
            hit = true
            if (s > 0f) { cur?.add(lerp(a, b, s)); cur?.let { if (it.size >= 2) out += it }; cur = null }
            if (e < 1f) cur = mutableListOf(lerp(a, b, e), b) else cur = null
        }
        cur?.let { if (it.size >= 2) out += it }
        return if (hit) out else null
    }

    private fun lerp(a: P, b: P, t: Float) = P(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.t + ((b.t - a.t) * t).toLong(), a.pressure + (b.pressure - a.pressure) * t)

    fun dist(a: P, b: P) = hypot(a.x - b.x, a.y - b.y)
}
