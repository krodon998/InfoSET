package me.rerere.rikkahub.ui.pages.software.universe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraFlightTest {
    private val start =
        CameraPose(
            yaw = -.34f,
            pitch = .56f,
            zoom = 1f,
            targetX = 0f,
            targetY = 0f,
            targetZ = 0f,
        )
    private val end =
        CameraPose(
            yaw = .2f,
            pitch = .1f,
            zoom = 1.9f,
            targetX = .5f,
            targetY = -.2f,
            targetZ = .3f,
        )

    @Test
    fun nineHundredMillisecondFlightHasExactEndpoints() {
        val flight = CameraFlight(start, end)

        assertEquals(900L, flight.durationMs)
        assertEquals(start, flight.sample(0L).pose)
        assertEquals(end, flight.sample(900L).pose)
        assertTrue(flight.sample(900L).finished)

        val middle = flight.sample(450L).pose
        assertTrue(middle.zoom > start.zoom)
        assertTrue(middle.zoom < end.zoom)
    }

    @Test
    fun interruptFreezesAtCurrentPoseAndDoesNotAutoResume() {
        val flight = CameraFlight(start, end)
        val frozen = flight.interrupt(330L)

        val muchLater = flight.sample(5_000L)
        assertEquals(frozen, muchLater.pose)
        assertTrue(muchLater.interrupted)
        assertFalse(muchLater.finished)
    }

    @Test
    fun reducedMotionCompletesImmediately() {
        val flight = CameraFlight(start, end, reducedMotion = true)

        assertEquals(end, flight.sample(0L).pose)
        assertTrue(flight.sample(0L).finished)
    }

    @Test
    fun returnFlightReversesEndpoints() {
        val back = CameraFlight(start, end).reversed()

        assertEquals(end, back.sample(0L).pose)
        assertEquals(start, back.sample(900L).pose)
    }

    @Test
    fun zoomTargetUsesCentroidAndStableIdTieBreak() {
        val ids = arrayOf("b", "a", "c")
        val x = floatArrayOf(100f, 300f, 500f)
        val y = floatArrayOf(200f, 200f, 200f)
        val visible = byteArrayOf(1, 1, 1)

        assertEquals(
            1,
            selectZoomGalaxyTarget(ids, x, y, visible, 330f, 200f),
        )
        assertEquals(
            1,
            selectZoomGalaxyTarget(
                galaxyIds = arrayOf("z", "a"),
                galaxyX = floatArrayOf(200f, 200f),
                galaxyY = floatArrayOf(100f, 100f),
                galaxyVisible = byteArrayOf(1, 1),
                centroidX = 200f,
                centroidY = 100f,
            ),
        )
    }
}
