package me.rerere.rikkahub.data.ai

import me.rerere.ai.ui.UIMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextSnapshotsTest {
    @Test
    fun `inspector snapshot explains selected and budget dropped evidence without copying raw text`() {
        val selected = archiveItem("selected", "raw secret selected", 20, 0.9f)
        val dropped = archiveItem("dropped", "raw secret dropped", 20, 0.2f)
        val compiled = ContextComposer.compile(
            layers = listOf(
                ContextLayer(
                    kind = ContextLayerKind.RETRIEVED_EVIDENCE,
                    source = "archive",
                    selectionReason = "mechanical recall",
                    tokenBudget = 20,
                    items = listOf(selected, dropped),
                )
            ),
            totalTokenBudget = 100,
        )

        val snapshot = compiled.toSnapshots(mapOf(selected.id to "instructions")).single()
        assertEquals("mechanical recall", snapshot.selectionReason)
        assertEquals("instructions", snapshot.items.single().providerTarget)
        assertEquals("layer_token_budget", snapshot.droppedCandidates.single().reason)
        val rendered = snapshot.toString()
        assertTrue(rendered.contains("conversation-1"))
        assertFalse(rendered.contains("raw secret"))
    }

    private fun archiveItem(id: String, text: String, tokens: Int, relevance: Float) = ContextComposer.item(
        id = id,
        layer = ContextLayerKind.RETRIEVED_EVIDENCE,
        contentKind = ContextContentKind.RAW,
        source = "conversation_archive_fts",
        selectionReason = "verbatim archive",
        provenance = ContextProvenance(
            sourceType = "conversation_archive",
            sourceId = id,
            conversationId = "conversation-1",
            nodeId = "node-1",
            messageId = id,
        ),
        messages = listOf(UIMessage.system(text)),
        estimatedTokens = tokens,
        relevance = relevance,
        priority = 700 + (relevance * 100).toInt(),
    )
}
