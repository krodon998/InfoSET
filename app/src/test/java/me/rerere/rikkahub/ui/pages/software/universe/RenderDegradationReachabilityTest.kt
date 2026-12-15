package me.rerere.rikkahub.ui.pages.software.universe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderDegradationReachabilityTest {
    @Test
    fun powerSaverAndSevereThermalKeepAllProjectedStarsReachable() {
        val projection = ProjectionBuffer(starCapacity = 801, galaxyCapacity = 1)
        repeat(801) { index ->
            projection.starX[index] = -1_000f
            projection.starY[index] = -1_000f
            projection.starRadius[index] = 2f
            projection.starVisible[index] = 0
        }
        projection.starX[800] = 240f
        projection.starY[800] = 360f
        projection.starRadius[800] = 3f
        projection.starVisible[800] = 1
        projection.galaxyX[0] = 240f
        projection.galaxyY[0] = 360f
        projection.galaxyHitRadius[0] = 48f
        projection.galaxyVisible[0] = 1

        val budget =
            RenderBudgetPolicy.forScene(
                totalAtomCount = 5_000,
                focused = false,
                lowGpu = true,
                thermalSevere = true,
                jankDegraded = true,
            )
        assertEquals(30, budget.frameCap)
        assertTrue(budget.useOverviewImpostors)

        val hitIndex = HitIndex()
        hitIndex.rebuild(
            width = 1080f,
            height = 1920f,
            cellSizePx = 144f,
            projection = projection,
        )

        assertEquals(800, hitIndex.hitStar(240f, 360f))
        assertEquals(0, hitIndex.hitGalaxy(240f, 360f))
    }
}
