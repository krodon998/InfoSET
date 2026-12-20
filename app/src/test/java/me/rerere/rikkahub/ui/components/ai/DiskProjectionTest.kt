package me.rerere.rikkahub.ui.components.ai

import org.junit.Assert.*
import org.junit.Test

class DiskProjectionTest {
    @Test fun bothEndsLieOnTheForegroundOrbitAndShareItsTangent() {
        for (a in listOf(3f, 96f, 360f)) for (tilt in listOf(.05f, .17f, .28f, .39f)) {
            val b = a * tilt
            val p = diskProjection(a, tilt)
            assertEquals(1f, p.x * p.x / (a * a) + p.y * p.y / (b * b), .00001f)
            assertEquals(0f, (p.shoulderX - p.x) * p.x / (a * a) +
                (p.shoulderY - p.y) * p.y / (b * b), .00001f)
            assertTrue(p.x > p.shoulderX && p.shoulderX > p.crestX && p.crestX > 0f)
            assertTrue(p.crestY < 0f && p.y > 0f)
        }
    }
}
