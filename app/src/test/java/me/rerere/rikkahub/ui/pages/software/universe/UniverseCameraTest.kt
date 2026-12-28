package me.rerere.rikkahub.ui.pages.software.universe

import org.junit.Assert.assertTrue
import org.junit.Test

class UniverseCameraTest {
    @Test
    fun glintsAreBoundedAndDoNotFlashInUnison() {
        var different = false
        repeat(500) {
            val a = FocusedGalaxyLight.skyFlash(it * .05f, .3f)
            val b = FocusedGalaxyLight.skyFlash(it * .05f, 3.4f)
            assertTrue(a in 0f..1f && b in 0f..1f)
            if (a > .8f && b < .05f) different = true
        }
        assertTrue(different)
    }

    @Test
    fun skyCounterRotatesAtBothScalesAndBeyondThePoles() {
        for (focused in listOf(false, true)) {
            for (pitch in listOf(0f, 1.58f, -2.8f)) {
                val camera = UniverseCamera(.36f, pitch)
                val start = camera.sky.matrix.copyOf()

                // The direction at the centre of the *far* hemisphere in world coordinates.
                fun projected(row: Int): Float {
                    val m = camera.sky.matrix
                    return -(m[row] * start[6] + m[row + 1] * start[7] + m[row + 2] * start[8])
                }
                camera.orbit(75f, 50f, focused, viewportPx = 720f)
                assertTrue(projected(0) < 0f && projected(3) < 0f && projected(6) < 0f)
                camera.orbit(-75f, -50f, focused, viewportPx = 720f)
                org.junit.Assert.assertArrayEquals(start, camera.sky.matrix, .00001f)
            }
        }
    }

    @Test
    fun distantFieldStaysOrthonormalThroughManyTurnsAndTemporaryCameraPoses() {
        val camera = UniverseCamera()
        repeat(14_000) { i ->
            camera.orbit((i % 13 - 4).toFloat(), (i % 11 - 3).toFloat(), true, viewportPx = 900f)
        }
        val m = camera.sky.matrix.copyOf()
        for (axis in 0..2) {
            for (other in 0..2) {
                var dot = 0f
                for (k in 0..2) dot += m[3 * axis + k] * m[3 * other + k]
                org.junit.Assert.assertEquals(if (axis == other) 1f else 0f, dot, .00001f)
            }
        }
        camera.applyPose(UniverseCamera().pose())
        org.junit.Assert.assertArrayEquals(m, camera.sky.matrix, 0f)
    }

    @Test
    fun horizontalDragMovesNearFacesWithTheFingerAndKeepsVerticalDragIndependent() {
        val overview = UniverseCamera(initialYaw = 0f, initialPitch = 0f)
        overview.orbit(dragX = 180f, dragY = 210f, focused = false)
        assertTrue(overview.yaw > 0f)
        assertTrue(overview.pitch > 0f)

        val focused = UniverseCamera(initialYaw = 0f, initialPitch = 0f)
        focused.orbit(dragX = 180f, dragY = 210f, focused = true)
        assertTrue(focused.yaw > 0f)
        assertTrue(focused.pitch < 0f)
    }

    @Test
    fun straightOverviewSwipeTurnsThroughDepthWithoutDiagonalSlipAndIsReversible() {
        val camera = UniverseCamera()
        val home = camera.pose()
        fun near(): ProjectionScratch = ProjectionScratch().also {
            UniverseProjection.projectPoint(-kotlin.math.sin(SKY_YAW), 0f, kotlin.math.cos(SKY_YAW),
                390f, 844f, camera.yaw, camera.pitch, camera.zoom, it)
        }
        val start = near()
        camera.orbit(132f, 0f, false)
        val atRight = near()
        assertTrue(atRight.x > start.x + 25f && atRight.depth < start.depth)
        org.junit.Assert.assertEquals(start.y, atRight.y, .001f)
        org.junit.Assert.assertEquals(home.pitch, camera.pitch, 0f)
        camera.orbit(-132f, 0f, false)
        org.junit.Assert.assertEquals(start.x, near().x, .001f)
        val yaw = camera.yaw
        camera.orbit(0f, 90f, false)
        org.junit.Assert.assertEquals(yaw, camera.yaw, 0f)
        assertTrue(camera.pitch > home.pitch)
    }

