package me.rerere.rikkahub.service

import me.rerere.rikkahub.data.model.availableContextTokens
import me.rerere.rikkahub.data.model.manualContextBudget
import me.rerere.rikkahub.data.model.parseContextBudget
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.asPermanentDeleteTombstone
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.toMessageNode
import org.junit.Assert.*
import kotlin.uuid.Uuid
import org.junit.Test

class HistoryPressureTest {
    @Test fun proactiveCheckpointPreservesWholeRecentTurnsAndAcceptsFreshTail() {
        val messages = (0 until 10).flatMap { listOf(UIMessage.user("u$it"), UIMessage.assistant("a$it")) }
        assertEquals(6, proactiveCompressionKeepRecent(messages))
        assertNull(proactiveCompressionKeepRecent(messages.take(6)))
        assertEquals(48_000, proactiveCompressionThreshold(64_000))
        assertEquals(56_000, proactiveCompressionThreshold(64_000, 8_000))
        assertEquals(32_000, proactiveCompressionThreshold(64_000, 32_000))
        assertEquals(8, proactiveCompressionKeepRecent(messages, 7))
        assertNull(proactiveCompressionKeepRecent(messages, 20))
        val source = Conversation.ofId(Uuid.random()).updateCurrentMessages(messages)
        val end = messages.size - requireNotNull(proactiveCompressionKeepRecent(messages))
        val appended = source.copy(messageNodes = source.messageNodes + UIMessage.user("new tail").toMessageNode())
        assertTrue(compressionPrefixMatches(source, appended, end))
        val modified = appended.copy(messageNodes = appended.messageNodes.toMutableList().also {
            it[1] = UIMessage.assistant("edited prefix").toMessageNode()
        })
        assertFalse(compressionPrefixMatches(source, modified, end))
        assertFalse(compressionPrefixMatches(source, source.copy(assistantId = Uuid.random()), end))
        assertFalse(compressionPrefixMatches(source, source.copy(messageNodes = source.messageNodes.take(end - 1)), end))
    }

    @Test fun zeroRetainsNoOldRawTurnsButFreshTailAndSourceGuardsRemain() {
        val checkpoint = UIMessage.user("previous summary").copy(isContextCheckpoint = true)
        val old = listOf(checkpoint, UIMessage.user("old user"), UIMessage.assistant("old reply"))
        assertEquals(0, proactiveCompressionKeepRecent(old, 0))
        assertNull(proactiveCompressionKeepRecent(listOf(checkpoint), 0))
        assertNull(proactiveCompressionKeepRecent(emptyList(), 0))
        assertNull(proactiveCompressionKeepRecent(listOf(checkpoint, UIMessage.user("deleted").asPermanentDeleteTombstone()), 0))
        val source = Conversation.ofId(Uuid.random()).updateCurrentMessages(old)
        val end = old.size - requireNotNull(proactiveCompressionKeepRecent(old, 0))
        val appended = source.copy(messageNodes = source.messageNodes + listOf(
            UIMessage.user("new question").toMessageNode(),
            UIMessage.assistant("new reply").toMessageNode(),
        ))
        assertEquals(old.size, end)
        assertTrue(compressionPrefixMatches(source, appended, end))
        assertEquals(2, appended.messageNodes.drop(end).size)
        assertFalse(compressionPrefixMatches(source, appended.copy(messageNodes = appended.messageNodes.toMutableList().also {
            it[1] = UIMessage.user("changed old source").toMessageNode()
        }), end))
    }

    @Test fun tombstonedLegacyCheckpointDoesNotHideSurvivingRawPrefix() {
        val history = (0 until 5).flatMap { listOf(UIMessage.user("u$it"), UIMessage.assistant("a$it")) }
        val deleted = UIMessage.user("old summary").copy(isContextCheckpoint = true).asPermanentDeleteTombstone()
        val withDeleted = history.take(6) + deleted + history.drop(6)
        val retained = requireNotNull(proactiveCompressionKeepRecent(withDeleted, 6))
        assertTrue(withDeleted.size - retained > 0)
        val layers = me.rerere.rikkahub.data.ai.ContextComposer.historyLayers(withDeleted, 3)
        assertFalse(layers.checkpoint.enabled)
        assertTrue(layers.recentRaw.items.flatMap { it.messages }.any { it.toText() == "u0" })
    }

