package me.rerere.rikkahub.ui.components.ai

import org.junit.Assert.*
import org.junit.Test

class GravityBeatTest {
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
    fun thePageFlattensBeforeTheNewPlanetFinishesRising() {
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
    fun newPlanetFollowsThePulseEvenForVeryFastSuccess() {
        val peak = gravityBeat(.45f, true, .45f)
        val reveal = gravityBeat(.95f, true, .95f)
        assertTrue(peak.flash > .99f && peak.emerge < .015f && peak.core < .08f)
        assertTrue(reveal.flash == 0f && reveal.emerge >= 1f && reveal.core == 0f)
    }
}
