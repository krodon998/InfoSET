package me.rerere.rikkahub.ui.software

import androidx.compose.ui.geometry.Rect
import me.rerere.rikkahub.ui.pages.software.visual.HomeOrbit
import me.rerere.rikkahub.ui.pages.software.visual.orbitLabelBounds
import org.junit.Assert.assertTrue
import me.rerere.rikkahub.ui.pages.software.visual.HomeHeroSpec
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeNodeChipPlacementTest {
    @Test
    fun homeCaptionsHaveSeparateTouchTargetsOnNarrowPhones() {
        for (width in listOf(300, 320, 360, 393, 430)) {
            val field = Rect(5f, 96f, width.toFloat(), 96f + width)
            val labels = HomeOrbit.entries.map { orbit ->
                val textWidth = if (orbit == HomeOrbit.Memory) 112 else 96
                orbitLabelBounds(orbit, textWidth, 48, field)
            }
            labels.forEachIndexed { i, label ->
                assertTrue(label.left >= field.left && label.right <= field.right)
                assertTrue(label.top >= field.top && label.bottom <= field.bottom)
                assertTrue(labels.take(i).none { it.overlaps(label) })
            }
        }
    }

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
