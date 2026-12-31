package me.rerere.rikkahub.ui.pages.software.universe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderBudgetTest {
    @Test
    fun baseTiersMatchP7Budgets() {
        val hundred = RenderBudgetPolicy.forScene(
            100,
            focused = false,
            lowGpu = false,
            thermalSevere = false,
            jankDegraded = false
        )
        val thousand = RenderBudgetPolicy.forScene(
            1_000,
            focused = false,
            lowGpu = false,
            thermalSevere = false,
            jankDegraded = false
        )
        val fiveThousand = RenderBudgetPolicy.forScene(
            5_000,
            focused = false,
            lowGpu = false,
            thermalSevere = false,
            jankDegraded = false
        )

        assertEquals(Int.MAX_VALUE, hundred.maxVisibleStars)
        assertEquals(60, hundred.maxHalos)
        assertEquals(1_500, hundred.maxDust)
        assertEquals(600, thousand.maxVisibleStars)
        assertEquals(120, thousand.maxHalos)
        assertEquals(800, fiveThousand.maxVisibleStars)
        assertEquals(160, fiveThousand.maxHalos)
        assertEquals(3_000, fiveThousand.maxDust)
        assertTrue(fiveThousand.eventAnimationAllowed)
        assertEquals(1, fiveThousand.maxAnimatedPhenomena)
        assertEquals(2, fiveThousand.nebulaDetail)
        assertEquals(2, fiveThousand.particleTrailDetail)
    }

    @Test
    fun degradationOnlyReducesDrawingBudgets() {
        val degraded =
            RenderBudgetPolicy.forScene(
                totalAtomCount = 5_000,
                focused = true,
                lowGpu = true,
                thermalSevere = true,
                jankDegraded = true,
            )

        assertEquals(750, degraded.maxVisibleStars)
        assertEquals(48, degraded.maxHalos)
        assertEquals(1_800, degraded.maxDust)
        assertEquals(120, degraded.maxLines)
        assertEquals(30, degraded.frameCap)
        assertTrue(degraded.simplifiedForJank)
        assertFalse(degraded.useOverviewImpostors)
        assertFalse(degraded.eventAnimationAllowed)
        assertEquals(0, degraded.maxAnimatedPhenomena)
        assertEquals(0, degraded.nebulaDetail)
        assertEquals(0, degraded.particleTrailDetail)
    }

    @Test
    fun jankReducesPhenomenaDetailWithoutRemovingReachability() {
        val budget =
            RenderBudgetPolicy.forScene(
                totalAtomCount = 1_000,
                focused = false,
                lowGpu = false,
                thermalSevere = false,
                jankDegraded = true,
            )

        assertTrue(budget.eventAnimationAllowed)
        assertEquals(1, budget.maxAnimatedPhenomena)
        assertEquals(1, budget.nebulaDetail)
        assertEquals(1, budget.particleTrailDetail)
    }

    @Test
    fun jankControllerDegradesAndRecovers() {
        val controller = JankBudgetController()
        repeat(120) { controller.recordFrame(it < 31) }
        assertTrue(controller.degraded)
        repeat(120) { controller.recordFrame(false) }
        assertFalse(controller.degraded)
        controller.reset()
        assertFalse(controller.degraded)
    }
}
