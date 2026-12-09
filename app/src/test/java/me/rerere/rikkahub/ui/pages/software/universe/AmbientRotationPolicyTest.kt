package me.rerere.rikkahub.ui.pages.software.universe

import kotlin.math.PI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbientRotationPolicyTest {
    @Test
    fun startsOnlyAfterEligibleIdleSurface() {
        assertTrue(
            AmbientRotationPolicy.allowed(
                active = true,
                reducedMotion = false,
                lowGpu = false,
                thermalSevere = false,
                enabled = true,
                moving = false,
            )
        )
        assertFalse(
            AmbientRotationPolicy.allowed(
                active = true,
                reducedMotion = true,
                lowGpu = false,
                thermalSevere = false,
                enabled = true,
                moving = false,
            )
        )
        assertFalse(
            AmbientRotationPolicy.allowed(
                active = true,
                reducedMotion = false,
                lowGpu = true,
                thermalSevere = false,
                enabled = true,
                moving = false,
            )
        )
        assertFalse(
            AmbientRotationPolicy.allowed(
                active = true,
                reducedMotion = false,
                lowGpu = false,
                thermalSevere = true,
                enabled = true,
                moving = false,
            )
        )
        assertFalse(
            AmbientRotationPolicy.allowed(
                active = true,
                reducedMotion = false,
                lowGpu = false,
                thermalSevere = false,
                enabled = true,
                moving = true,
            )
        )
    }

    @Test
    fun sixMinutePeriodIsExact() {
        assertEquals(
            2.0 * PI,
            AmbientRotationPolicy.radiansForSeconds(360f).toDouble(),
            1e-5,
        )
        assertEquals(10_000L, AmbientRotationPolicy.IDLE_DELAY_MS)
    }
}
