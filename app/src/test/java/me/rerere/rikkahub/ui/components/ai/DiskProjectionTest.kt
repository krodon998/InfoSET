package me.rerere.rikkahub.ui.components.ai

import org.junit.Assert.*
import org.junit.Test

class DiskProjectionTest {
    @Test fun flareStaysOnTheRibbonAtTheRightLimb() {
        for (r in listOf(4f, 22f, 96f, 340f)) for (tilt in -10..10) for (step in 0..64) {
            val disk = diskProjection(r, step / 64f, step * .25f, step.toFloat(), tilt / 10f, step % 2f, 0f)
            val point = disk.limbCrossing(r)
            assertTrue(point.x > 0f && point.y > 0f)
            assertEquals(r, point.getDistance(), r * .0001f)
            val t = point.x / disk.span
            assertEquals(disk.bend * (1f - t * t), point.y, .0001f * r)
        }
    }

    @Test fun darkCoreIsExposedAtEveryTiltAndSize() {
        for (r in listOf(4f, 96f, 340f)) for (pitch in listOf(-1f, 0f, 1f)) {
            for (step in 0..64) {
                val disk = diskProjection(r, step / 64f, step * .25f, step.toFloat(), pitch, step % 2f, 0f)
                assertTrue(disk.span in (1.99f * r)..(2.19f * r))
                assertTrue(disk.bend in (.05f * r)..(.38f * r))
                assertTrue(disk.heading in -43f..5f)
            }
        }
    }
}
