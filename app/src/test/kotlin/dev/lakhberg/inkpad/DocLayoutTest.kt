package dev.lakhberg.inkpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocLayoutTest {
    private val l = DocLayout(listOf(1000f, 1000f, 500f), gap = 40f, top = 300f, bottom = 300f)

    @Test fun pagesAreStackedWithGaps() {
        assertEquals(300f, l.tops[0], 0.01f)
        assertEquals(1340f, l.tops[1], 0.01f)
        assertEquals(2380f, l.tops[2], 0.01f)
        assertEquals(2380f + 500f + 300f, l.height, 0.01f)
    }

    @Test fun pageAtBelongsToTheNearestPageIncludingGapsAndDesk() {
        assertEquals(0, l.pageAt(-50f))      // desk above the first page
        assertEquals(0, l.pageAt(300f))
        assertEquals(0, l.pageAt(1310f))     // first half of the gap
        assertEquals(1, l.pageAt(1330f))     // second half of the gap
        assertEquals(1, l.pageAt(1340f))
        assertEquals(2, l.pageAt(5000f))     // beyond the end
    }

    @Test fun visibleRangeCoversEverythingOnScreen() {
        assertEquals(0..0, l.visible(0f, 900f))
        assertEquals(0..1, l.visible(1000f, 1600f))
        assertEquals(0..2, l.visible(0f, 9000f))
        assertEquals(2..2, l.visible(9000f, 9500f)) // scrolled past the end still has a page
    }

    @Test fun emptyDocumentIsSafe() {
        val e = DocLayout(emptyList())
        assertTrue(e.visible(0f, 100f).isEmpty())
        assertEquals(0, e.pageAt(10f))
    }
}
