package dev.lakhberg.inkpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class GeomShapesTest {
    private val square = listOf(P(0f, 0f), P(100f, 0f), P(100f, 100f), P(0f, 100f))

    @Test fun insideBasics() {
        assertTrue(Geom.inside(50f, 50f, square))
        assertFalse(Geom.inside(150f, 50f, square))
        assertFalse(Geom.inside(-1f, 50f, square))
    }

    @Test fun lassoSelectsStrokesMostlyInside() {
        val inStroke = (10..90 step 10).map { P(it.toFloat(), 50f) }
        val outStroke = (110..190 step 10).map { P(it.toFloat(), 50f) }
        val half = (50..130 step 10).map { P(it.toFloat(), 50f) } // x = 50..90 inside: 5 of 9 points
        assertEquals(listOf(0, 2), Geom.selected(listOf(inStroke, outStroke, half), square))
        val barely = (70..150 step 10).map { P(it.toFloat(), 50f) } // 3 of 9 inside: not selected
        assertEquals(listOf(0, 2), Geom.selected(listOf(inStroke, outStroke, half, barely), square))
        assertTrue("a lasso needs 3+ points", Geom.selected(listOf(inStroke), listOf(P(0f, 0f), P(1f, 1f))).isEmpty())
    }

    // hand-drawn imitations: sampled points with a little wobble
    private val rnd = Random(7)
    private fun wobble(v: Float, amount: Float = 2f) = v + (rnd.nextFloat() - 0.5f) * amount
    private fun along(a: P, b: P, n: Int) = (0 until n).map { P(wobble(a.x + (b.x - a.x) * it / n), wobble(a.y + (b.y - a.y) * it / n), it * 8L) }

    @Test fun straightLine() {
        val s = Shapes.classify(along(P(0f, 0f), P(400f, 30f), 40))
        assertTrue(s is Shape.Line)
    }

    @Test fun circleBecomesEllipse() {
        val pts = (0..60).map { val a = 2 * PI * it / 60; P(wobble(200f + 120f * cos(a).toFloat(), 4f), wobble(300f + 120f * sin(a).toFloat(), 4f), it * 8L) }
        val s = Shapes.classify(pts)
        assertTrue(s is Shape.Ellipse)
        assertEquals(120f, (s as Shape.Ellipse).rx, 10f)
    }

    @Test fun squareBecomesAxisAlignedPolygon() {
        val c = listOf(P(0f, 0f), P(200f, 0f), P(200f, 200f), P(0f, 200f), P(0f, 0f))
        val pts = c.zipWithNext().flatMap { (a, b) -> along(a, b, 15) } + P(3f, 4f)
        val s = Shapes.classify(pts)
        assertTrue("got $s", s is Shape.Polygon && s.v.size == 4)
    }

    @Test fun triangle() {
        val c = listOf(P(0f, 200f), P(100f, 0f), P(200f, 200f), P(0f, 200f))
        val s = Shapes.classify(c.zipWithNext().flatMap { (a, b) -> along(a, b, 15) } + P(2f, 198f))
        assertTrue("got $s", s is Shape.Polygon && s.v.size == 3)
    }

    @Test fun writingAndScribblesAreLeftAlone() {
        val tiny = along(P(0f, 0f), P(20f, 5f), 12)                       // a short stroke: handwriting
        assertNull(Shapes.classify(tiny))
        val wave = (0..60).map { P(it * 6f, wobble(40f * sin(it / 4.0).toFloat(), 1f), it * 8L) } // open curve
        assertNull(Shapes.classify(wave))
    }

    @Test fun outlineIsDenseAndClosedForClosedShapes() {
        val pts = Shapes.outline(Shape.Polygon(square), pressure = 0.5f)
        assertTrue(pts.size > 50)
        assertEquals(pts.first().x, pts.last().x, 0.01f)
        assertEquals(pts.first().y, pts.last().y, 0.01f)
        assertTrue(pts.all { it.pressure == 0.5f })
        assertNotNull(Shapes.classify(Shapes.outline(Shape.Ellipse(0f, 0f, 100f, 60f), 1f))) // our own output reads back as a shape
    }

    private fun back(s: Shape) = Shapes.recognise(Shapes.outline(s, 0.5f))
    private fun assertSameOutline(a: Shape, b: Shape?) {
        assertNotNull("not recognised: $a", b)
        assertEquals(a.javaClass, b!!.javaClass)
        val x = Shapes.outline(a, 1f); val y = Shapes.outline(b, 1f)
        assertTrue("$a != $b", x.all { p -> y.minOf { Geom.dist(p, it) } < 5f } && y.all { p -> x.minOf { Geom.dist(p, it) } < 5f })
    }

    @Test fun everyKindReadsBackFromItsOutline() {
        for (kind in ShapeKind.entries) for (equal in listOf(false, true)) {
            val s = Shapes.drawn(kind, P(100f, 200f), P(520f, 430f), equal, 0f)
            assertSameOutline(s, back(s))
            val moved = Shapes.moved(Shapes.rotated(s, 0.7f), 33f, -12f)
            assertSameOutline(moved, back(moved))
            val small = Shapes.drawn(kind, P(0f, 0f), P(40f, 30f), equal, 0f)
            assertSameOutline(small, back(small))
        }
    }

    @Test fun handwritingIsNotRecognised() {
        val wavy = (0..60).map { P(it * 6f, 40f * sin(it / 4.0).toFloat(), it * 8L, 0.5f) }
        assertNull(Shapes.recognise(wavy))
        val straightButPressed = (0..20).map { P(it * 6f, 0f, it * 8L, 0.2f + it * 0.02f) }
        assertNull(Shapes.recognise(straightButPressed))
    }

    private val deg15 = (PI / 12).toFloat()

    @Test fun angleSnapAndEqualSides() {
        val l = Shapes.drawn(ShapeKind.Line, P(0f, 0f), P(200f, 9f), false, deg15) as Shape.Line
        assertEquals(0f, l.b.y, 0.01f)
        val free = Shapes.drawn(ShapeKind.Line, P(0f, 0f), P(200f, 9f), false, 0f) as Shape.Line
        assertEquals(9f, free.b.y, 0.01f)
        val sq = Shapes.drawn(ShapeKind.Rect, P(0f, 0f), P(-200f, 90f), true, 0f) as Shape.Polygon
        assertEquals(Geom.dist(sq.v[0], sq.v[1]), Geom.dist(sq.v[1], sq.v[2]), 0.01f)
        assertEquals(-200f, sq.v[0].x, 0.01f)
    }

    @Test fun rectangleCornerDragKeepsOppositeCornerAndSquareness() {
        val r = Shapes.rotated(Shapes.drawn(ShapeKind.Rect, P(0f, 0f), P(300f, 200f), false, 0f), 0.4f) as Shape.Polygon
        val d = Shapes.dragHandle(r, 2, P(400f, 400f), false, 0f) as Shape.Polygon
        assertEquals(r.v[0].x, d.v[0].x, 0.01f); assertEquals(r.v[0].y, d.v[0].y, 0.01f)
        assertEquals(400f, d.v[2].x, 0.01f); assertEquals(400f, d.v[2].y, 0.01f)
        val dot = (d.v[1].x - d.v[0].x) * (d.v[3].x - d.v[0].x) + (d.v[1].y - d.v[0].y) * (d.v[3].y - d.v[0].y)
        assertEquals(0f, dot / (Geom.dist(d.v[0], d.v[1]) * Geom.dist(d.v[0], d.v[3])), 0.001f)
    }

    @Test fun rotateHandleSnaps() {
        val r = Shapes.drawn(ShapeKind.Rect, P(0f, 0f), P(200f, 100f), false, 0f)
        val c = Shapes.center(r)
        val d = Shapes.dragHandle(r, 4, P(c.x + 100f, c.y - 95f), false, deg15) as Shape.Polygon // about 46 degrees clockwise
        assertEquals(PI / 4, kotlin.math.atan2(d.v[1].y - d.v[0].y, d.v[1].x - d.v[0].x).toDouble(), 0.001)
    }

    @Test fun dragAfterHold() {
        val l = Shapes.adjustHeld(Shape.Line(P(0f, 0f), P(100f, 0f)), P(100f, 0f), P(0f, 300f), 0f) as Shape.Line
        assertEquals(300f, l.b.y, 0.01f)
        val e = Shapes.adjustHeld(Shape.Ellipse(0f, 0f, 100f, 50f), P(100f, 0f), P(200f, 0f), 0f) as Shape.Ellipse
        assertEquals(200f, e.rx, 0.01f); assertEquals(100f, e.ry, 0.01f); assertEquals(0f, e.rot, 0.001f)
    }
}
