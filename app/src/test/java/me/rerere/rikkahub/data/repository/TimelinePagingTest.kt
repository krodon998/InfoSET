package me.rerere.rikkahub.data.repository

import org.junit.Assert.assertEquals
import org.junit.Test

class TimelinePagingTest {
    @Test fun refreshAfterATinyAppendFillsTheViewportFromBeforeTheNewMessages() {
        // [136..199] has just received [200..202]. The previous key was 200, so
        // Room invalidation replaced all visible history with only three rows.
        val anchor = TimelinePaging.refreshKey(136, 66, 200, 3, terminal = true)
        assertEquals(202, anchor)
        assertEquals(139, TimelinePaging.refreshStart(203, anchor, 64))
        assertEquals(139, TimelinePaging.refreshStart(203, 200, 64))
    }

    @Test fun repeatedSingleMessageSavesRetainACompleteLatestPage() {
        var start = TimelinePaging.refreshStart(200, null, 64)
        for (count in 201..600) {
            val anchor = TimelinePaging.refreshKey(start, 63, start, 64, terminal = true)
            start = TimelinePaging.refreshStart(count, anchor, 64)
            assertEquals(count - 64, start)
            assertEquals(start, TimelinePaging.refreshStart(count, anchor, 64))
        }
    }

    @Test fun explicitHistoryAndEarlierPagesStayAtTheirOwnOffsets() {
        val key = TimelinePaging.refreshKey(8, 90, 72, 64, terminal = false)
        assertEquals(72, key)
        assertEquals(72, TimelinePaging.refreshStart(205, key, 64))
        assertEquals(0, TimelinePaging.refreshStart(205, 0, 64))
        // A bulk import cannot push the last viewed message past the new page start.
        val last = TimelinePaging.refreshKey(8, 142, 136, 64, terminal = true)
        assertEquals(150, TimelinePaging.refreshStart(500, last, 64))
    }

    @Test fun theLastShortPrependUsesTheActualBoundaryAcrossAppendsAndDeletes() {
        val history = generateSequence(136) { TimelinePaging.olderRange(it, 64).first }
            .takeWhile { it > 0 }
            .map { TimelinePaging.olderRange(it, 64) }.toList()
        assertEquals(listOf(72..135, 8..71, 0..7), history)
        assertEquals((0..135).toList(), history.asReversed().flatten())
        assertEquals(0..8, TimelinePaging.olderRange(9, 64))
        assertEquals(0..63, TimelinePaging.olderRange(64, 64))
    }

    @Test fun emptyShortOrShrinkingTimelinesCannotBeReplacedByAnEmptyTail() {
        for (count in 0..64) {
            assertEquals(0, TimelinePaging.refreshStart(count, 200, 64))
            assertEquals(0, TimelinePaging.refreshStart(count, null, 64))
        }
        assertEquals(6, TimelinePaging.refreshStart(70, 200, 64))
    }
}