    @Test fun queuedInputAndApprovalCannotTriggerCompression() {
        assertTrue(canAutoCompress(false, false, false))
        assertFalse(canAutoCompress(true, false, false))
        assertFalse(canAutoCompress(false, true, false))
        assertFalse(canAutoCompress(false, false, true))
        assertFalse(canAutoCompress(false, false, false, continuingTools = true))
        assertFalse(canAutoCompress(false, false, false, alreadyCompressed = true))
    }

    @Test fun explicit200kUsesTheReceiptInsteadOfEconomyOrRawToolSize() {
        val length = requireNotNull(parseContextBudget("200k"))
        assertEquals(200_000, length)
        val requested = requireNotNull(manualContextBudget(length, 48_000))
        val limit = availableContextTokens(requested, 1_000_000, 32_000)
        fun trigger(hot: Int, actual: Int?) = shouldCompressHistory(hot, actual, 100_000, 70_000, limit)

        assertFalse(trigger(100_000, 100_000))
        assertFalse(trigger(235_000, 100_000))
        assertFalse(trigger(230_000, 199_999))
        assertTrue(trigger(170_000, 200_000))
        assertFalse(trigger(800, 210_000))
        assertFalse(trigger(0, 210_000))
    }

    @Test fun manualSizeFallsBackToFreshHistoryOnlyWithoutAReceipt() {
        val manual = manualContextBudget(null, 200_000)
        assertEquals(200_000, manual)
        assertFalse(shouldCompressHistory(199_999, null, 100_000, 70_000, manual))
        assertFalse(shouldCompressHistory(100_000, 0, 100_000, 70_000, manual))
        assertTrue(shouldCompressHistory(200_000, null, 100_000, 70_000, manual))
        assertTrue(shouldCompressHistory(200_000, 0, null, 70_000, manual))
        assertNull(manualContextBudget(null, null))
        assertTrue(shouldCompressHistory(70_000, 60_000, 800_000, 70_000))
        assertTrue(shouldCompressHistory(12_000, 32_000, 800_000, 70_000, manualContextBudget(32_000, 200_000)))
    }

    @Test fun smallerModelPreservesOutputRoomAndUnknownWindowHonorsTheChoice() {
        val limit = availableContextTokens(200_000, 128_000, 8_000)
        assertEquals(120_000, limit)
        assertFalse(shouldCompressHistory(140_000, 102_400, 102_400, 70_000, limit))
        assertTrue(shouldCompressHistory(120_000, 120_000, 102_400, 70_000, limit))
        assertEquals(123_904, availableContextTokens(200_000, 128_000, null))
        assertEquals(7_000, availableContextTokens(200_000, 8_000, 0))
        assertEquals(1, availableContextTokens(200_000, 8_000, 8_000))
        assertEquals(200_000, availableContextTokens(200_000, 0, 8_000))
    }

    @Test fun precompressionRespectsTheActualTaskProfileCap() {
        val live = compressionContextLimit(64_000, 128_000, 8_192, 32_000)
        assertEquals(32_000, live)
        val proactive = proactiveCompressionThreshold(live, 8_000)
        assertEquals(24_000, proactive)
        assertFalse(shouldCompressHistory(20_000, 23_999, 100_000, 70_000, proactive))
        assertTrue(shouldCompressHistory(20_000, 24_000, 100_000, 70_000, proactive))
        assertEquals(120_000, compressionContextLimit(200_000, 128_000, 8_000, 150_000))
        assertEquals(64_000, compressionContextLimit(64_000, 128_000, 8_192, null))
    }

    @Test fun largePrefixAndShortDirectoryTurnDoNotLoop() {
        assertFalse(shouldCompressHistory(800, 85000, 80000, 70000))
        assertFalse(shouldCompressHistory(0, 105000, 80000, 70000))
        assertTrue(shouldCompressHistory(30000, 82000, 80000, 70000))
        assertTrue(shouldCompressHistory(71000, 72000, 200000, 70000))
    }
}
