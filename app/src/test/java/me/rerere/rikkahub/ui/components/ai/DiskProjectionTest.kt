package me.rerere.rikkahub.ui.components.ai

import org.junit.Assert.*
import org.junit.Test

class DiskProjectionTest {
    @Test fun travellerPassesBehindTheCoreAndReturnsOnTheNearStrand() {
        val radius = 100f
        for (pitch in listOf(-1f, 0f, 1f)) {
            val disk = diskProjection(radius, 1f, 0f, 0f, pitch, 0f, 0f)
            val points = (0..360).map { disk.traveller(Math.toRadians(it.toDouble()).toFloat()) }
            assertEquals(disk.span, points[90].x, .001f)
            assertEquals(-disk.span, points[270].x, .001f)
            assertTrue(points[0].y > 0f && points[180].y < 0f)
            assertTrue(points[180].getDistance() + .21f * radius < radius)
            assertTrue((points.first() - points.last()).getDistance() < .001f)
            for ((i, point) in points.withIndex()) {
                val x = point.x / disk.span
                val bend = if (i in 91..269) -1.82f * disk.bend else disk.bend
                assertEquals(bend * (1f - x * x), point.y, .001f)
            }
        }
    }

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
