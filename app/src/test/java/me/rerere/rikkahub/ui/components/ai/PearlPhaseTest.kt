package me.rerere.rikkahub.ui.components.ai

import kotlin.math.abs
import kotlin.math.min
import org.junit.Assert.*
import org.junit.Test

class PearlPhaseTest {
    @Test
    fun opticalCycleKeepsTheSameScaleAndHeadingAtTheSeam() {
        for (i in 0..180) {
            val a = pearlPhase(i / 30f, .35f, .1f, .5f, false)
            val b = pearlPhase(i / 30f + PEARL_PERIOD, .35f, .1f, .5f, false)
            assertEquals(a.radius, b.radius, .00001f)
            assertEquals(a.roll, b.roll, .0001f)
            assertEquals(a.light, b.light, .00001f)
            val delta = abs(a.view - b.view)
            assertTrue(min(delta, 1f - delta) < .00001f)
        }
    }

    @Test
    fun bandsCondenseThenEmitARingAndReturn() {
        fun at(f: Float) = pearlPhase(f * PEARL_PERIOD, 0f, 0f, 0f, false)
        assertTrue(at(.47f).radius < at(0f).radius * .74f)
        assertTrue(at(.504f).light > .99f)
        assertEquals(0f, at(.47f).wave, .001f)
        assertTrue(at(.64f).wave > .2f)
        assertEquals(at(0f).radius, at(1f).radius, .001f)
    }

    @Test
    fun motionReductionFreezesParticlesButLetsTheUserTurnTheLens() {
        fun pose(t: Float, spin: Float) = pearlPhase(t, spin, 0f, 0f, true)
        assertEquals(pose(0f, 0f), pose(9f, 0f))
        assertNotEquals(pose(0f, 0f).roll, pose(0f, 1f).roll)
        assertEquals(0f, pose(9f, 0f).light, 0f)
    }
}
