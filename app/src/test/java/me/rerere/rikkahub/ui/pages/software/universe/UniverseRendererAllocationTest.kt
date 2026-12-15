package me.rerere.rikkahub.ui.pages.software.universe

import com.sun.management.ThreadMXBean
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.lang.management.ManagementFactory

class UniverseRendererAllocationTest {
    @Test
    fun projectionAndHitIndexHotLoopAllocatesZeroBytesAfterWarmup() {
        val scene = scene(starCount = 256)
        val projector = UniverseFrameProjector(scene, HitIndex())

        val bean = ManagementFactory.getThreadMXBean() as? ThreadMXBean
        assumeTrue(bean != null && bean.isThreadAllocatedMemorySupported)
        bean!!
        if (!bean.isThreadAllocatedMemoryEnabled) {
            bean.isThreadAllocatedMemoryEnabled = true
        }

        val threadId = Thread.currentThread().id
        // Warm the same production call site and the allocation counter before sampling.
        // Keep the acceptance threshold exact; the measurement excludes first-use setup.
        repeat(40) {
            projectFrames(projector, scene, 120)
            bean.getThreadAllocatedBytes(threadId)
        }

        val before = bean.getThreadAllocatedBytes(threadId)
        projectFrames(projector, scene, 120)
        val after = bean.getThreadAllocatedBytes(threadId)

        assertEquals("Allocated bytes in 120 warmed projection/hit frames", 0L, after - before)
    }

    private fun projectFrames(
        projector: UniverseFrameProjector,
        scene: Scene,
        frameCount: Int,
    ) {
        var index = 0
        while (index < frameCount) {
            projector.project(
                scene = scene,
                width = 1080f,
                height = 1920f,
                cellSizePx = 144f,
                yaw = index * 0.001f,
                pitch = 0.56f,
                zoom = 1f,
                targetX = 0f,
                targetY = 0f,
                targetZ = 0f,
            )
            index += 1
        }
    }

    private fun scene(starCount: Int): Scene {
        val columns = 16
        val x = FloatArray(starCount) { index -> ((index % columns) - columns / 2) * 0.045f }
        val y = FloatArray(starCount) { index -> ((index / columns) - 8) * 0.035f }
        val z = FloatArray(starCount) { index -> (index % 7) * 0.01f }
        return Scene(
            sourceVersion = 1L,
            viewport = UniverseViewport(1080f, 1920f),
            mode = UniverseSceneMode.OVERVIEW,
            focusedGalaxyId = null,
            galaxyIds = arrayOf("g"),
            galaxyNames = arrayOf("Galaxy"),
            galaxyWorldX = floatArrayOf(0f),
            galaxyWorldY = floatArrayOf(0f),
            galaxyWorldZ = floatArrayOf(0f),
            galaxyExtent = floatArrayOf(0.8f),
            galaxyColorBuckets = byteArrayOf(0),
            galaxyMemberCounts = intArrayOf(starCount),
            galaxyLabelIndices = intArrayOf(0),
            starAtomIds = Array(starCount) { "a:" + it },
            starWorldX = x,
            starWorldY = y,
            starWorldZ = z,
            starBaseRadius = FloatArray(starCount) { 2f },
            starAlpha = FloatArray(starCount) { 1f },
            starColorBuckets = ByteArray(starCount),
            starFlags = IntArray(starCount),
            starGalaxyIndex = IntArray(starCount),
            relationFromStar = intArrayOf(),
            relationToStar = intArrayOf(),
            secondaryMembershipStar = intArrayOf(),
            secondaryMembershipGalaxy = intArrayOf(),
            dustWorldX = floatArrayOf(),
            dustWorldY = floatArrayOf(),
            dustWorldZ = floatArrayOf(),
            dustSizeBuckets = byteArrayOf(),
            dustGalaxyIndex = intArrayOf(),
        )
    }
}
