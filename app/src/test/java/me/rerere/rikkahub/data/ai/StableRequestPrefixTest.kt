package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.MessageLifecycleState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withLifecycleState
import me.rerere.rikkahub.data.ai.prompts.MemoryOverview
import me.rerere.rikkahub.data.ai.tools.toolDirectoryTool
import org.junit.Assert.*
import org.junit.Test

class StableRequestPrefixTest {
    private val provider = ProviderSetting.OpenAI(useResponseApi = true, baseUrl = "https://api.openai.com/v1")
    private val summaries = defaultContextSlots().single { it.id == "memory_summary" }
    private val profile = defaultContextSlots().single { it.id == "user_profile" }

    private fun layer(kind: ContextLayerKind, id: String, text: String, source: String = "fixture") =
        ContextLayer(kind, source, selectionReason = "fixture", items = listOf(
            ContextComposer.item(id, kind, ContextContentKind.SUMMARY, source, "fixture",
                ContextProvenance(source, id), listOf(UIMessage.system(text))),
        ))

    private val identity = layer(ContextLayerKind.CORE_IDENTITY, "identity", "Stable identity")
    private val oldUser = UIMessage.user("Previous question")
    private val oldAssistant = UIMessage.assistant("Previous reply")
    private val prior = listOf(oldUser, oldAssistant)

    private fun projection(overview: MemoryOverview?, wake: String, query: String, includeProfile: Boolean,
        slot: ContextSlot? = summaries, decision: String? = "standing decision") : Pair<CompiledContext, ProviderContextProjection> {
        val history = ContextComposer.historyLayers(prior + UIMessage.user(query), minimumRecentTurns = 2)
        val memory = memorySummaryForRequest(decision, overview, wake, "assistant", "library", slot)
        val userProfile = layer(ContextLayerKind.USER_PROFILE, "p", "Optional profile", "memory_file")
            .let { layer -> layer.copy(enabled = includeProfile, items = layer.items.map { it.defaultDynamicEvidence(profile) }) }
            .withSlot(profile)
        val compiled = ContextComposer.compile(listOf(identity, userProfile, memory, history.checkpoint,
            history.recentRaw, history.currentUserMessage), 8000)
        return compiled to ContextProviderAdapter.project(compiled, provider)
    }

    @Test fun ordinaryQueryAndQuietQueryHaveSamePrefixThroughPrimaryRawHistory() {
        val (a, first) = projection(MemoryOverview("Relevant overview", "Relevant index"), "Wake note 1", "request A", true)
        val (_, second) = projection(null, "", "ok", false)
        val firstText = first.messages.map(UIMessage::toText)
        val secondText = second.messages.map(UIMessage::toText)
        assertEquals(firstText.take(4), secondText.take(4))
        assertEquals("Stable identity", firstText[0])
        assertTrue(firstText[1].contains("standing decision"))
        assertEquals(listOf("Previous question", "Previous reply"), firstText.subList(2, 4))
        assertEquals("request A", firstText.last())
        for (body in listOf("Relevant overview", "Relevant index", "Wake note 1", "Optional profile")) {
            assertTrue(body, firstText.indexOf(body) > 3)
        }
        a.selectedItems.filter { it.id.startsWith("memory-") || it.id == "p" }.forEach {
            assertEquals(ContextInsertionPoint.AFTER_RECENT, it.insertionPoint)
            assertEquals(ContextCachePolicy.NO_CACHE, it.cachePolicy)
            assertTrue(it.implicitNoCache)
            assertEquals(ContextSlotRole.USER, it.authority())
        }
        assertTrue(first.messages.flatMap { it.parts }.filterIsInstance<UIMessagePart.Text>()
            .all { it.promptCacheDirective == null }) // implicit tail policy is not opt-in
    }

