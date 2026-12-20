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

    @Test fun holdAtEndDetection() {
        val moving = (0..20).map { P(it * 20f, 0f, it * 10L) }
        val held = moving + (1..10).map { P(400f + it * 0.5f, 0f, 200L + it * 60L) } // rests for 600 ms
        assertFalse(Shapes.heldAtEnd(moving))
        assertTrue(Shapes.heldAtEnd(held))
    }

    @Test fun outlineIsDenseAndClosedForClosedShapes() {
        val pts = Shapes.outline(Shape.Polygon(square), pressure = 0.5f)
        assertTrue(pts.size > 50)
        assertEquals(pts.first().x, pts.last().x, 0.01f)
        assertEquals(pts.first().y, pts.last().y, 0.01f)
        assertTrue(pts.all { it.pressure == 0.5f })
        assertNotNull(Shapes.classify(Shapes.outline(Shape.Ellipse(0f, 0f, 100f, 60f), 1f))) // our own output reads back as a shape
    }
}
