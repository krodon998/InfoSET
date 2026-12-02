package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextComposerV2Test {
    @Test
    fun `budget order keeps current raw core project tools evidence checkpoint then summary`() {
        val current = item("current", ContextLayerKind.CURRENT_USER_MESSAGE, 10, required = true)
        val recent = item("recent", ContextLayerKind.RECENT_RAW, 10, priority = 950, required = true)
        val core = item("core", ContextLayerKind.CORE_IDENTITY, 10)
        val project = item("project", ContextLayerKind.PROJECT_CONTEXT, 10)
        val tool = item("tool", ContextLayerKind.TOOL_CONTRACT, 10)
        val raw = item("raw", ContextLayerKind.RETRIEVED_EVIDENCE, 10, priority = 780)
        val checkpoint = item("checkpoint", ContextLayerKind.CHECKPOINT, 10)
        val summary = item("summary", ContextLayerKind.LONG_TERM_MEMORY_SUMMARY, 10)

        val compiled = ContextComposer.compile(
            layers = listOf(
                layer(ContextLayerKind.CORE_IDENTITY, core),
                layer(ContextLayerKind.PROJECT_CONTEXT, project),
                layer(ContextLayerKind.LONG_TERM_MEMORY_SUMMARY, summary),
                layer(ContextLayerKind.RETRIEVED_EVIDENCE, raw),
                layer(ContextLayerKind.CHECKPOINT, checkpoint),
                layer(ContextLayerKind.RECENT_RAW, recent),
                layer(ContextLayerKind.TOOL_CONTRACT, tool),
                layer(ContextLayerKind.CURRENT_USER_MESSAGE, current),
            ),
            totalTokenBudget = 60,
        )

        assertEquals(setOf("current", "recent", "core", "project", "tool", "raw"), compiled.selectedItems.map { it.id }.toSet())
        assertEquals(setOf("checkpoint", "summary"), compiled.droppedCandidates.map { it.item.id }.toSet())
    }

    @Test
    fun `raw archive evidence wins over conflicting auxiliary summary`() {
        val raw = item("raw", ContextLayerKind.RETRIEVED_EVIDENCE, 20, priority = 800)
        val summary = item("summary", ContextLayerKind.LONG_TERM_MEMORY_SUMMARY, 20, priority = 550)
        val current = item("current", ContextLayerKind.CURRENT_USER_MESSAGE, 10, required = true)

        val compiled = ContextComposer.compile(
            listOf(
                layer(ContextLayerKind.LONG_TERM_MEMORY_SUMMARY, summary),
                layer(ContextLayerKind.RETRIEVED_EVIDENCE, raw),
                layer(ContextLayerKind.CURRENT_USER_MESSAGE, current),
            ),
            totalTokenBudget = 30,
        )

        assertTrue(compiled.selectedItems.any { it.id == "raw" })
        assertFalse(compiled.selectedItems.any { it.id == "summary" })
    }

    @Test
    fun `history keeps whole minimum turns and current turn under pressure`() {
        val checkpoint = UIMessage.user("derived checkpoint").copy(isContextCheckpoint = true)
        val messages = listOf(checkpoint) + (1..4).flatMap { turn ->
            listOf(UIMessage.user("u$turn"), UIMessage.assistant("a$turn"))
        }
        val history = ContextComposer.historyLayers(messages, minimumRecentTurns = 3)
        val compiled = ContextComposer.compile(
            listOf(history.checkpoint, history.recentRaw, history.currentUserMessage),
            totalTokenBudget = 1,
        )

        assertEquals(3, compiled.selectedItems.count { item ->
            item.messages.any { it.role == MessageRole.USER && !it.isContextCheckpoint }
        })
        assertTrue(compiled.selectedItems.any { it.layer == ContextLayerKind.CURRENT_USER_MESSAGE })
        assertTrue(compiled.droppedCandidates.any { it.item.layer == ContextLayerKind.CHECKPOINT })
    }

    @Test
    fun `layer sub budget reports stable candidate drops`() {
        val recall = ContextLayer(
            kind = ContextLayerKind.RETRIEVED_EVIDENCE,
            source = "archive",
            selectionReason = "test",
            tokenBudget = 20,
            items = listOf(
                item("high", ContextLayerKind.RETRIEVED_EVIDENCE, 20, priority = 800, relevance = 0.9f),
                item("low", ContextLayerKind.RETRIEVED_EVIDENCE, 20, priority = 700, relevance = 0.2f),
            ),
        )

        val first = ContextComposer.compile(listOf(recall), 100)
        val second = ContextComposer.compile(listOf(recall), 100)

        assertEquals(listOf("high"), first.selectedItems.map { it.id })
        assertEquals(first.selectedItems.map { it.id }, second.selectedItems.map { it.id })
        assertEquals("layer_token_budget", first.droppedCandidates.single().reason)
    }

    private fun item(
        id: String,
        kind: ContextLayerKind,
        tokens: Int,
        priority: Int = kind.retentionPriority,
        relevance: Float? = null,
        required: Boolean = false,
    ) = ContextComposer.item(
        id = id,
        layer = kind,
        contentKind = if (kind == ContextLayerKind.RETRIEVED_EVIDENCE) ContextContentKind.RAW else ContextContentKind.RULE,
        source = "test",
        selectionReason = "test",
        provenance = ContextProvenance("test", id),
        messages = listOf(UIMessage.system(id)),
        estimatedTokens = tokens,
        priority = priority,
        relevance = relevance,
        required = required,
    )

    private fun layer(kind: ContextLayerKind, vararg items: ContextItem) = ContextLayer(
        kind = kind,
        source = "test",
        selectionReason = "test",
        items = items.toList(),
    )
}

