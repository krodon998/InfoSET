package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.InjectionPosition
import org.junit.Assert.*
import org.junit.Test

class ContextTransportTest {
    private val responses = ProviderSetting.OpenAI(useResponseApi = true)

    private fun row(
        id: String,
        role: ContextSlotRole = ContextSlotRole.DEVELOPER,
        point: ContextInsertionPoint? = null,
        layer: ContextLayerKind = ContextLayerKind.CUSTOM_PROMPT,
        source: String = "context_slot",
        content: String = id,
    ) = ContextComposer.item(
        id = id,
        layer = layer,
        source = source,
        contentKind = ContextContentKind.RULE,
        mappedRole = role,
        insertionPoint = point,
        selectionReason = "fixture",
        messages = listOf(UIMessage.system(content)),
        provenance = ContextProvenance(source, id),
    )

    private fun compile(vararg inputs: ContextItem): CompiledContext =
        ContextComposer.compile(inputs.groupBy { it.layer }.map { (kind, rows) ->
            ContextLayer(kind, "test", selectionReason = "test", items = rows)
        }, totalTokenBudget = 4_000)

    @Test fun legacyRoleAndPositionMatchTheWorkbenchBeforeTheFirstSave() {
        assertEquals(ContextSlotRole.USER, MessageRole.USER.toContextSlotRole())
        assertEquals(ContextSlotRole.ASSISTANT, MessageRole.ASSISTANT.toContextSlotRole())
        assertEquals(ContextSlotRole.SYSTEM, MessageRole.SYSTEM.toContextSlotRole())
        assertEquals(ContextSlotRole.USER, MessageRole.TOOL.toContextSlotRole())
        assertEquals(ContextInsertionPoint.BEFORE_CURRENT_USER, InjectionPosition.BOTTOM_OF_CHAT.toContextInsertionPoint())
        assertEquals(ContextInsertionPoint.BEFORE_RECENT, InjectionPosition.TOP_OF_CHAT.toContextInsertionPoint())
        assertEquals(ContextInsertionPoint.BEFORE_MESSAGE_DEPTH, InjectionPosition.AT_DEPTH.toContextInsertionPoint())
    }

    @Test fun matchingWordsDoNotMoveEvidenceIntoADeveloperRuleOrEraseThatRule() {
        val system = row("base", ContextSlotRole.SYSTEM, layer = ContextLayerKind.CORE_IDENTITY)
        val rule = row("rule", layer = ContextLayerKind.PROJECT_CONTEXT, source = "project_instructions", content = "mode = quiet")
        val file = row("file", layer = ContextLayerKind.PROJECT_CONTEXT, source = "workspace_file", content = "mode = loud")
            .copy(contentKind = ContextContentKind.RAW, priority = 10_000, sourceTimestamp = 123L)
        val memory = row("preferences", layer = ContextLayerKind.STYLE_PROFILE, source = "memory_file", content = "mode = quiet")
            .copy(contentKind = ContextContentKind.SUMMARY)
        val compiled = compile(system, file, rule, memory)
        val projection = ContextProviderAdapter.project(compiled, responses)
        assertEquals("instructions", projection.mappings["base"])
        assertEquals("input · developer", projection.mappings["rule"])
        assertEquals("input · user", projection.mappings["file"])
        assertEquals("input · user", projection.mappings["preferences"])
        val legacy = ContextProviderAdapter.project(compiled, ProviderSetting.Google())
        val snapshots = compiled.toSnapshots(legacy.mappings).flatMap { it.items }
        val original = snapshots.single { it.id == "rule" }
        assertEquals("DEVELOPER", original.mappedRole)
        assertTrue(original.providerTarget.orEmpty().contains("degraded"))
        assertEquals("project_instructions", original.provenance.sourceType)
        assertEquals("", snapshots.single { it.id == "file" }.content)
    }

    @Test fun toolAndRuntimeAnchorsSurviveRoleProjection() {
        val result = ContextProviderAdapter.project(compile(
            row("after-runtime", point = ContextInsertionPoint.AFTER_RUNTIME),
            row("after-tool", point = ContextInsertionPoint.AFTER_TOOL_CONTRACT),
            row("before-runtime", point = ContextInsertionPoint.BEFORE_RUNTIME),
            row("before-tool", ContextSlotRole.USER, ContextInsertionPoint.BEFORE_TOOL_CONTRACT),
            row("base", layer = ContextLayerKind.CORE_IDENTITY),
            row("tool", layer = ContextLayerKind.TOOL_CONTRACT),
            row("runtime", layer = ContextLayerKind.RUNTIME_STATE),
        ), responses)
        assertEquals(
            listOf("base", "before-tool", "tool", "after-tool", "before-runtime", "runtime", "after-runtime"),
            result.messages.map { it.toText() },
        )
        assertEquals("input · developer", result.mappings["after-runtime"])
        assertEquals("input · user", result.mappings["before-tool"])
    }

    @Test fun insertingTwoDepthsUsesTheOriginalTranscript() {
        val raw = ContextComposer.historyLayers(listOf(UIMessage.user("earlier"), UIMessage.assistant("answer"),
            UIMessage.user("old"), UIMessage.assistant("reply"), UIMessage.user("now")), 3)
        val slots = listOf(
            row("first", point = ContextInsertionPoint.BEFORE_MESSAGE_DEPTH).copy(depth = 1),
            row("second", point = ContextInsertionPoint.BEFORE_MESSAGE_DEPTH).copy(depth = 3),
        )
        val result = ContextProviderAdapter.project(ContextComposer.compile(
            listOf(ContextLayer(ContextLayerKind.CUSTOM_PROMPT, "mode", selectionReason = "test", items = slots),
                raw.recentRaw, raw.currentUserMessage), 4000), responses)
        assertEquals(listOf("earlier", "answer", "second", "old", "reply", "first", "now"),
            result.messages.map { it.toText() })
    }

    @Test fun untargetedActivationRequiresAnActualProjectModeOrTool() {
        val env = ContextSlotEnvironment("a", "c", null, emptySet(), "p", "m", emptySet(), false)
        for (kind in listOf(ContextActivationKind.CURRENT_PROJECT, ContextActivationKind.CURRENT_MODE,
            ContextActivationKind.TOOL_ACTIVE)) {
            val slot = ContextSlot(id = "optional", activationCondition = ContextActivationCondition(kind))
            val config = ContextConfiguration(slots = listOf(slot))
            assertFalse(config.effectiveSlots(env).any { it.id == slot.id })
            assertTrue(config.effectiveSlots(env.copy(projectId = "A", modeIds = setOf("write"),
                activeToolNames = setOf("search"))).any { it.id == slot.id })
        }
    }

    @Test fun onceRuleSurvivesRetriesInItsTurnButNotTheNextRequestOrForcedReload() {
        val slot = ContextSlot(id = "once", scope = ContextSlotScope(once = true))
        val start = ContextConfiguration(slots = listOf(slot))
        val consumed = start.copy(slots = listOf(slot.copy(enabled = false, scope = ContextSlotScope())))
        assertSame(start, start.forRequest(consumed))
        assertSame(consumed, consumed.forRequest(consumed))
        val reload = consumed.copy(reloadGeneration = 1)
        assertSame(reload, start.forRequest(reload))
    }
}
