package me.rerere.rikkahub.data.ai

import me.rerere.ai.ui.UIMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveRawRecallEngineTest {
    @Test
    fun `ordinary chat and project archives never cross scopes`() {
        assertTrue(ArchiveRawRecallEngine.sameProjectScope(null, null))
        assertTrue(ArchiveRawRecallEngine.sameProjectScope("infoset", "infoset"))
        assertFalse(ArchiveRawRecallEngine.sameProjectScope(null, "infoset"))
        assertFalse(ArchiveRawRecallEngine.sameProjectScope("infoset", null))
        assertFalse(ArchiveRawRecallEngine.sameProjectScope("infoset", "other"))
    }

    @Test
    fun `mechanical queries are stable bounded and generation free`() {
        val first = ArchiveRawRecallEngine.recallQueries("我们上次讨论的 Context Composer，原文是什么？")
        val second = ArchiveRawRecallEngine.recallQueries("我们上次讨论的 Context Composer，原文是什么？")

        assertEquals(first, second)
        assertTrue(first.isNotEmpty())
        assertTrue(first.size <= 3)
    }

    @Test
    fun `selected branch and exact lexical evidence improve rank`() {
        val strong = ArchiveRawRecallEngine.archiveRelevance(
            query = "Context Composer",
            rawText = "Context Composer uses the archive excerpt.",
            rank = 0,
            selectedBranch = true,
        )
        val weak = ArchiveRawRecallEngine.archiveRelevance(
            query = "Context Composer",
            rawText = "unrelated",
            rank = 12,
            selectedBranch = false,
        )

        assertTrue(strong > weak)
    }

    @Test
    fun `checkpoint leaves early archive messages eligible for raw recall`() {
        val early = UIMessage.user("early original")
        val checkpoint = UIMessage.user("derived summary").copy(isContextCheckpoint = true)
        val current = UIMessage.user("ask for early original")

        val excluded = listOf(early, checkpoint, current).hotHistoryMessageIds()

        assertFalse(early.id.toString() in excluded)
        assertTrue(checkpoint.id.toString() in excluded)
        assertTrue(current.id.toString() in excluded)
    }
}