class ContextProviderAdapterTest {
    @Test
    fun `all providers receive one identical compiled system prefix`() {
        val compiled = ContextComposer.compile(
            layers = listOf(
                ContextLayer(
                    kind = ContextLayerKind.CORE_IDENTITY,
                    source = "assistant",
                    selectionReason = "test",
                    items = listOf(systemItem("core", ContextLayerKind.CORE_IDENTITY, "core identity")),
                ),
                ContextLayer(
                    kind = ContextLayerKind.RETRIEVED_EVIDENCE,
                    source = "archive",
                    selectionReason = "test",
                    items = listOf(systemItem("raw", ContextLayerKind.RETRIEVED_EVIDENCE, "verbatim old chat")),
                ),
                ContextLayer(
                    kind = ContextLayerKind.CURRENT_USER_MESSAGE,
                    source = "current",
                    selectionReason = "test",
                    items = listOf(
                        ContextComposer.item(
                            id = "current",
                            layer = ContextLayerKind.CURRENT_USER_MESSAGE,
                            contentKind = ContextContentKind.RAW,
                            source = "current",
                            selectionReason = "test",
                            provenance = ContextProvenance("chat", "current"),
                            messages = listOf(UIMessage.user("question")),
                            required = true,
                        )
                    ),
                ),
            ),
            totalTokenBudget = 1_000,
        )
        val providers = listOf(
            ProviderSetting.OpenAI(name = "GPT", useResponseApi = true),
            ProviderSetting.OpenAI(name = "DeepSeek", baseUrl = "https://api.deepseek.com/v1"),
            ProviderSetting.Claude(),
            ProviderSetting.Google(),
        )

        val projections = providers.map { ContextProviderAdapter.project(compiled, it) }
        assertTrue(projections.all { projection -> projection.messages.count { it.role == MessageRole.SYSTEM } == 1 })
        assertEquals(1, projections.map { it.messages.first().toText() }.distinct().size)
        assertTrue(projections.all { it.messages.last().toText() == "question" })
        assertEquals("instructions", projections[0].mappings["core"])
        assertEquals("messages[0].system", projections[1].mappings["core"])
        assertEquals("system", projections[2].mappings["core"])
        assertEquals("systemInstruction", projections[3].mappings["core"])
    }

    private fun systemItem(id: String, layer: ContextLayerKind, text: String) = ContextComposer.item(
        id = id,
        layer = layer,
        contentKind = ContextContentKind.RULE,
        source = "test",
        selectionReason = "test",
        provenance = ContextProvenance("test", id),
        messages = listOf(UIMessage.system(text)),
    )
}
