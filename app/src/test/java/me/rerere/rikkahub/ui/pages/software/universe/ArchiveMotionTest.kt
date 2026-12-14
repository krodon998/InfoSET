package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class ArchiveMotionTest {
    @Test
    fun starsLeavePrintedCellsAtDistinctTimesAndLandExactly() {
        val delays = (0..99).map { inkDelay("memory-$it") }
        assertTrue(delays.distinct().size > 90)
        assertTrue(delays.all { it in 0f..0.35f })
        for (d in delays) {
            assertEquals(0f, inkProgress(0f, d), 0f)
            assertEquals(1f, inkProgress(1f, d), 0f)
            var last = 0f
            for (i in 0..100) {
                val p = inkProgress(i / 100f, d)
                assertTrue(p >= last - .00001f)
                last = p
            }
        }
        assertEquals(Offset(3f, 3f), cellCenter(0, 120f, 12f))
        assertEquals(Offset(117f, 9f), cellCenter(39, 120f, 12f))
        assertNull(cellCenter(40, 120f, 12f))
        assertNull(cellCenter(0, 0f, 12f))
    }

    @Test
    fun r2PushClosesInWithoutYawOrPitchWobbleOrOvershootingTheNucleus() {
        val origin = CameraPose(.4f, -.22f, 1f, 0f, 0f, 0f)
        for (extent in listOf(.16f, .4f, .58f)) {
            val lens = GalaxyLens(.61f, -.49f, .41f, extent, .05f)
            val start = lens.focused(origin)
            val end = lens.closeUp(origin)
            assertEquals(1.21f, end.zoom, .0001f)
            val flight = CameraFlight(start, end, 900L, galaxy = true)
            var zoom = start.zoom
            var offset = abs(start.targetX * start.zoom)
            for (ms in 0L..900L step 5) {
                val pose = flight.sample(ms).pose
                assertTrue(pose.zoom >= zoom - .00001f)
                assertEquals(origin.yaw, pose.yaw, 0f)
                assertEquals(origin.pitch, pose.pitch, 0f)
                zoom = pose.zoom
                assertTrue(abs(pose.targetX * zoom) <= offset + .0001f)
                offset = abs(pose.targetX * zoom)
                val safe = lens.inside(pose)
                assertTrue(
                    safe.targetX * safe.targetX + safe.targetY * safe.targetY + safe.targetZ * safe.targetZ < 1.33f
                )
            }
            assertEquals(end, flight.sample(900L).pose)
            assertEquals(end.zoom, flight.sample(899L).pose.zoom, .0001f)
        }
    }

    @Test
    fun gyroDoesNotAccumulateBiasAndLightsStayInRange() {
        val drift = SkyDrift()
        assertEquals(0f, drift.step(Float.NaN, .02f), 0f)
        repeat(180) { drift.step(15f, .016f) }
        assertEquals(.065f, drift.offset, .0001f)
        repeat(200) { drift.step(.002f, .016f) }
        assertEquals(0f, drift.offset, 0f)
        repeat(300) { assertTrue(starPulse(it / 20f, .5f) in .5599f..1f) }
    }
}
