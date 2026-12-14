package me.rerere.rikkahub.ui.pages.software.visual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import kotlin.math.abs

class CelestialTimeTest {
    @Test
    fun loupeStaysInBoundsAndTracksTheUnconstrainedMiddle() {
        assertEquals(68f, lensCenter(-1f, 320f, 68f), .0001f)
        assertEquals(144f, lensCenter(144f, 320f, 68f), .0001f)
        assertEquals(252f, lensCenter(330f, 320f, 68f), .0001f)
        assertEquals(32f, lensCenter(53f, 64f, 68f), .0001f)
    }

    @Test
    fun deviceLocalTimeWrapsAtMidnight() {
        assertEquals(0f, civilDay(0L, ZoneOffset.UTC), 0f)
        assertEquals(.5f, civilDay(4 * 3600000L, ZoneOffset.ofHours(8)), 0f)
        assertEquals(0f, civilDay(16 * 3600000L, ZoneOffset.ofHours(8)), 0f)
        assertEquals(.75f, civilDay(0L, ZoneOffset.ofHours(-6)), 0f)
    }

    @Test
    fun deskAndDayTrackMeetAtMidnight() {
        assertEquals(0f, dayLight(0f), .0001f)
        assertEquals(1f, dayLight(.5f), .0001f)
        assertEquals(1f, twilight(.25f), .0001f)
        assertEquals(1f, twilight(.75f), .0001f)
        assertEquals(skyTrack(0f), skyTrack(1f), .0001f)
        assertTrue(skyTrack(.5f) < skyTrack(.25f))
        for (step in 0..1440) {
            val t = step / 1440f
            assertTrue(skyTrack(t) in 0f..1f && dayLight(t) in 0f..1f && twilight(t) in 0f..1f)
        }
    }

    @Test
    fun opticalFrontReversesAtTheSamePosition() {
        assertEquals(1f, eclipseFront(-.01f), 0f)
        assertEquals(0f, eclipseFront(1.01f), 0f)
        for (i in 0..99) {
            val p = i / 100f
            assertTrue(eclipseFront(p) > eclipseFront(p + .01f))
            assertEquals(1f, eclipseFront(p) + eclipseFront(1f - p), .0001f)
        }
    }

    @Test
    fun coincidentPostTimesKeepStableDistinctStopsAtBothEnds() {
        assertTrue(spreadInstants(emptyList()).isEmpty())
        val times = listOf(0f, .20f, .62f, .93f)
        assertEquals(times, spreadInstants(times))
        for (n in listOf(2, 7, 33, 500)) {
            for (t in listOf(0f, .5f, .99999f)) {
                val stops = spreadInstants(List(n) { t })
                assertTrue(stops.all { it in 0f..1f })
                assertTrue(stops.zipWithNext().all { (a, b) -> a < b })
            }
        }
    }

    @Test
    fun commandTargetsNeverOverlapWhenOptionalActionsAreAbsent() {
        for (n in 5..8) {
            for (i in 0 until n) {
                val x = 112f * nodeX(i, n)
                val y = 112f * nodeY(i, n)
                assertTrue(abs(x) + 36f <= 152f && abs(y) + 29f <= 152f)
                assertTrue(abs(x) >= 71f || abs(y) >= 64f)
                for (j in 0 until i) {
                    assertTrue(abs(x - 112f * nodeX(j, n)) >= 72f || abs(y - 112f * nodeY(j, n)) >= 58f)
                }
            }
        }
    }

    @Test
    fun transverseLeanIsSymmetricAndNeverChangesTheStop() {
        assertEquals(0f, crossPull(Float.NaN, 48f), 0f)
        assertEquals(0f, crossPull(1f, 0f), 0f)
        for (step in 0..24) {
            val d = step.toFloat()
            assertTrue(crossPull(d, 48f) in 0f..1f)
            assertEquals(-crossPull(d, 48f), crossPull(-d, 48f), .0001f)
            assertEquals(2f, dockPreview(150f, 24f + d, 300f, 48f, 5, false), 0f)
        }
        assertTrue(dockPreview(150f, 49f, 300f, 48f, 5, false).isNaN())
    }
}
