package me.rerere.rikkahub.ui.pages.software.visual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassMotionTest {
    @Test
    fun dragResponseIsSymmetricAndBounded() {
        var previous = 0f
        for (step in 0..1000) {
            val d = step / 2f
            val x = glassPull(d, 4f)
            assertTrue(x >= previous && x <= 4f)
            assertEquals(-x, glassPull(-d, 4f), .0001f)
            previous = x
        }
        assertEquals(0f, glassPull(Float.NaN, 4f), 0f)
        assertEquals(0f, glassPull(5f, 0f), 0f)
    }

    @Test
    fun lensHitsCentersInBothDirectionsWithoutResizingSlots() {
        for (index in 0..4) {
            val x = (index + .5f) * 64f
            assertEquals(index.toFloat(), axisLensIndex(x, 320f, 5, false), .0001f)
            assertEquals(index.toFloat(), axisLensIndex(320f - x, 320f, 5, true), .0001f)
        }
        assertEquals(1.5f, axisLensIndex(128f, 320f, 5, false), .0001f)
        assertEquals(4f, axisLensIndex(340f, 320f, 5, false), 0f)
        assertEquals(0f, axisLensIndex(1f, 0f, 5, true), 0f)
        assertEquals(0f, axisLensIndex(-30f, 320f, 5, false), 0f)
    }

    @Test
    fun dockScrubHasNoTargetOutsideTheRail() {
        for (rtl in listOf(false, true)) {
            for ((x, y) in listOf(-1f to 28f, 321f to 30f, 100f to -1f, 120f to 61f, Float.NaN to 40f)) {
                assertTrue(dockPreview(x, y, 320f, 60f, 5, rtl).isNaN())
            }
            assertEquals(if (rtl) 3f else 1f, dockPreview(96f, 32f, 320f, 60f, 5, rtl), .0001f)
            assertTrue(dockPreview(0f, 0f, 0f, 0f, 5, rtl).isNaN())
        }
    }

    @Test
    fun toggleUsesReleaseVelocityAndPreservesTies() {
        assertTrue(switchDestination(.2f, 390f, false))
        assertFalse(switchDestination(.8f, -390f, true))
        for (before in listOf(false, true)) {
            assertEquals(before, switchDestination(.5f, 0f, before))
            assertTrue(switchDestination(.51f, -1f, before))
            assertFalse(switchDestination(.49f, 1f, before))
        }
    }
}
