package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class BookLiftTest {
    @Test fun spineCanReachEveryTitleBeyondTwelve() {
        for (n in listOf(13, 31, 121)) {
            assertEquals((0 until n).toSet(), (0 until n).map { shelfSlot(it, n) }.toSet())
            assertEquals(n - 1, shelfSlot(-1, n))
        }
    }

    private val source = Rect(16f, 370f, 93f, 476f)

    @Test
    fun shelfAndDetailUseRealBoundsIncludingPartlyScrolledRows() {
        val destination = Rect(22f, 81f, 144f, 203f)
        for (from in listOf(Rect(5f, -84f, 205f, 116f), Rect(120f, 388f, 360f, 628f))) {
            assertEquals(from, travelPose(from, destination, 0f))
            assertEquals(destination, travelPose(from, destination, 1f))
            val mid = travelPose(from, destination, .5f)
            assertEquals((from.center.x + destination.center.x) / 2, mid.center.x, .001f)
            assertEquals((from.width + destination.width) / 2, mid.width, .001f)
            val positions = (0..100).map { travelPose(from, destination, it / 100f) }
            assertTrue(positions.all { kotlin.math.abs(it.width - it.height) < .001f })
            assertTrue(
                positions.zipWithNext().all { (a, b) -> (a.center - b.center).getDistance() < 20f }
            )
        }
    }

    @Test
    fun phoneShelfUsesGridUnlessSpinesWereRequested() {
        assertEquals(3, shelfColumns(BindingView.Flat, 390f, 1f))
        assertEquals(2, shelfColumns(BindingView.Flat, 320f, 1.5f))
        assertEquals(2, shelfColumns(BindingView.Large, 390f, 1f))
        assertEquals(8, shelfColumns(BindingView.Spine, 390f, 1f))
        assertEquals(1, shelfColumns(BindingView.List, 810f, 1.5f))
    }

    @Test
    fun travellingDirectlyToDetailNeverInflatesTheCover() {
        val end = Rect(0f, 200f, 124f, 324f)
        val start = Rect(4f, 40f, 244f, 280f)
        val frames = (0..100).map { travelPose(start, end, it / 100f) }
        assertTrue(frames.zipWithNext().all { (a, b) -> a.width >= b.width - .001f })
    }

    @Test
    fun bindingCanBeInterruptedOnEitherSideOfTheSeam() {
        for (f in listOf(0f, .1f, .5f, .95f, 1f)) {
            val row = (-400..400).map { shelfPose(it * .01f, f, 1f) }
            assertTrue(
                row.zipWithNext().all { (a, b) ->
                    a.x < b.x && kotlin.math.abs(a.yaw - b.yaw) < .06f
                }
            )
            assertTrue(row.all { it.depth in .6f..1f })
        }
        assertEquals(0, shelfSlot(7, 7))
        assertEquals(6, shelfSlot(-1, 7))
        assertEquals(3, shelfSlot(-32, 7))
    }

    @Test
    fun quickSwipesAdvanceAndEndpointsHold() {
        assertEquals(3, shelfLanding(3.2f, .11f, 6))
        assertEquals(6, shelfLanding(5.6f, 40f, 6))
        assertEquals(0, shelfLanding(1f, -20f, 6))
        assertEquals(3, shelfLanding(1f, 9f, 6))
    }

    @Test
    fun downwardTravelAndReversalShareTheSameFraction() {
        val half = liftFraction(1f, 80f, 160f)
        assertEquals(.5f, half, 0f)
        assertEquals(.875f, liftFraction(half, -60f, 160f), 0f)
        assertEquals(0f, liftFraction(.8f, 400f, 160f), 0f)
        assertEquals(1f, liftFraction(0f, -400f, 160f), 0f)
    }

    @Test
    fun backFromReaderRestoresOpenDetailWithoutReplayingOldBounds() = runBlocking {
        val lift = BookLift(this, true)
        lift.take("one", source, spine = true, series = "novel:test")
        lift.settle(true)
        val restored = BookLift(this, false)
        restored.restoreSelection(lift.savedSelection())
        assertEquals("one", restored.id)
        assertEquals("novel:test", restored.seriesId)
        assertTrue(restored.fromSpine)
        assertEquals(1f, restored.progress, 0f)
        assertEquals(Rect.Zero, restored.source)
        restored.trackChapter("two")
        assertEquals("two", restored.id)
        restored.settle(false)
        assertTrue(restored.savedSelection().isEmpty())
        assertNull(restored.id)
    }

    @Test
    fun quietModeAndReorderKeepTheSameItem() = runBlocking {
        val lift = BookLift(this, true)
        lift.take("A", source)
        lift.settle(true)
        lift.take("B", Rect.Zero)
        lift.trackSource("B", Rect.Zero)
        assertEquals("A", lift.id)
        assertEquals(1f, lift.progress, 0f)
        val moved = source.translate(0f, 82f)
        lift.trackSource("A", moved)
        assertEquals(moved, lift.source)
        lift.settle(false)
        assertNull(lift.id)
    }

    @Test
    fun interruptedSpringDoesNotCommitAfterGestureTakesOver() {
        val frames = Channel<Long>()
        val time =
            object : MonotonicFrameClock {
                override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R =
                    onFrame(frames.receive())
            }
        runBlocking(time) {
            withTimeout(3000) {
                val lift = BookLift(this, false)
                lift.take("A", source)
                lift.settle(true)
                frames.send(0L)
                frames.send(80_000_000L)
                yield()
                val partial = lift.progress
                assertTrue(partial > 0f && partial < 1f)
                lift.drag(-16f, 160f)
                yield()
                assertEquals(partial + .1f, lift.progress, .0001f)
                lift.drag(180f, 160f)
                lift.settle(false)
                assertNull(lift.id)
                assertEquals(0f, lift.progress, 0f)
            }
        }
    }

    @Test
    fun releaseFollowsSpeedAndRecoversAtRest() {
        assertTrue(projectedLift(.28f, 3f))
        assertFalse(projectedLift(.72f, -3f))
        assertFalse(projectedLift(.49f, 0f))
        assertTrue(projectedLift(.51f, 0f))
        assertFalse(projectedLift(.05f, 90f))
        assertTrue(projectedLift(.95f, -90f))
    }

    @Test
    fun sameSeriesKeepsItsCoverAndStandaloneVolumesHaveIndependentCrests() {
        val volumes = (0..80).map { VolumeStock("volume" + it, "First edition") }
        assertEquals(1, volumes.map { it.dye }.distinct().size)
        assertEquals(1, volumes.map { it.scene }.distinct().size)
        assertEquals(1, volumes.map { it.phase }.distinct().size)
        assertEquals(8, (0..80).map { VolumeStock("volume" + it, null).scene }.distinct().size)
        assertEquals(VolumeStock("second", null).scene, VolumeStock("second", null).scene)
    }
}
