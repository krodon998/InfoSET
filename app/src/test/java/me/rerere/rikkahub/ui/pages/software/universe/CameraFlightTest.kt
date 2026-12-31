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

    @Test
    fun overviewAndDiscShareNucleusAngleAndScaleIncludingSmallGalaxies() {
        for (index in 0..12) {
            val extent = .16f + index * .035f
            for (bias in listOf(-.16f, 0f, .18f)) {
                val lens = GalaxyLens(.3f, -.12f, .7f, extent, bias)
                val approach = CameraPose(-.77f, .48f, 1.62f, .3f, -.12f, .7f)
                val local = lens.focused(approach)
                val camera = UniverseCamera().apply { applyPose(local) }
                assertEquals(approach.pitch, camera.pitch, 0f)
                assertEquals(approach.yaw, camera.yaw, 0f)
                assertEquals(0f, camera.targetX, 0f)
                assertEquals(0f, camera.targetY, 0f)
                assertEquals(0f, camera.targetZ, 0f)
                val apparentExtent = extent * approach.zoom * 2.75f / (2.75f - bias)
                assertEquals(apparentExtent, GalaxyLens.DISC_RADIUS * camera.zoom, .00001f)
                camera.zoomBy(1f)
                assertEquals(local.zoom, camera.zoom, 0f)
                val back = lens.overview(lens.focused(end))
                assertEquals(end.zoom, back.zoom, .00001f)
                assertEquals(end.targetX, back.targetX, .00001f)
                assertEquals(end.targetY, back.targetY, .00001f)
                assertEquals(end.targetZ, back.targetZ, .00001f)
            }
        }
    }

    @Test
    fun discPlanesAndLightRespectTheirGalaxy() {
        val plane = GalaxyPlane("ice")
        val another = GalaxyPlane("amber")
        val x = plane.x(.8f, .2f, -.4f)
        val y = plane.y(.2f, -.4f)
        val z = plane.z(.8f, .2f, -.4f)
        assertEquals(.84f, x * x + y * y + z * z, .00001f)
        assertEquals(x, GalaxyPlane("ice").x(.8f, .2f, -.4f), 0f)
        assertTrue(another.x(.8f, .2f, -.4f) != x)
        val blue = FocusedGalaxyLight.lightBands(0x6F9CFF)
        val gold = FocusedGalaxyLight.lightBands(0xC8AE6A)
        assertTrue(blue[1] != gold[1] && blue[2] != gold[2] && blue[5] != gold[5])
        assertEquals(blue[0], gold[0])
    }

    @Test
    fun returnTakesTheShortWayAcrossThePoleAfterAnOrbit() {
        val from = start.copy(yaw = 6.20f, pitch = -6.2f)
        val to = start.copy(yaw = .05f, pitch = -.05f)
        val half = CameraFlight(from, to).sample(450L)
        assertTrue(half.pose.yaw > 6.2f)
        assertTrue(half.pose.pitch < -6.2f)
    }

    @Test
    fun orbitalSweepRetracesTheSamePathAndStopsAtTheExactPose() {
        val flight = CameraFlight(start, end, durationMs = 520, sweep = .115f)
        val reverse = flight.reversed()
        for (frame in 0..52) {
            val a = flight.sample(frame * 10L).pose
            val b = reverse.sample(520L - frame * 10L).pose
            assertEquals(a.zoom, b.zoom, .0001f)
            assertEquals(kotlin.math.sin(a.yaw), kotlin.math.sin(b.yaw), .0001f)
            assertEquals(kotlin.math.cos(a.pitch), kotlin.math.cos(b.pitch), .0001f)
        }
        assertEquals(end, flight.sample(520L).pose)
        assertEquals(start, reverse.sample(520L).pose)
        assertEquals(end.zoom, flight.sample(519L).pose.zoom, .0001f)
    }
}
