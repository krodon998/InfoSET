package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.PromptCacheDirective
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Test

class ContextCachePolicyTest {
    private fun layer(
        kind: ContextLayerKind,
        policy: ContextCachePolicy = ContextCachePolicy.FOLLOW_PROVIDER,
        provenance: String = "context_slot",
    ): ContextLayer {
        val row = ContextComposer.item(id = kind.name, layer = kind, contentKind = ContextContentKind.RULE,
            source = provenance, selectionReason = "fixture", provenance = ContextProvenance(provenance, kind.name),
            messages = listOf(UIMessage.system(kind.name + " data")),
            mappedRole = ContextSlotRole.DEVELOPER, cachePolicy = policy)
        return ContextLayer(kind, provenance, selectionReason = "fixture", items = listOf(row))
    }

    @Test fun noOptInDoesNotMarkExistingImplicitContext() {
        val compiled = ContextComposer.compile(listOf(layer(ContextLayerKind.CORE_IDENTITY),
            layer(ContextLayerKind.RUNTIME_STATE, ContextCachePolicy.NO_CACHE)), 3000)
        val projection = ContextProviderAdapter.project(compiled, ProviderSetting.OpenAI(useResponseApi = true))
        assertTrue(projection.messages.flatMap { it.parts }.filterIsInstance<UIMessagePart.Text>()
            .all { it.promptCacheDirective == null })
    }

    @Test fun chosenPolicyMarksOnlySelectedRealRolesWithoutElevatingEvidence() {
        val compiled = ContextComposer.compile(listOf(
            layer(ContextLayerKind.CORE_IDENTITY, ContextCachePolicy.TTL_12H),
            layer(ContextLayerKind.PROJECT_CONTEXT, ContextCachePolicy.FOLLOW_PROVIDER, "workspace_file"),
            layer(ContextLayerKind.RUNTIME_STATE, ContextCachePolicy.NO_CACHE),
        ), 3000)
        val official = ContextProviderAdapter.project(compiled, ProviderSetting.OpenAI(useResponseApi = true))
        fun hint(message: UIMessage) = (message.parts.single() as UIMessagePart.Text).promptCacheDirective
        assertTrue(official.messages.first { it.toText().startsWith("CORE_IDENTITY") }.developerInstruction)
        val data = official.messages.first { it.toText().startsWith("PROJECT_CONTEXT") }
        assertEquals(MessageRole.USER, data.role)
        assertFalse(data.developerInstruction)
        assertEquals(PromptCacheDirective.INHERIT_REQUEST_TTL, hint(data))
        assertEquals(PromptCacheDirective.NO_BREAKPOINT, hint(official.messages.first { it.toText().startsWith("RUNTIME_STATE") }))
        val generic = ContextProviderAdapter.project(compiled, ProviderSetting.OpenAI(useResponseApi = true,
            baseUrl = "https://example.invalid/v1"))
        assertTrue(generic.messages.all { hint(it) == null })
    }

    @Test fun presetCachePolicyEditIsIsolatedFromBase() {
        val slot = ContextSlot(id = "fixture")
        val preset = ContextPreset(name = "work", slots = listOf(
            ContextPresetSlotState(slot.id, slot.enabled, slot.order)
        ))
        val config = ContextConfiguration(slots = listOf(slot), presets = listOf(preset), activePresetId = preset.id)
        val changed = config.applySlotEdits(listOf(slot.copy(cachePolicy = ContextCachePolicy.TTL_12H)))
        assertEquals(ContextCachePolicy.FOLLOW_PROVIDER, changed.slots.single().cachePolicy)
        assertEquals(ContextCachePolicy.TTL_12H, changed.previewSlots().single().cachePolicy)
        assertEquals(ContextCachePolicy.FOLLOW_PROVIDER, changed.copy(activePresetId = null).previewSlots().single().cachePolicy)
    }
}
