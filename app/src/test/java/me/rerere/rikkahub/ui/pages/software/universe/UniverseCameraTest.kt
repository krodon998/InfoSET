package me.rerere.rikkahub.ui.pages.software.universe

import org.junit.Assert.assertTrue
import org.junit.Test

class UniverseCameraTest {
    @Test
    fun cameraKeepsLegacyDragDirections() {
        val overview = UniverseCamera(initialYaw = 0f, initialPitch = 0f)
        overview.orbit(dragX = 180f, dragY = 210f, focused = false)
        assertTrue(overview.yaw < 0f)
        assertTrue(overview.pitch > 0f)

        val focused = UniverseCamera(initialYaw = 0f, initialPitch = 0f)
        focused.orbit(dragX = 180f, dragY = 210f, focused = true)
        assertTrue(focused.yaw > 0f)
        assertTrue(focused.pitch < 0f)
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
}
