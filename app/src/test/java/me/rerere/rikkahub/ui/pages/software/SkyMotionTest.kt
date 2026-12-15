package me.rerere.rikkahub.ui.pages.software

import kotlin.math.PI
import org.junit.Assert.*
import org.junit.Test

class SkyMotionTest {
    @Test
    fun seamDoesNotReverseDirection() {
        val edge = PI.toFloat() - .01f
        assertEquals(-.0764f, dialStep(edge, -edge), .001f)
        assertEquals(.0764f, dialStep(-edge, edge), .001f)
    }

    @Test
    fun dragCanCrossMidnightBothWays() {
        assertEquals("23:45", skyTime(-.25f))
        assertEquals("00:30", skyTime(48.5f))
        assertEquals("00:00", skyTime(-24f))
    }

    @Test
    fun eachEventKeepsItsSlotAndDirection() {
        for (step in -144..144) for (event in SkyEvent.entries) for (forward in
            listOf(true, false)) {
            val start = step / 4f
            val end = directedTarget(start, event.hour, forward)
            assertTrue((end - start) * (if (forward) 1 else -1) in 24f..48f)
            assertEquals(event.hour.toFloat(), dayHour(end), .0001f)
        }
    }

    @Test
    fun revealClampsBeforeAndAfterTransition() {
        assertEquals(0f, (-1f).rise(.12f, .59f), 0f)
        assertEquals(1f, 1f.rise(.12f, .59f), 0f)
        for (i in 0..100) assertTrue(
            (i / 100f).rise(.12f, .59f) <= ((i + 1) / 100f).rise(.12f, .59f)
        )
    }
}
