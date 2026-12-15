package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class ArchiveMotionTest {
    @Test
    fun gridWrapsEveryRealPointEvenFarPastTheSecondRow() {
        for (width in listOf(132, 257, 680, 1120)) {
            val pitch = 7
            val rows = ribbonRows(5000, width, pitch)
            val slots = mutableSetOf<Offset>()
            for (i in 0 until 5000) {
                val point = requireNotNull(cellCenter(i, width.toFloat(), (rows * pitch).toFloat(), pitch.toFloat()))
                assertTrue(point.x in 0f..width.toFloat())
                assertTrue(point.y < rows * pitch)
                assertTrue(slots.add(point))
            }
            assertNull(cellCenter(4999, width.toFloat(), ((rows - 1) * pitch).toFloat(), pitch.toFloat()))
        }
    }

    @Test
    fun chapterDotsLeadTheInkAndLongChaptersFinishTogether() {
        assertTrue(chapterTime(.3f, 0) > chapterTime(.3f, 4))
        for (i in listOf(0, 1, 9, 26, 4999)) {
            assertEquals(0f, chapterTime(0f, i), 0f)
            assertEquals(1f, chapterTime(1f, i, true), 0f)
            for (ms in 0..520) {
                val t = ms / 520f
                assertTrue(chapterTime(t, i) >= chapterTime(t, i, true))
            }
        }
    }

    @Test
    fun projectedCloudsBreatheIndependentlyAndStayWithinDrawAlpha() {
        var different = false
        for (step in 0..3000) {
            val seconds = step * .016f
            val near = cloudLuminance(seconds, 1.5f, .22f)
            val far = cloudLuminance(seconds, .61f, .76f)
            assertTrue(near in 0f..1f && far in 0f..1f)
            if (abs(near - far) > .2f) different = true
        }
        assertTrue(different)
    }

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

    @Test
    fun fractionalFilterPositionsMirrorAndStayContinuousOnEveryRow() {
        val area = Rect(7f, 36f, 307f, 84f)
        for (columns in 1..4) {
            for (step in 0..100) {
                val x = (columns - 1) * step / 100f
                val ltr = filterSlot(area, columns, x, false)
                val rtl = filterSlot(area, columns, x, true)
                assertEquals(area.center.x * 2f, ltr.center.x + rtl.center.x, .0001f)
                assertEquals(area.top, ltr.top, 0f)
                assertEquals(300f / columns, ltr.width, .0001f)
                assertTrue(ltr.left >= area.left && ltr.right <= area.right)
            }
        }
    }

    @Test
    fun aSingleGyroscopeSampleIsSpreadAcrossFramesAndFallsBackToRest() {
        val axis = SkyAxis()
        axis.sample(0f, 1_000_000_000L)
        axis.sample(2f, 1_020_000_000L)
        axis.sample(Float.NaN, 1_021_000_000L)
        axis.sample(-3f, 1_015_000_000L)
        var sum = 0f
        var peak = 0f
        repeat(300) { i ->
            val step = axis.advance(.008f, 1_020_000_000L + i * 8_000_000L)
            if (i < 5) assertTrue(step in .00001f..0.003f)
            sum += step
            peak = maxOf(sum, peak)
        }
        assertTrue(peak > .008f && peak <= .00961f)
        assertEquals(0f, sum, .0001f)
    }

    @Test
    fun gyroResponseIsIndependentOfFrameRate() {
        fun response(hz: Int): Float {
            val axis = SkyAxis()
            var sum = 0f
            axis.sample(0f, 1_000_000_000L)
            repeat(hz) { f ->
                val at = 1_000_000_000L + (f + 1L) * 1_000_000_000L / hz
                axis.sample(.55f, at)
                sum += axis.advance(1f / hz, at)
                assertTrue(sum in 0f..0.065f)
            }
            return sum
        }
        assertEquals(response(60), response(120), .001f)
    }

    @Test
    fun armCrestsFadeInAndOutAndLeaveTheReferenceSpiralInPlace() {
        for (step in 0..96) {
            assertEquals(0f, spiralLight(-1f, step), 0f)
            assertEquals(0f, spiralLight(116f, step), 0f)
            assertEquals(1f, spiralLight(step + 4f, step), 0f)
            for (i in 0..200) assertTrue(spiralLight(step + i * .1f, step) in 0f..1f)
        }
        for (i in 0..500) {
            val t = i * .5f
            assertEquals(0f, FocusedGalaxyLight.dustDrift(t, 2), 0f)
            assertTrue(abs(FocusedGalaxyLight.dustDrift(t, 1)) <= .088f)
        }
    }
}