    @Test
    fun focusedOrbitTraversesBothPolesAndPreservesItsPivot() {
        val camera = UniverseCamera(initialYaw = 0f, initialPitch = 0f)
        camera.orbit(0f, 300f, true, viewportPx = 800f)
        assertTrue(camera.pitch < -1.57f)
        camera.orbit(0f, -600f, true, viewportPx = 800f)
        assertTrue(camera.pitch > 1.57f)
        camera.orbit(800f, 0f, true, viewportPx = 800f)
        assertTrue(kotlin.math.abs(kotlin.math.sin(camera.yaw)) < .0001f)
        assertTrue(camera.targetX == 0f && camera.targetY == 0f && camera.targetZ == 0f)
        val small = UniverseCamera(initialYaw = 0f)
        val large = UniverseCamera(initialYaw = 0f)
        small.orbit(90f, 0f, true, viewportPx = 360f)
        large.orbit(180f, 0f, true, viewportPx = 720f)
        assertTrue(kotlin.math.abs(small.yaw - large.yaw) < .0001f)
    }

    @Test
    fun overviewPanMovesTargetWithoutChangingOrbitDirection() {
        val camera = UniverseCamera(initialYaw = -.34f, initialPitch = .56f)
        val yaw = camera.yaw
        val pitch = camera.pitch

        camera.panOverview(
            panX = 80f,
            panY = -40f,
            viewportMinPx = 400f,
        )

        assertTrue(camera.targetX < 0f)
        assertTrue(camera.targetY > 0f)
        assertTrue(camera.yaw == yaw)
        assertTrue(camera.pitch == pitch)
    }

    @Test
    fun releaseKeepsDirectionAcrossTouchAndFrameRates() {
        fun coast(touchMs: Long, frameMs: Float): CameraPose {
            val camera = UniverseCamera(initialYaw = 0f, initialPitch = 0f)
            val motion = OrbitMomentum()
            motion.begin(0L)
            for (time in touchMs..160L step touchMs) {
                motion.sample(touchMs * .45f, touchMs * -.25f, time)
            }
            assertTrue(motion.release(168L, 900f))
            var frames = 0
            while (motion.advance(camera, frameMs, 900f)) {
                assertTrue(++frames < 100)
            }
            return camera.pose()
        }
        val normal = coast(16L, 16f)
        val fast = coast(8L, 8f)
        val delayed = coast(8L, 43f)
        assertTrue(normal.yaw > .30f && normal.pitch > .16f)
        assertTrue(kotlin.math.abs(normal.yaw - fast.yaw) < .001f)
        assertTrue(kotlin.math.abs(normal.pitch - delayed.pitch) < .001f)
        assertTrue(normal.targetX == 0f && normal.targetZ == 0f && normal.zoom == 1f)
    }

    @Test
    fun pauseOrRetouchBrakesTheDiscAndDiagonalSpeedIsBounded() {
        val motion = OrbitMomentum()
        val camera = UniverseCamera(initialYaw = 0f, initialPitch = 0f)
        motion.begin(0L)
        motion.sample(900f, -900f, 15L)
        assertTrue(!motion.release(150L, 900f))
        motion.begin(160L)
        motion.sample(900f, -900f, 175L)
        assertTrue(motion.release(176L, 900f))
        motion.advance(camera, 1000f, 900f)
        assertTrue(kotlin.math.hypot(camera.yaw, camera.pitch) in 0.74f..0.76f)
        motion.begin(200L)
        motion.sample(-20f, 0f, 216L)
        assertTrue(motion.release(225L, 900f))
        motion.advance(camera, 16f, 900f)
        val held = camera.pose()
        motion.begin(242L)
        assertTrue(!motion.advance(camera, 32f, 900f))
        assertTrue(held == camera.pose())
    }
}
