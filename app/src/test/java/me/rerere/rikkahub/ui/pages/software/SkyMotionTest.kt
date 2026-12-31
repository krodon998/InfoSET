package me.rerere.rikkahub.ui.pages.software

import kotlin.math.PI
import org.junit.Assert.*
import org.junit.Test

class SkyMotionTest {
    @Test fun binariesRemainBoundAndExchangeDepthOnReplay() {
        val a = binaryPosition(1f, .8f)
        val b = binaryPosition(1f + kotlin.math.PI.toFloat() / .43f, .8f)
        assertEquals(.43f * .43f, a.dot(a), .00001f)
        assertEquals(0f, (a + b).dot(a + b), .00001f)
        assertTrue(a.z > b.z && a.scale() > b.scale())
        assertEquals(a, binaryPosition(1f, .8f))
    }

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

    @Test
    fun animationTracksOverlapAndHandOffToReadableText() {
        val braking = SkyCues.at((SkyCues.CRACK + SkyCues.STOP) / 2f)
        assertTrue(braking.flight in .9f..1f && braking.flight < 1f)
        assertTrue(braking.reveal > 0f)
        val settled = SkyCues.at(SkyCues.DRAW.toFloat())
        assertEquals(1f, settled.flight, 0f)
        assertTrue(settled.reveal < 1f)
        assertEquals(0f, settled.settle, 0f)
        val handoff = SkyCues.at(SkyCues.SCAN.toFloat())
        assertTrue(handoff.settle > 0f && handoff.reveal < 1f)
        assertEquals(0f, handoff.scan, 0f)
        val open = SkyCues.at(SkyCues.BODY.toFloat())
        assertTrue(open.scan > 0f && open.settle < 1f)
        assertEquals(0f, open.body, 0f)
        assertEquals(SkyFrame(1f, 1f, 1f, 1f, 1f), SkyCues.at(SkyCues.END + 10f))
    }

    @Test
    fun samplingIsMonotonicAndReversible() {
        val forward = (0..SkyCues.END).map { SkyCues.at(it.toFloat()) }
        val backward = (SkyCues.END downTo 0).map { SkyCues.at(it.toFloat()) }
        assertEquals(forward, backward.reversed())
        assertEquals(SkyFrame(0f, 0f, 0f, 0f, 0f), SkyCues.at(-1f))
        forward.zipWithNext().forEach { (a, b) ->
            assertTrue(
                a.flight <= b.flight &&
                    a.reveal <= b.reveal &&
                    a.settle <= b.settle &&
                    a.scan <= b.scan &&
                    a.body <= b.body
            )
        }
    }

    @Test
    fun draggingAcrossTheWriteBoundaryNeverChangesTheBusinessPhase() {
        assertEquals(0f, SkyCues.scrub(500f, -15f, true, false), 0f)
        assertEquals(SkyCues.DRAW.toFloat(), SkyCues.scrub(500f, 15f, true, false), 0f)
        assertEquals(SkyCues.DRAW.toFloat(), SkyCues.scrub(500f, -15f, false, false), 0f)
        assertEquals(SkyCues.STOP.toFloat(), SkyCues.scrub(2800f, 30f, false, true), 0f)
        assertEquals(SkyCues.END.toFloat(), SkyCues.scrub(2800f, 30f, true, true), 0f)
    }

    @Test
    fun onlyAFreshApproachCanEnterWriting() {
        for (phase in SkyPhase.entries) {
            if (phase == SkyPhase.Approach) {
                assertEquals(SkyPhase.Reveal, phase.afterApproach(history = true))
                assertEquals(SkyPhase.Writing, phase.afterApproach(history = false))
            } else {
                assertEquals(phase, phase.afterApproach(history = false))
                assertEquals(phase, phase.afterApproach(history = true))
            }
        }
        assertFalse(SkyPhase.Writing.canSeek)
        assertTrue(SkyPhase.Writing.busy)
        assertFalse(SkyPhase.Open.busy)
    }

    @Test
    fun cameraDistanceChangesScaleAndDepthOrdering() {
        val near = OrreryPoint(1f, 0f, 1f)
        val far = OrreryPoint(1f, 0f, -1f)
        assertTrue(near.scale() > 1f && far.scale() < 1f)
        val origin = androidx.compose.ui.geometry.Offset(320f, 440f)
        assertTrue(near.project(origin, 180f).x > far.project(origin, 180f).x)
        assertEquals(origin.y, near.project(origin, 180f).y, .001f)
    }

    @Test
    fun orbitIsRigidAndReversible() {
        val axis = OrreryPoint(.38f, -.27f, .82f)
        for (i in -55..55) {
            val a = i * .073f
            val p = axis.yaw(a).pitch(a * .6f).roll(-a * .19f)
            assertEquals(axis.dot(axis), p.dot(p), .00001f)
            val undo = p.roll(a * .19f).pitch(-a * .6f).yaw(-a)
            assertEquals(axis.x, undo.x, .00001f)
            assertEquals(axis.y, undo.y, .00001f)
            assertEquals(axis.z, undo.z, .00001f)
            val n = p.cross(OrreryPoint(0f, 1f, 0f)).unit()
            assertEquals(0f, p.dot(n), .00001f)
            assertEquals(1f, n.dot(n), .00001f)
        }
    }

    @Test
    fun fastSpinStopsOnTheNotchBeforeTheLastClick() {
        fun angle(at: Float) = SkyCues.at(at * SkyCues.STOP).flight
        assertTrue(angle(.50f) - angle(.40f) > 3f * (angle(.18f) - angle(.08f)))
        assertEquals(angle(.84f), angle(.88f), 0f)
        assertTrue(angle(.88f) < angle(.95f))
        assertEquals(1f, angle(1f), 0f)
    }

    @Test
    fun inkIsHeldOnlyUntilTheApertureOpens() {
        fun ink(at: Float) = SkyCues.at(SkyCues.CRACK + at * (SkyCues.SKY - SkyCues.CRACK)).reveal
        assertTrue(ink(.12f) < ink(.25f))
        assertEquals(ink(.25f), ink(.30f), 0f)
        assertTrue(ink(.53f) > ink(.30f))
    }

    @Test
    fun expelledMatterStartsInsideTheShadowAndReachesTheObserver() {
        for (i in 0 until 106) {
            val start = efflux(i, 0f)
            assertEquals(0f, start.dot(start), 0f)
            val forward = (0..120).map { efflux(i, it / 120f) }
            assertEquals(forward, (120 downTo 0).map { efflux(i, it / 120f) }.reversed())
            assertTrue(forward.last().z > 0f)
            assertTrue(forward.last().scale() > 1f)
            forward.zipWithNext().forEach { (a, b) -> assertTrue(a.dot(a) <= b.dot(b)) }
        }
    }
}
