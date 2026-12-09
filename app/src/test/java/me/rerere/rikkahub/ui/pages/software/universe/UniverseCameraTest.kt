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