    @Test fun directoryTaskHintsFollowRawHistoryWithoutChangingDeveloperAuthority() {
        val model = Model(modelId = "fixture")
        val directory = toolDirectoryTool(listOf(Tool("historical_import_github", "history") { emptyList() }), model)
        val toolSlot = defaultContextSlots().single { it.id == "tool_contract" }
        val stablePrompt = directory.systemPrompt(model, emptyList())
        val migration = "从 GitHub 导入生活信"
        fun projected(query: String, slot: ContextSlot = toolSlot): List<UIMessage> {
            val messages = prior + UIMessage.user(query)
            val history = ContextComposer.historyLayers(messages, minimumRecentTurns = 2)
            val tool = layer(ContextLayerKind.TOOL_CONTRACT, "directory", directory.systemPrompt(model, messages))
                .let { it.copy(items = it.items + listOfNotNull(directory.workflowContextItem(messages, slot, 1))) }
                .withSlot(slot)
            val compiled = ContextComposer.compile(listOf(identity, tool, history.checkpoint,
                history.recentRaw, history.currentUserMessage), 8000)
            return ContextProviderAdapter.project(compiled, provider).messages
        }
        val a = projected("current")
        val b = projected(migration)
        assertEquals(listOf("Stable identity", stablePrompt, "Previous question", "Previous reply"), a.dropLast(1).map(UIMessage::toText))
        assertEquals(a.dropLast(1).map(UIMessage::toText), b.take(4).map(UIMessage::toText))
        assertTrue(a[1].developerInstruction)
        assertTrue(b[4].developerInstruction)
        assertTrue("monthly_life_letters" in b[4].toText())
        assertEquals(migration, b.last().toText())

        val custom = projected(migration, toolSlot.copy(version = 2,
            insertionPoint = ContextInsertionPoint.BEFORE_RECENT))
        assertTrue(custom.indexOfFirst { "monthly_life_letters" in it.toText() && it.developerInstruction }
            in 0 until custom.indexOfFirst { it.id == oldUser.id })
        val disabled = projected(migration, toolSlot.copy(enabled = false))
        assertFalse(disabled.any { it.developerInstruction || "monthly_life_letters" in it.toText() })
    }

    @Test fun explicitSlotPlacementAndCacheChoiceRemainAuthorityBound() {
        val slot = summaries.copy(version = 2, insertionPoint = ContextInsertionPoint.BEFORE_RECENT,
            cachePolicy = ContextCachePolicy.TTL_12H, role = ContextSlotRole.DEVELOPER)
        val (compiled, projected) = projection(MemoryOverview("Overview", "Index"), "Wake", "request", false, slot)
        val entries = compiled.selectedItems.filter { it.layer == ContextLayerKind.LONG_TERM_MEMORY_SUMMARY }
        assertTrue(entries.all { it.insertionPoint == ContextInsertionPoint.BEFORE_RECENT &&
            it.cachePolicy == ContextCachePolicy.TTL_12H && !it.implicitNoCache && it.authority() == ContextSlotRole.USER })
        assertTrue(projected.messages.any { it.parts.any { part ->
            part is UIMessagePart.Text && part.promptCacheDirective != null
        } })
    }

    @Test fun revokedDecisionOrSlotIsNotRetainedToPreserveCache() {
        val (_, noLedger) = projection(MemoryOverview("Overview", "Index"), "", "request", false, decision = null)
        assertFalse(noLedger.messages.any { "standing decision" in it.toText() })
        val (_, disabled) = projection(MemoryOverview("Overview", "Index"), "Wake", "request", false,
            summaries.copy(enabled = false))
        assertFalse(disabled.messages.any { "standing decision" in it.toText() || it.toText() in setOf("Overview", "Index", "Wake") })
    }

    @Test fun previousPrimarySplitReplyAndToolRemainExactUnderBudgetPressure() {
        val answer = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(
            UIMessagePart.Text("First part remembered"),
            UIMessagePart.Tool("call-fixture", "neutral_tool", "{}",
                output = listOf(UIMessagePart.Text("verified result"))),
            UIMessagePart.Text("Second part remembered"),
        ))
        val history = ContextComposer.historyLayers(listOf(UIMessage.user("much older"),
            UIMessage.assistant("older text"), oldUser, answer, UIMessage.user("put the preceding words in my shelf")),
            minimumRecentTurns = 6)
        val compiled = ContextComposer.compile(listOf(history.checkpoint, history.recentRaw, history.currentUserMessage), 1)
        val request = ContextProviderAdapter.project(compiled, provider).messages
        assertEquals(answer.parts, request.single { it.id == answer.id }.parts)
        // A disabled recent-raw slot is explicitly visible as a dropped layer, not a silent compression.
        val absent = ContextComposer.compile(listOf(history.recentRaw.withSlot(
            defaultContextSlots().single { it.id == "recent_raw" }.copy(enabled = false)), history.currentUserMessage), 8000)
        assertTrue(absent.droppedCandidates.any { it.reason == "layer_disabled" && it.item.messages.any { msg -> msg.id == answer.id } })
    }

    @Test fun deletedCheckpointNeverCutsStillVisibleRawHistory() {
        val deleted = UIMessage.user("").copy(isContextCheckpoint = true).withLifecycleState(MessageLifecycleState.DELETED)
        val rows = prior + deleted + UIMessage.user("continue")
        val clean = rows.withContinuationHint()
        assertEquals(prior + rows.last(), clean)
        val history = ContextComposer.historyLayers(rows, 2)
        assertFalse(history.checkpoint.enabled)
        assertEquals(prior, history.recentRaw.items.single().messages)
    }
}
