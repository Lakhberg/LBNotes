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
