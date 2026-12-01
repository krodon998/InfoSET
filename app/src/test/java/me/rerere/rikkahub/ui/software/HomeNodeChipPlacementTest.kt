package me.rerere.rikkahub.ui.software

import me.rerere.rikkahub.ui.pages.software.visual.HomeHeroSpec
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeNodeChipPlacementTest {
    @Test
    fun zeroWidthOrFullWidthChipUsesTheLeftEdge() {
        assertEquals(0, HomeHeroSpec.nodeChipLeft(20f, 0, 0, 10.5f))
        assertEquals(0, HomeHeroSpec.nodeChipLeft(-30f, 80, 80, 10.5f))
    }

    @Test
    fun bothMarginsShareTheRemainingSpaceOnNarrowFrames() {
        assertEquals(4, HomeHeroSpec.nodeChipLeft(-10f, 88, 80, 10.5f))
        assertEquals(4, HomeHeroSpec.nodeChipLeft(100f, 88, 80, 10.5f))
    }

    @Test
    fun regularLayoutKeepsItsMarginsAndRequestedPosition() {
        assertEquals(11, HomeHeroSpec.nodeChipLeft(-10f, 400, 80, 10.5f))
        assertEquals(130, HomeHeroSpec.nodeChipLeft(130f, 400, 80, 10.5f))
        assertEquals(310, HomeHeroSpec.nodeChipLeft(400f, 400, 80, 10.5f))
    }
}
