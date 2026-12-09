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
}
