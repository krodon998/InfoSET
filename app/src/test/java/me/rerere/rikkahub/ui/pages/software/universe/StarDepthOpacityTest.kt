package me.rerere.rikkahub.ui.pages.software.universe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StarDepthOpacityTest {
    @Test fun furtherStarsFadeButNeverDisappear() {
        assertEquals(1f, starDepthOpacity(0f), .001f)
        assertEquals(1f, starDepthOpacity(1f), .001f)
        assertTrue(starDepthOpacity(-.8f) < starDepthOpacity(-.3f))
        assertEquals(.61f, starDepthOpacity(-2f), .001f)
        assertTrue(starDepthOpacity(-.31f) < .74f)
        assertEquals(1f, dustOpacity(2), .001f)
        assertEquals(1f, starDepthOpacity(Float.NaN), .001f)
    }
    @Test fun depthFadeSurvivesStarBatchQuantization() {
        // Most overview discs are just 0.16–0.58 units wide in radius.
        for (alpha in listOf(.35f, .50f, .70f, .90f, 1f)) {
            assertTrue(starAlphaBucket(alpha * starDepthOpacity(-.25f)) < starAlphaBucket(alpha))
        }
        assertEquals(starAlphaBucket(.9f), starAlphaBucket(.9f * starDepthOpacity(.9f)))
    }

    @Test fun aCrowdedOverviewSpendsItsBudgetOnTheForegroundAndKeepsSelection() {
        val projection = ProjectionBuffer(starCapacity = 992)
        projection.starVisible.fill(1)
        projection.starVisible[991] = 0
        val budget = RenderBudgetPolicy.forScene(992, false, false, false, false)
        val visible = mutableListOf<Int>()
        projection.forEachNearestStar(budget.maxVisibleStars, selected = 3, carried = 990) { visible.add(it) }
        assertEquals(budget.maxVisibleStars, visible.size)
        assertEquals(visible.size, visible.distinct().size)
        assertTrue(3 in visible && 989 in visible)
        assertTrue(0 !in visible && 990 !in visible && 991 !in visible)
    }

    @Test fun rotatingTheCameraExchangesLightAndPriorityWithoutChangingIdentity() {
        val point = ProjectionScratch()
        fun depth(yaw: Float): Float {
            UniverseProjection.projectPoint(.31f, 0f, 0f, 480f, 800f, yaw, 0f, 1f, point)
            return point.depth
        }
        val far = depth(1.57f)
        val near = depth(-1.57f)
        assertTrue(starDepthOpacity(far) < starDepthOpacity(near))
        assertTrue(dustOpacity(dustDepthBand(far)) < dustOpacity(dustDepthBand(near)))
    }
}
