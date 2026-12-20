package dev.lakhberg.inkpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeomCutTest {
    private val line = listOf(P(0f, 0f, 0, 0f), P(100f, 0f, 100, 1f))

    @Test fun middleSplitsInTwoWithInterpolatedEnds() {
        val r = Geom.cut(line, 50f, 0f, 10f)!!
        assertEquals(2, r.size)
        assertEquals(40f, r[0].last().x, 1e-3f); assertEquals(60f, r[1].first().x, 1e-3f)
        assertEquals(0.6f, r[1].first().pressure, 1e-3f); assertEquals(60L, r[1].first().t)
    }
    @Test fun endInsideKeepsShorterPiece() {
        val r = Geom.cut(line, 95f, 0f, 10f)!!
        assertEquals(1, r.size); assertEquals(85f, r[0].last().x, 1e-3f)
    }
    @Test fun allInsideRemoves() = assertTrue(Geom.cut(line, 50f, 0f, 200f)!!.isEmpty())
    @Test fun missReturnsNull() { assertNull(Geom.cut(line, 50f, 30f, 10f)); assertNull(Geom.cut(line, 50f, 10f, 10f)) }
    @Test fun dotInsideRemoved() { assertTrue(Geom.cut(listOf(P(5f, 5f)), 5f, 5f, 3f)!!.isEmpty()); assertNull(Geom.cut(listOf(P(50f, 5f)), 5f, 5f, 3f)) }
}

class GeomSmoothTest {
    @org.junit.Test fun endsStayAndJitterShrinks() {
        val pts = List(9) { P(it * 10f, if (it % 2 == 0) 0f else 6f, it * 8L, 0.5f) }
        val s = Geom.smooth(pts, 3)
        org.junit.Assert.assertEquals(pts.first(), s.first()); org.junit.Assert.assertEquals(pts.last(), s.last())
        org.junit.Assert.assertEquals(pts.size, s.size)
        org.junit.Assert.assertTrue(s[4].y > 2f && s[4].y < 4f) // 0/6 zigzag pulled toward 3
        org.junit.Assert.assertEquals(pts[4].pressure, s[4].pressure, 0f)
    }
    @org.junit.Test fun shortOrZeroPassesUntouched() {
        val pts = List(4) { P(it.toFloat(), it.toFloat()) }
        org.junit.Assert.assertSame(pts, Geom.smooth(pts, 5)); org.junit.Assert.assertSame(pts, Geom.smooth(List(9) { P(it.toFloat(), 0f) }.also { }, 0).let { pts })
    }
}

class GeomClipTest {
    @org.junit.Test fun insideUntouched() { val p = listOf(P(1f, 1f), P(5f, 5f)); org.junit.Assert.assertSame(p, Geom.clipRect(p, 10f, 10f)[0]) }
    @org.junit.Test fun runningOffTheEdgeIsCutOnTheBorder() {
        val r = Geom.clipRect(listOf(P(5f, 5f, 0, 0f), P(15f, 5f, 100, 1f)), 10f, 10f)
        org.junit.Assert.assertEquals(1, r.size); org.junit.Assert.assertEquals(10f, r[0].last().x, 0.01f); org.junit.Assert.assertEquals(0.5f, r[0].last().pressure, 0.01f)
    }
    @org.junit.Test fun outsideGivesNothingAndReentryGivesTwo() {
        org.junit.Assert.assertTrue(Geom.clipRect(listOf(P(20f, 20f), P(30f, 30f)), 10f, 10f).isEmpty())
        org.junit.Assert.assertEquals(2, Geom.clipRect(listOf(P(1f, 5f), P(5f, 5f), P(15f, 5f), P(15f, 8f), P(5f, 8f), P(1f, 8f)), 10f, 10f).size)
    }
}

class ScribbleTest {
    private fun line(x0: Float, y0: Float, x1: Float, y1: Float, n: Int = 40) = (0..n).map { P(x0 + (x1 - x0) * it / n, y0 + (y1 - y0) * it / n) }
    private fun word(x0: Float = 0f, y: Float = 100f) = (0..40).map { P(x0 + it * 5f, y + 12f * kotlin.math.sin(it * 0.6f)) } // cursive-like, 200 px wide
    /** [passes] horizontal passes over x0..x1, stepping down 6 px each. */
    private fun scribble(x0: Float, x1: Float, y: Float, passes: Int) = (0 until passes).flatMap { k ->
        val a = if (k % 2 == 0) x0 else x1; val c = x0 + x1 - a; (0..10).map { P(a + (c - a) * it / 10f, y + k * 6f) } }

    @org.junit.Test fun fourPassesOverAWordErasesIt() = org.junit.Assert.assertEquals(listOf(0), Scribble.victims(scribble(-10f, 210f, 92f, 4), listOf(word())))
    @org.junit.Test fun twoPassesIsNotAScribble() = org.junit.Assert.assertTrue(Scribble.victims(scribble(-10f, 210f, 92f, 2), listOf(word())).isEmpty())
    @org.junit.Test fun scribbleOnBlankPaperErasesNothing() = org.junit.Assert.assertTrue(Scribble.victims(scribble(-10f, 210f, 92f, 4), listOf(line(0f, 900f, 200f, 900f))).isEmpty())
    @org.junit.Test fun aLongLineIsNotEatenByAScribbleOverItsStart() = org.junit.Assert.assertTrue(Scribble.victims(scribble(-10f, 210f, 92f, 4), listOf(line(0f, 100f, 2000f, 100f))).isEmpty())
    @org.junit.Test fun neighbouringWordIsKept() = org.junit.Assert.assertEquals(listOf(0), Scribble.victims(scribble(-10f, 210f, 92f, 4), listOf(word(), word(300f))))
    @org.junit.Test fun cursiveWritingIsNotAScribble() {
        val text = (0..120).map { P(it * 4f, 100f + 20f * kotlin.math.sin(it * 0.8f)) }
        org.junit.Assert.assertTrue(Scribble.victims(text, listOf(text)).isEmpty())
    }
}
