package me.rerere.rikkahub.ui.pages.software.visual

import org.junit.Assert.*
import org.junit.Test

class SectionLensTest {
    @Test fun touchPlaneIsFixedEvenAtCompactWidthsAndExtremeScroll() {
        for (width in listOf(280f, 320f, 390f, 760f)) for (p in -2..2) {
            val lens = SectionLens(width, 250f, p.toFloat(), -p.toFloat())
            for (x in listOf(width * .24f + 44, width * .72f - 6)) assertEquals(x, lens.x(x, 0f), 0f)
            assertEquals(178f, lens.y(178f, 0f), 0f)
        }
    }
    @Test fun distantWindowMovesMoreThanTheNearEdgeOfTheDeskAndStaysBehindIt() {
        val a = SectionLens(390f, 250f, -1f, -1f)
        val b = SectionLens(390f, 250f, 1f, 1f)
        fun delta(z: Float) = b.x(90f, z) - a.x(90f, z)
        assertTrue(delta(135f) > delta(45f) && delta(45f) > 0f)
        for (lens in listOf(a,b)) {
            assertTrue(lens.y(120f, 135f) < lens.y(178f, 45f))
            assertTrue(lens.y(178f, 45f) < lens.y(178f, 0f))
            assertTrue(lens.scale(-12f) > lens.scale(0f) && lens.scale(0f) > lens.scale(135f))
            assertTrue(lens.scale(Float.NEGATIVE_INFINITY).isFinite())
        }
    }
}
