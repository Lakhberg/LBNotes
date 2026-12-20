package dev.lakhberg.inkpad

const val PAGE_GAP = 40f   // world units of desk between two pages
const val DOC_TOP = 300f   // desk above the first page (the toolbar floats over it)
const val DOC_BOTTOM = 300f

/** Pages stacked top to bottom in one document coordinate space (all pages are as wide as the document). */
class DocLayout(heights: List<Float>, private val gap: Float = PAGE_GAP, top: Float = DOC_TOP, bottom: Float = DOC_BOTTOM) {
    val tops = FloatArray(heights.size)
    val heights = heights.toFloatArray()
    val height: Float

    init {
        var y = top
        heights.forEachIndexed { i, h -> tops[i] = y; y += h + gap }
        height = if (heights.isEmpty()) top + bottom else y - gap + bottom
    }

    val lastIndex get() = tops.lastIndex

    /** Page that owns document y: the gap below a page belongs to that page, anything above the first page to the first. */
    fun pageAt(y: Float): Int {
        if (tops.isEmpty()) return 0
        var lo = 0; var hi = tops.lastIndex // binary search: it is called several times per frame, with up to 1000 pages
        while (lo < hi) { val mid = (lo + hi + 1) ushr 1; if (y >= tops[mid] - gap / 2) lo = mid else hi = mid - 1 }
        return lo
    }

    /** Pages overlapping the document span [yTop, yBottom] (never empty while there are pages). */
    fun visible(yTop: Float, yBottom: Float): IntRange {
        if (tops.isEmpty()) return IntRange.EMPTY
        var first = pageAt(yTop); var last = pageAt(yBottom)
        if (first > last) { val t = first; first = last; last = t }
        return first..last
    }
}
