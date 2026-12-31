package me.rerere.rikkahub.ui.components.message

import androidx.compose.ui.geometry.Rect
import kotlin.uuid.Uuid
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Test

class BubbleMotionTest {
    private val composer = Rect(12f, 490f, 348f, 554f)
    private val destination = Rect(220f, 400f, 329f, 438f)

    @Test
    fun bothEndsConnectWithoutAnOvershootOrAWidthJump() {
        assertEquals(composer, flightBounds(composer, destination, -.25f))
        assertEquals(destination, flightBounds(composer, destination, 1.03f))
        var last = composer
        for (i in 1..100) {
            val box = flightBounds(composer, destination, i / 100f)
            assertTrue(
                box.left >= last.left && box.right <= last.right && box.bottom <= last.bottom
            )
            assertTrue(box.width >= destination.width && box.width <= last.width)
            last = box
        }
    }

    @Test
    fun followsTheLiveLandingAfterAnImeResize() {
        val raised = destination.translate(0f, -120f)
        assertEquals(raised, flightBounds(composer, raised, 1f))
        assertEquals(composer, flightBounds(composer, raised, 0f))
        val middle = flightBounds(composer, raised, .5f)
        assertTrue(middle.top in raised.top..composer.top)
    }

    @Test
    fun twoIdenticalMessagesHaveIndependentOrigins() {
        val m = BubbleMotion(null)
        m.composer = composer
        val first = m.tag(listOf(UIMessagePart.Text("相同"))).single().partId
        m.composer = destination
        val second = m.tag(listOf(UIMessagePart.Text("相同"))).single().partId
        assertNotEquals(first, second)
        assertEquals(composer, m.source(first)?.box)
        assertEquals(destination, m.source(second)?.box)
        m.launched(first)
        assertNull(m.source(first))
        assertNotNull(m.source(second))
        assertNull(BubbleMotion(null).source(second))
    }

    @Test
    fun stalledDeliveryDoesNotFlyFromAnObsoleteLocation() {
        var time = 1000L
        val m = BubbleMotion(null) { time }
        m.composer = composer
        val id = Uuid.random()
        val input = UIMessagePart.Text("文字", partId = id)
        assertEquals(input, m.tag(listOf(input)).single())
        time += 1050L
        assertNull(m.source(id))
        assertNull(m.source(null))
    }

    @Test
    fun oldHistoryAndStreamingUpdatesNeverReplay() {
        val old = Uuid.random()
        val m = BubbleMotion(old)
        val live = Uuid.random()
        assertFalse(m.newReply(old, 0))
        assertTrue(m.newReply(live, 0))
        m.landed(live, 0)
        assertFalse(m.newReply(live, 0))
        assertTrue(m.newReply(live, 1))
    }

    @Test
    fun burstStaggerIsBoundedAndDoesNotLeakAcrossTurns() {
        var ms = 1000L
        val m = BubbleMotion(null) { ms }
        val id = Uuid.random()
        assertEquals(0L, m.stagger(id))
        assertEquals(55L, m.stagger(id))
        repeat(20) { assertTrue(m.stagger(id) <= 165L) }
        ms += 500L
        assertEquals(0L, m.stagger(id))
        assertEquals(0L, m.stagger(Uuid.random()))
    }

    @Test
    fun aReplacedWaitIndicatorCannotClearTheNewAnchor() {
        val m = BubbleMotion(null)
        val old = Any()
        val live = Any()
        m.rememberWaiting(old, composer)
        m.rememberWaiting(live, destination)
        m.clearWaiting(old)
        assertEquals(destination, m.waitingOrigin())
        m.clearWaiting(live)
        assertNull(m.waitingOrigin())
    }
}
