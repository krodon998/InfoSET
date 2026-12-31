package me.rerere.rikkahub.ui.pages.software.universe.events

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtinguishSessionTrackerTest {
    @Test
    fun onlyRealSnapshotRemovalStartsExtinguishAndExpiresAtSixHundredMs() {
        val tracker = ExtinguishSessionTracker()
        val anchor = ExtinguishAnchor("a", Offset(10f, 20f), 4f)

        tracker.update(
            currentAtomIds = setOf("a"),
            currentProjected = mapOf("a" to anchor),
            now = 100L,
            reducedMotion = false,
            lowGpu = false,
        )
        val started =
            tracker.update(
                currentAtomIds = emptySet(),
                currentProjected = emptyMap(),
                now = 200L,
                reducedMotion = false,
                lowGpu = false,
            )
        assertEquals(1, started.size)
        assertEquals("a", started.single().atomId)
        assertEquals(0f, started.single().progress)

        val mid =
            tracker.update(
                currentAtomIds = emptySet(),
                currentProjected = emptyMap(),
                now = 500L,
                reducedMotion = false,
                lowGpu = false,
            )
        assertEquals(.5f, mid.single().progress, .001f)

        val ended =
            tracker.update(
                currentAtomIds = emptySet(),
                currentProjected = emptyMap(),
                now = 800L,
                reducedMotion = false,
                lowGpu = false,
            )
        assertTrue(ended.isEmpty())
    }

    @Test
    fun cameraVisibilityChangeAloneNeverCountsAsExtinguish() {
        val tracker = ExtinguishSessionTracker()
        tracker.update(
            currentAtomIds = setOf("a"),
            currentProjected = mapOf("a" to ExtinguishAnchor("a", Offset.Zero, 4f)),
            now = 0L,
            reducedMotion = false,
            lowGpu = false,
        )

        val next =
            tracker.update(
                currentAtomIds = setOf("a"),
                currentProjected = emptyMap(),
                now = 100L,
                reducedMotion = false,
                lowGpu = false,
            )

        assertTrue(next.isEmpty())
    }

    @Test
    fun switchingGalaxyAndChangingProjectedMembershipNeverPretendsAStarWasDeleted() {
        val tracker = ExtinguishSessionTracker()
        val anchor = ExtinguishAnchor("a", Offset(10f, 20f), 4f)
        val fullLibrary = setOf("a", "b")
        tracker.update(fullLibrary, mapOf("a" to anchor), 0L, false, false, "overview")
        assertTrue(tracker.update(fullLibrary, emptyMap(), 100L, false, false, "focus-b").isEmpty())
        tracker.update(fullLibrary, mapOf("a" to anchor), 150L, false, false, "focus-a")
        val trulyDeleted = tracker.update(setOf("b"), emptyMap(), 200L, false, false, "focus-a")
        assertEquals("a", trulyDeleted.single().atomId)
        assertTrue(tracker.update(setOf("b"), emptyMap(), 250L, false, false, "overview").isEmpty())
    }

    @Test
    fun reducedMotionAndLowGpuDisappearImmediately() {
        val tracker = ExtinguishSessionTracker()
        val anchor = ExtinguishAnchor("a", Offset.Zero, 4f)
        tracker.update(setOf("a"), mapOf("a" to anchor), 0L, false, false)

        assertTrue(tracker.update(emptySet(), emptyMap(), 10L, reducedMotion = true, lowGpu = false).isEmpty())

        tracker.reset(setOf("a"), mapOf("a" to anchor))
        assertTrue(tracker.update(emptySet(), emptyMap(), 10L, reducedMotion = false, lowGpu = true).isEmpty())
    }
}
