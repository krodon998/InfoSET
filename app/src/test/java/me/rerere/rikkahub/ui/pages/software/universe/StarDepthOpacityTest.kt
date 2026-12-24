package me.rerere.rikkahub.ui.pages.software.universe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StarDepthOpacityTest {
    @Test fun furtherStarsFadeButNeverDisappear() {
        assertEquals(1f, starDepthOpacity(0f), .001f)
        assertEquals(1f, starDepthOpacity(1f), .001f)
        assertTrue(starDepthOpacity(-.8f) < starDepthOpacity(-.3f))
        assertEquals(.7f, starDepthOpacity(-2f), .001f)
        assertEquals(1f, starDepthOpacity(Float.NaN), .001f)
    }
    @Test fun depthFadeSurvivesStarBatchQuantization() {
        for (alpha in listOf(.50f, .70f, .90f, 1f)) {
            assertTrue(starAlphaBucket(alpha * starDepthOpacity(-.9f)) < starAlphaBucket(alpha))
        }
        assertEquals(starAlphaBucket(.9f), starAlphaBucket(.9f * starDepthOpacity(.9f)))
    }
}
