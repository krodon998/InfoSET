package me.rerere.rikkahub.ui.components.ai

import kotlin.math.abs
import kotlin.math.min
import org.junit.Assert.*
import org.junit.Test

class PrismPhaseTest {
    @Test
    fun opticalCycleKeepsTheSameScaleAndHeadingAtTheSeam() {
        for (i in 0..168) {
            val a = prismPhase(i / 30f, .35f, .1f, .5f, false)
            val b = prismPhase(i / 30f + PRISM_PERIOD, .35f, .1f, .5f, false)
            assertEquals(a.radius, b.radius, .00001f)
            assertEquals(a.roll, b.roll, .0001f)
            assertEquals(a.flare, b.flare, .00001f)
            val delta = abs(a.sweep - b.sweep)
            assertTrue(min(delta, 1f - delta) < .00001f)
        }
    }

    @Test
    fun facetsCollapseThenEmitARingAndReturn() {
        fun at(f: Float) = prismPhase(f * PRISM_PERIOD, 0f, 0f, 0f, false)
        assertTrue(at(.47f).radius < at(0f).radius * .31f)
        assertTrue(at(.488f).flare > .99f)
        assertEquals(0f, at(.47f).shock, .001f)
        assertTrue(at(.64f).shock > .2f)
        assertEquals(at(0f).radius, at(1f).radius, .001f)
    }

    @Test
    fun motionReductionFreezesParticlesButLetsTheUserTurnTheLens() {
        fun pose(t: Float, spin: Float) = prismPhase(t, spin, 0f, 0f, true)
        assertEquals(pose(0f, 0f), pose(9f, 0f))
        assertNotEquals(pose(0f, 0f).roll, pose(0f, 1f).roll)
        assertEquals(0f, pose(9f, 0f).flare, 0f)
    }
}
