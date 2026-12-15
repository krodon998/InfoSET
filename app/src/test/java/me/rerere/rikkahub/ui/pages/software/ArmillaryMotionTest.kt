package me.rerere.rikkahub.ui.pages.software

import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos

class ArmillaryMotionTest {
    @Test
    fun shortDiagonalAndReversePullsDoNotChangeMode() {
        val distance = ArmillaryMotion.threshold(1700f, 3f)
        assertTrue(distance in 240f..348f)
        assertFalse(ArmillaryMotion.commits(false, 0f, -126f, distance))
        assertFalse(ArmillaryMotion.commits(false, 280f, -300f, distance))
        assertFalse(ArmillaryMotion.commits(true, 0f, -400f, distance))
        assertTrue(ArmillaryMotion.commits(true, 0f, 400f, distance))
        assertTrue(ArmillaryMotion.commits(false, 0f, -400f, distance))
        assertEquals(.38f, ArmillaryMotion.pull(.38f, -9f, distance, 18f), 0f)
        assertEquals(.56f, ArmillaryMotion.pull(0f, -distance, distance, 18f), .001f)
        assertEquals(.44f, ArmillaryMotion.pull(1f, distance, distance, 18f), .001f)
    }

    @Test
    fun fourRingsTurnInOppositeDirectionsAndHandNamesOverWithoutDuplication() {
        var last = 0f
        for (index in 0..3) {
            val seconds = ArmillaryMotion.period(ArmillaryMotion.planRadius(index) * 128f)
            assertTrue(seconds > last)
            last = seconds
            val angle = ArmillaryMotion.angle(0f, index, seconds / 4f, seconds)
            assertEquals(if (index % 2 == 0) 1.5707964f else -1.5707964f, angle, 1e-5f)
        }
        assertEquals(.34202f, cos(ArmillaryMotion.TILT), 1e-5f)
        for (i in 0..100) {
            val p = i / 100f
            assertEquals(p, InfosetMotion.Std.transform(ArmillaryMotion.trackTime(p)), .0012f)
            assertEquals(0f, ArmillaryMotion.nearNames(p) * ArmillaryMotion.columnNames(p), 0f)
        }
    }

    @Test
    fun longAndInterruptedPullsKeepAReleasePhaseInBothDirections() {
        var last = 0f
        for (dy in 0..2000) {
            val up = ArmillaryMotion.pull(0f, -dy.toFloat(), 110f, 12f)
            val down = ArmillaryMotion.pull(1f, dy.toFloat(), 110f, 12f)
            assertEquals(1f - up, down, .0001f)
            assertTrue(up >= last && up <= .781f)
            last = up
        }
        assertTrue(ArmillaryMotion.pull(.63f, -900f, 110f, 12f) in .64f..0.94f)
        assertEquals(.63f, ArmillaryMotion.pull(.63f, 7f, 110f, 12f), 0f)
    }

    @Test
    fun staggeredRingsShareBothEndPointsAndNeverBacktrack() {
        for (i in 0..3) {
            var last = 0f
            for (step in 0..1000) {
                val p = ArmillaryMotion.ringProgress(step / 1000f, i)
                assertTrue(p >= last && p <= 1f)
                last = p
            }
            assertEquals(1f, last, 0f)
            assertEquals(0f, ArmillaryMotion.ringProgress(0f, i), 0f)
        }
        assertTrue(ArmillaryMotion.ringProgress(.24f, 0) > ArmillaryMotion.ringProgress(.24f, 3))
    }
}
