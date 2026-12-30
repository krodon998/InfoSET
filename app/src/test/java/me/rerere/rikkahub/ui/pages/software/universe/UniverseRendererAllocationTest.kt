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

    @Test
    fun activeOverviewEventAnchorsAndFocusedStarsUsePrimitiveProjectionLoops() {
        val base = scene(starCount = 256)
        val eventIndices = intArrayOf(0, 128, 255, -1, 257)
        val focus = base.copy(mode = UniverseSceneMode.FOCUSED, focusedGalaxyId = "g")
        val bean = ManagementFactory.getThreadMXBean() as? ThreadMXBean
        assumeTrue(bean != null && bean.isThreadAllocatedMemorySupported)
        bean!!
        if (!bean.isThreadAllocatedMemoryEnabled) bean.isThreadAllocatedMemoryEnabled = true
        val threadId = Thread.currentThread().id
        val eventHitIndex = HitIndex()
        val overview = UniverseFrameProjector(base, eventHitIndex)
        val focused = UniverseFrameProjector(focus, HitIndex())
        // Warm and measure the actual reused array through both production routes.
        fun frames() {
            var frame = 0
            while (frame < 120) {
                overview.project(base, 1080f, 1920f, 144f, frame * .001f, .56f, 1f, 0f, 0f, 0f,
                    phenomenaStarIndices = eventIndices)
                focused.project(focus, 1080f, 1920f, 144f, frame * .001f, .56f, 1f, 0f, 0f, 0f)
                frame++
            }
        }
        repeat(40) { frames(); bean.getThreadAllocatedBytes(threadId) }
        val before = bean.getThreadAllocatedBytes(threadId)
        frames()
        val after = bean.getThreadAllocatedBytes(threadId)
        assertEquals("Allocated bytes in 120 warmed event/focus frame pairs", 0L, after - before)
        val projected = overview.project(base, 1080f, 1920f, 144f, 0f, .56f, 1f, 0f, 0f, 0f,
            phenomenaStarIndices = eventIndices)
        assertEquals(listOf(0, 128, 255), projected.starVisible.indices.filter { projected.starVisible[it] != 0.toByte() })
        assertEquals(-1, eventHitIndex.hitStar(projected.starX[128], projected.starY[128]))
        val cleared = overview.project(base, 1080f, 1920f, 144f, 0f, .56f, 1f, 0f, 0f, 0f)
        assertEquals(0, cleared.starVisible.count { it != 0.toByte() })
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
