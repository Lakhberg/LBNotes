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

/**
 * "Scribble to erase" detection, pure so it is unit-tested. Shape: 3+ sharp reversals along the dominant axis, each at least 30% of
 * the scribble's extent (jitter, hooks and rounded cursive loops do not count). Target: a stroke is erased when the scribble's box
 * covers 60% of its width and 40% of its height (Microsoft Ink guidance) and the scribble touches it. Sources: cnote PR 39, CoDe Magazine "Ink Recognition".
 */
object Scribble {
    private class Box(val x0: Float, val y0: Float, val x1: Float, val y1: Float)
    private fun box(p: List<P>) = Box(p.minOf { it.x }, p.minOf { it.y }, p.maxOf { it.x }, p.maxOf { it.y })
    private fun touches(st: List<P>, sc: List<P>, pad: Float): Boolean {
        for (i in 0 until sc.size - 1) { val a = sc[i]; val b = sc[i + 1]
            for (q in st) {
                val dx = b.x - a.x; val dy = b.y - a.y; val l2 = dx * dx + dy * dy
                val t = if (l2 == 0f) 0f else (((q.x - a.x) * dx + (q.y - a.y) * dy) / l2).coerceIn(0f, 1f)
                if (hypot(q.x - (a.x + t * dx), q.y - (a.y + t * dy)) <= pad) return true
            } }
        return false
    }
    private fun reversals(sc: List<P>, b: Box): Int {
        val horizontal = b.x1 - b.x0 >= b.y1 - b.y0
        val v = sc.map { if (horizontal) it.x else it.y }
        val extent = v.max() - v.min()
        if (extent < 40f) return 0
        val min = 0.3f * extent
        var n = 0; var dir = 0; var ext = v[0]
        for (x in v) {
            if (dir >= 0 && x > ext) { ext = x; if (dir == 0) dir = 1 }
            else if (dir == 1 && ext - x >= min) { n++; dir = -1; ext = x }
            else if (dir == -1 && x < ext) ext = x
            else if (dir == -1 && x - ext >= min) { n++; dir = 1; ext = x }
            else if (dir == 1 && x > ext) ext = x
        }
        return n
    }
    /** Indexes of [others] the scribble [sc] erases; empty when [sc] is not a scribble or touches no ink. */
    fun victims(sc: List<P>, others: List<List<P>>): List<Int> {
        if (sc.size < 12 || others.isEmpty()) return emptyList()
        val b = box(sc)
        if (hypot(b.x1 - b.x0, b.y1 - b.y0) > 1000f || reversals(sc, b) < 3) return emptyList()
        return others.indices.filter { i ->
            val o = box(others[i])
            val w = maxOf(o.x1 - o.x0, 24f); val h = maxOf(o.y1 - o.y0, 24f) // thin strokes (a dash, an underline) still have some height
            val ix = minOf(o.x0 + w, b.x1) - maxOf(o.x0, b.x0); val iy = minOf(o.y0 + h, b.y1) - maxOf(o.y0, b.y0)
            ix >= 0.6f * w && iy >= 0.4f * h && touches(others[i], sc, 18f)
        }
    }
}
