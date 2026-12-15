package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.mutableStateOf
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
        for (from in listOf(source, Rect(15f, -46f, 169f, 166f))) {
            for (to in listOf(Rect(70f, 30f, 301f, 348f), Rect(673f, 48f, 827f, 260f))) {
                assertEquals(from.center, jacketPose(from, to, -1f).center)
                assertEquals(from.width, jacketPose(from, to, 0f).width, 0f)
                assertEquals(to.center, jacketPose(from, to, 1f).center)
                assertEquals(to.width, jacketPose(from, to, 1.5f).width, 0f)
                for (i in 0..100) {
                    val progress = i / 100f
                    val pose = jacketPose(from, to, progress)
                    assertTrue(pose.width in from.width..to.width)
                    assertTrue(
                        pose.center.y <=
                            from.center.y + (to.center.y - from.center.y) * progress + .001f
                    )
                }
            }
        }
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
        val lift = BookLift(this, true, mutableStateOf(0f))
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
                val lift = BookLift(this, false, mutableStateOf(0f))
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
        val volumes = (0..80).map { binding("volume" + it, "First edition") }
        assertEquals(1, volumes.map { it.cloth }.distinct().size)
        assertEquals(6, volumes.map { it.crest }.distinct().size)
        assertEquals(binding("second", null), binding("second", null))
    }
}
