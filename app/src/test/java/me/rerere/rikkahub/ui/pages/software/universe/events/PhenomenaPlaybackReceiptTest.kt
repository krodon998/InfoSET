package me.rerere.rikkahub.ui.pages.software.universe.events

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhenomenaPlaybackReceiptTest {
    @Test
    fun timeAloneAndSkippedAnimationCannotComplete() {
        val receipt = PhenomenaPlaybackReceipt()
        receipt.begin("event")
        assertFalse(receipt.acknowledged("event", 0f))
        receipt.painted("event", 1f)
        assertFalse(receipt.completed("event"))
        receipt.begin("event")
        receipt.painted("event", 0f)
        receipt.painted("event", .4f)
        assertFalse(receipt.completed("event"))
        receipt.painted("event", 1f)
        assertTrue(receipt.completed("event"))
    }

    @Test
    fun interruptedAndStaleDrawCannotSpendAPlaybackSlot() {
        val receipt = PhenomenaPlaybackReceipt()
        receipt.begin("old")
        receipt.painted("old", .5f)
        receipt.cancel()
        receipt.painted("old", 1f)
        assertFalse(receipt.completed("old"))
        receipt.begin("new")
        receipt.painted("old", 1f)
        assertFalse(receipt.acknowledged("new", 0f))
        receipt.painted("new", .5f)
        receipt.painted("new", 1f)
        assertTrue(receipt.completed("new"))
    }
}
