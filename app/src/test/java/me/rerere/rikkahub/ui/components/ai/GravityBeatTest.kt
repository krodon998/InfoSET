package me.rerere.rikkahub.ui.components.ai

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test

class GravityBeatTest {
    @Test
    fun openingAnAlmostFullWindowStartsLargerLowerAndHeavierWithoutATimer() {
        val frames = (0..100).map { gravityBeat(0f, null, 0f, contextMass(it / 100f, 0)) }
        frames.zipWithNext().forEach { (small, large) ->
            assertTrue(small.diameterScale() < large.diameterScale())
            assertTrue(small.weight < large.weight)
            assertTrue(small.altitude(0f) > large.altitude(0f))
        }
        assertTrue(frames.first().altitude(0f) > 0f && frames.last().altitude(0f) < 0f)
        assertEquals(0f, frames.first().weight, 0f)
        assertTrue(frames.last().weight > .5f)
    }

    @Test
    fun missingUsageFallsBackToLiveNodesAndMeasuredUsageWins() {
        assertTrue(contextMass(null, 80) > contextMass(null, 5))
        assertEquals(0f, contextMass(null, -2), 0f)
        assertEquals(.03f, contextMass(.03f, 100), 0f)
        assertEquals(1f, contextMass(1.2f, 1), 0f)
        assertEquals(contextMass(null, 8), contextMass(Float.NaN, 8), 0f)
        assertEquals(contextMass(null, 8), contextMass(-1f, 8), 0f)
    }

    @Test
    fun fullWindowWaitsForSuccessThenReleasesOnceAndLiftsOffWithoutBending() {
        val waiting = gravityBeat(200f, null, 200f, 1f)
        assertTrue(waiting.core == 1f && waiting.weight > .75f && waiting.flash == 0f)
        val frames = (0..216).map { gravityBeat(200f + it / 100f, true, it / 100f, 1f) }
        assertEquals(1, frames.zipWithNext().count { (a, b) -> a.flash == 0f && b.flash > 0f })
        assertTrue(frames[45].diameterScale() < .01f)
        assertTrue(frames[150].altitude(0f) > 0f)
        assertEquals(0f, frames[150].weight, 0f)
    }

    @Test
    fun waitingDoesNotAnnounceSuccess() {
        var weight = 0f
        for (t in listOf(0f, .2f, .5f, 2f, 10f, 180f, 1800f)) {
            val frame = gravityBeat(t, null, t)
            assertTrue(frame.weight in weight..1f)
            assertEquals(0f, frame.flash + frame.emerge + frame.lift + frame.wave, .0001f)
            assertEquals(1f, frame.intake, 0f)
            weight = frame.weight
        }
    }

    @Test
    fun cancelledOrFailedDoesNotFlash() {
        for (i in 0..40) {
            val frame = gravityBeat(4f + i * .01f, false, i * .01f)
            assertEquals(0f, frame.flash + frame.lift + frame.emerge + frame.wave, 0f)
        }
        val last = gravityBeat(4f, false, RELAX_SECONDS)
        assertEquals(0f, last.opacity + last.weight + last.intake, .0001f)
    }

    @Test
    fun thePageFlattensBeforeTheNewSeedFinishesRising() {
        for (i in 0..220) {
            val t = i * .01f
            val frame = gravityBeat(.035f + t, true, t)
            if (t > .37f) assertEquals(0f, frame.intake, .0001f)
            if (t > .89f) assertEquals(0f, frame.weight, .0001f)
            if (t > 1.47f) assertEquals(1f, frame.lift, .0001f)
            assertTrue(frame.opacity in 0f..1f)
        }
        val last = gravityBeat(6f, true, RELEASE_SECONDS)
        assertEquals(0f, last.opacity, .0001f)
    }

    @Test
    fun newSeedFollowsThePulseEvenForVeryFastSuccess() {
        val peak = gravityBeat(.45f, true, .45f)
        val reveal = gravityBeat(.95f, true, .95f)
        assertTrue(peak.flash > .99f && peak.emerge < .015f && peak.core < .08f)
        assertTrue(reveal.flash == 0f && reveal.emerge >= 1f && reveal.core == 0f)
    }

    @Test
    fun checkpointFlightKeepsBothEndpointsAndReversesAlongTheSameArc() {
        val from = Offset(310f, 996f)
        val to = Offset(390f, 212f)
        assertEquals(from, orbitPoint(from, to, -1f))
        assertEquals(to, orbitPoint(from, to, 2f))
        val path = (0..100).map { orbitPoint(from, to, it / 100f) }
        assertTrue(path.zipWithNext().all { (a, b) -> a.y > b.y })
        assertTrue(path[50].x < (from.x + to.x) / 2)
        assertEquals(path.asReversed(), (100 downTo 0).map { orbitPoint(from, to, it / 100f) })
    }
}
