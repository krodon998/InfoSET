package me.rerere.rikkahub.ui.components.ai

import org.junit.Assert.*
import org.junit.Test

class DiskProjectionTest {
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
