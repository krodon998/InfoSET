package me.rerere.rikkahub.ui.pages.software.visual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassMotionTest {
    @Test fun actionRowsRespectTravelAndAReversalBeforeRelease() {
        assertFalse(exposeActions(10f, 100f, 4500f))
        assertTrue(exposeActions(24f, 100f, 900f))
        assertFalse(exposeActions(48f, 100f, -700f))
        assertTrue(exposeActions(100f, 100f, -700f))
        assertFalse(exposeActions(35f, 100f, Float.NaN))
        assertTrue(exposeActions(37f, 100f, 0f))
        assertFalse(exposeActions(88f, 0f, 0f))
    }

    @Test
    fun navigationPullIsRestlessOnlyWithinHalfOfOrdinaryGlassTravel() {
        for (delta in listOf(-1000f, -24f, -4f, 0f, 4f, 24f, 1000f)) {
            val normal = glassPull(delta, 8f)
            val navigation = navigationGlassPull(delta, 8f)
            assertEquals(normal * .48f, navigation, .0001f)
            assertTrue(kotlin.math.abs(navigation) <= 4f)
        }
        assertEquals(0f, navigationGlassPull(Float.NaN, 8f), 0f)
    }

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

    @Test
    fun cancelledScrollCarriesNoActivationImpulse() {
        assertEquals(0f, glassReleaseVelocity(0f, 0f, cancelled = true), 0f)
        assertEquals(0f, glassReleaseVelocity(.13f, 15f, cancelled = true), 0f)
        assertEquals(-6f, glassReleaseVelocity(.82f, -6f, cancelled = true), 0f)
        assertEquals(0f, glassReleaseVelocity(Float.NaN, 1f, cancelled = false), 0f)
    }

    @Test
    fun sameFrameTapPulsesWithoutJumpingThePressedSurface() {
        val tap = glassReleaseVelocity(0f, 0f, cancelled = false)
        assertTrue(tap > 0f)
        assertTrue(glassReleaseVelocity(.22f, 0f, cancelled = false) in 0f..tap)
        assertEquals(4f, glassReleaseVelocity(.5f, 4f, cancelled = false), 0f)
        assertEquals(0f, glassReleaseVelocity(1f, 0f, cancelled = false), 0f)
    }

    @Test
    fun reflectionIsContinuousAcrossSlotBoundariesAndReversesWithTheHand() {
        for (i in 0..3) {
            val left = glassDrift(i + .4999f, i + .4f)
            val right = glassDrift(i + .5001f, i + .4f)
            assertEquals(left, right, .001f)
            assertEquals(-left, glassDrift(i + .4f, i + .4999f), .0001f)
            assertEquals(-left, glassDrift(i + .4999f, i + .4f, -1f), .0001f)
        }
        assertEquals(1f, glassDrift(3f, 0f), 0f)
        assertEquals(0f, glassDrift(1f, Float.NaN), 0f)
    }

    @Test
    fun opticalStretchStaysInsideTheSwitchAtBothEnds() {
        for (scale in listOf(1f, 2.75f, 3.5f)) {
            for (i in 0..20) {
                val x = (16f + i) * scale
                val shift = lensOverhang(x, 15f * scale, 52f * scale, 3f * scale)
                assertTrue(x + shift in 18f * scale..34f * scale)
                assertEquals(-shift, lensOverhang(52f * scale - x, 15f * scale, 52f * scale, 3f * scale), .0001f)
                assertEquals(0f, lensOverhang(x, 13f * scale, 52f * scale, 0f), .0001f)
            }
        }
        assertEquals(0f, lensOverhang(Float.NaN, 0f, 0f, 0f), 0f)
    }
}
