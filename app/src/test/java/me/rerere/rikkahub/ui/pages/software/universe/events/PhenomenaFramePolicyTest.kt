package me.rerere.rikkahub.ui.pages.software.universe.events

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhenomenaFramePolicyTest {
    @Test
    fun u11ReducedMotionAndDisabledEventsStartZeroEventFrames() {
        assertFalse(
            PhenomenaFramePolicy.allowed(
                active = true,
                reducedMotion = true,
                eventsEnabled = true,
                eventAnimationAllowed = true,
                hasPlaying = true,
                cameraMoving = false,
                skyVisible = true,
                detailOpen = false,
            )
        )
        assertFalse(
            PhenomenaFramePolicy.allowed(
                active = true,
                reducedMotion = false,
                eventsEnabled = false,
                eventAnimationAllowed = true,
                hasPlaying = true,
                cameraMoving = false,
                skyVisible = true,
                detailOpen = false,
            )
        )
    }

    @Test
    fun onlyOneRealActivePhenomenonNeedsClock() {
        assertTrue(
            PhenomenaFramePolicy.allowed(
                active = true,
                reducedMotion = false,
                eventsEnabled = true,
                eventAnimationAllowed = true,
                hasPlaying = true,
                cameraMoving = false,
                skyVisible = true,
                detailOpen = false,
            )
        )
        assertFalse(
            PhenomenaFramePolicy.allowed(
                active = true,
                reducedMotion = false,
                eventsEnabled = true,
                eventAnimationAllowed = true,
                hasPlaying = true,
                cameraMoving = true,
                skyVisible = true,
                detailOpen = false,
            )
        )
    }
}
