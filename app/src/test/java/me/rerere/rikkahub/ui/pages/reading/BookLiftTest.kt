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
    private val source = Rect(16f, 370f, 93f, 476f)

    @Test
    fun shelfAndDetailUseRealBoundsIncludingPartlyScrolledRows() {
        val screen = Rect(0f, 20f, 390f, 820f)
        val destination = Rect(22f, 81f, 144f, 203f)
        for (from in listOf(Rect(5f, -84f, 205f, 116f), Rect(120f, 388f, 360f, 628f))) {
            assertEquals(from, travelPose(from, destination, screen, 0f))
            assertEquals(destination, travelPose(from, destination, screen, 1f))
            val hero = travelPose(from, destination, screen, .5f)
            assertEquals(screen.center.x, hero.center.x, .001f)
            assertTrue(hero.width > screen.width * .95f)
            assertEquals(hero, travelPose(from, destination, screen, .52f))
            val positions = (0..100).map { travelPose(from, destination, screen, it / 100f) }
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
    fun downwardTravelAndReversalShareTheSameFraction() {
        val half = liftFraction(1f, 80f, 160f)
        assertEquals(.5f, half, 0f)
        assertEquals(.875f, liftFraction(half, -60f, 160f), 0f)
        assertEquals(0f, liftFraction(.8f, 400f, 160f), 0f)
        assertEquals(1f, liftFraction(0f, -400f, 160f), 0f)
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
    fun sameSeriesKeepsItsClothAndVolumesHaveIndependentCrests() {
        val volumes = (0..80).map { VolumeStock("volume" + it, "First edition") }
        assertEquals(1, volumes.map { it.dye }.distinct().size)
        assertEquals(8, volumes.map { it.scene }.distinct().size)
        assertEquals(VolumeStock("second", null).scene, VolumeStock("second", null).scene)
    }
}
