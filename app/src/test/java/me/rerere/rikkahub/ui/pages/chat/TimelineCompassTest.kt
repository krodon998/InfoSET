package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.ui.pages.software.visual.DayPalette
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class TimelineCompassTest {
    @Test
    fun explicitReaderNavigationSurvivesAnEntireScrollBetweenLayoutSamples() {
        val position = ReadingPosition()
        assertFalse(position.hasReaderIntent())
        position.beginReaderScroll()
        assertTrue(position.hasReaderIntent())
        position.recordReaderIntent()
        assertTrue(position.hasReaderIntent())
        position.endReaderScroll()
        assertTrue(position.hasReaderIntent())
        position.recordReaderIntent()
        assertFalse(position.hasReaderIntent())
    }

    @Test
    fun recreatedHostRetainsTheReadingIdSourceAndOffsetButNotTheIntent() {
        val handle = androidx.lifecycle.SavedStateHandle()
        val chat = Uuid.random()
        val source = Uuid.random().toString()
        val target = Uuid.random().toString()
        val previous = ChatBranchDrafts(handle).positionFor(chat, true)
        previous.record(target, source, 39, 335)
        val host = ChatBranchDrafts(handle)
        val recovered = host.positionFor(chat, true)
        assertTrue(recovered.recorded)
        assertEquals(target, recovered.message)
        assertEquals(source, recovered.source)
        assertEquals(39, recovered.offset)
        assertEquals(335, recovered.viewportY)
        assertFalse(recovered.hasReaderIntent())
        assertFalse(host.positionFor(chat, false).recorded)
        recovered.record(null, null, 0)
        val tail = ChatBranchDrafts(handle).positionFor(chat, true)
        assertTrue(tail.recorded)
        assertNull(tail.message)
    }

    @Test
    fun physicalReadingAnchorSurvivesContentOriginMovingByOneRow() {
        val savedY = readingViewportY(-15, -350)
        assertEquals(335, savedY)
        // Restoring only the old 15px offset at the new padded origin
        // would put the saved row at 207px, a visible one-row jump.
        assertEquals(207, readingViewportY(-15, -222))
        val request = readingScrollOffset(15, savedY, -222)
        assertEquals(-113, request)
        assertEquals(savedY, readingViewportY(-request, -222))
        assertEquals(15, readingScrollOffset(15, null, -222))
    }

    @Test
    fun restoreFollowsTheOriginalWindowAcrossPrependAndEqualSizeRefresh() {
        val chat = Uuid.random()
        val source = Uuid.random()
        val page = List(64) { MessageNode.of(UIMessage.user("row $it")).copy(sourceConversationId = source) }
        val other = page.map { it.copy(id = Uuid.random(), sourceConversationId = chat) }
        val message = page[20].currentMessage.id
        fun locate(rows: List<MessageNode>) = timelineAnchorIndex(chat, source, message, rows, other)

        assertEquals(20, locate(page))
        assertEquals(84, locate(other + page))
        assertEquals(-1, locate(other))
        assertEquals(20, timelineAnchorIndex(chat, chat, message, emptyList(), other))
    }

    @Test
    fun reflowOfTheLastBubbleKeepsTheTailButManualReadingDoesNotMove() {
        assertTrue(shouldRepinTimeline(false, 9, 208, 9, 208))
        assertTrue(shouldRepinTimeline(true, 64, 7, 1, 20))
        assertFalse(shouldRepinTimeline(false, 9, 208, 9, 180))
        assertFalse(shouldRepinTimeline(false, 9, 208, 3, 500))
        // Old tail begins at 58; after prepending 64 rows it begins at 122.
        // The new first index 90 is numerically larger but the reader moved back.
        assertFalse(shouldRepinTimeline(true, 58, 12, 90, 0, relocatedParkedIndex = 122))
        assertFalse(shouldRepinTimeline(true, 58, 12, 122, 5, relocatedParkedIndex = 122))
        assertTrue(shouldRepinTimeline(true, 58, 12, 122, 12, relocatedParkedIndex = 122))
    }

    @Test
    fun slowDragsAndTinyReversalsStayQuietEvenOverRowsOfDifferentHeights() {
        val speed = TimelineFlick()
        repeat(140) { assertFalse(speed.drag(-4f, 10L * it)) }
        repeat(160) { assertFalse(speed.drag(if (it % 2 == 0) 6f else -6f, 1500L + 8L * it)) }
        assertFalse(speed.drag(Float.NaN, 2900L))
        assertFalse(speed.drag(0f, 2950L))
    }

    @Test
    fun firstFastSwipeTriggersInBothDirectionsAtDifferentRefreshRates() {
        for (frame in listOf(7L, 8L, 11L, 16L, 20L)) {
            for (sign in listOf(-1, 1)) {
                val speed = TimelineFlick()
                assertTrue((1..4).any { speed.drag(sign * frame * 1.7f, frame * it) })
            }
        }
        val speed = TimelineFlick()
        assertTrue(speed.drag(58f, 1200L))
        assertFalse(speed.drag(4f, 3000L))
    }

    @Test
    fun followsTheLiveChatIncludingPureBlackAndDaytimeRestoration() {
        assertSame(DayPalette, jumpPalette(false, Color.White))
        assertSame(NightPalette, jumpPalette(true, Color.White))
        assertSame(NightPalette, jumpPalette(false, Color.Black))
        assertSame(NightPalette, jumpPalette(true, NightPalette.base))
        assertSame(DayPalette, jumpPalette(false, DayPalette.base))
    }

    @Test
    fun fourButtonVariantKeepsReadableCustomSurfacesAndRejectsLowContrastOnes() {
        for (p in listOf(DayPalette, NightPalette)) {
            assertEquals(p.base.copy(alpha = p.jumpTint), p.jumpButton(p.base))
            for (surface in listOf(Color.Black, Color.Gray, Color.White)) {
                val button = p.jumpButton(surface)
                for (background in listOf(Color.Black, Color.White)) {
                    val a = p.ink.luminance()
                    val b = button.compositeOver(background).luminance()
                    assertTrue((maxOf(a, b) + .05f) / (minOf(a, b) + .05f) >= 4.5f)
                }
            }
        }
    }

    @Test
    fun bothChevronStatesStayLegibleEvenOverOppositeColorMessages() {
        for (p in listOf(DayPalette, NightPalette)) {
            assertTrue(p.railTint < .32f)
            assertEquals(p.jumpTint, p.railTint + (1f - p.railTint) * p.arrowBacking, .001f)
            // Worst-case bounds of the glass directly beneath the arrows.
            val top = if (p.night) Color(0xFF16203A) else Color.White
            val foot = if (p.night) Color(0xFF0B1124) else Color(0xFFF2F5FC)
            val rail = listOf(top.copy(alpha = p.jumpTint + .08f), foot.copy(alpha = p.jumpTint))
            for (back in listOf(Color.Black, Color.White)) {
                for (color in rail) {
                    for (enabled in listOf(true, false)) {
                        val arrow = p.jumpArrow(enabled)
                        val circle = arrow.copy(alpha = if (enabled) .075f else .035f)
                        val glass = circle.compositeOver(color.compositeOver(back))
                        val a = arrow.compositeOver(glass).luminance()
                        val b = glass.luminance()
                        val ratio = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
                        assertTrue(
                            "night=${p.night} enabled=$enabled contrast=$ratio",
                            ratio >= if (enabled) 4.5f else 3f,
                        )
                    }
                }
            }
        }
    }
}
