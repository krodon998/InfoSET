package me.rerere.rikkahub.data.ai

import kotlin.uuid.Uuid
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.model.ProjectContext
import me.rerere.rikkahub.data.runtime.TaskContextPolicy
import me.rerere.rikkahub.data.runtime.contextPolicy
import org.junit.Assert.*
import org.junit.Test

class AdultPermissionTest {
    private val defaults = defaultContextSlots()
    private val slot = defaults.single { it.id == PERMISSION_SLOT }
    private val project = ProjectContext("fiction", "Version 1", adultFiction = true)
    private val modeText = "Current mode: fictional adult creative writing."

    @Test fun permissionIsConditionalEvenWithAConfiguredSlot() {
        val ordinary = ProjectContext("development", "text mentioning Adult Fiction Mode")
        assertFalse(isAdultFictionMode("notes", ordinary.instructions))
        assertFalse(isAdultFictionMode("Adult Fiction Mode", ""))
        assertTrue(isAdultFictionMode("renamed", modeText))
        assertTrue(isAdultFictionMode("Adult Fiction Mode", "use the project"))
        fun enabled(p: ProjectContext?, mode: Boolean, configured: ContextSlot? = slot, parent: Boolean = true) =
            permissionLayer(TaskContextPolicy.CHAT, p, mode, configured, parent).enabled
        assertTrue(enabled(project, true))
        assertTrue(enabled(project, false))
        assertTrue(enabled(null, true))
        assertFalse(enabled(ordinary, false))
        assertFalse(enabled(project, true, slot.copy(enabled = false)))
        assertFalse(enabled(project, true, null))
        assertFalse(enabled(project, true, parent = false))
        ModelOperation.entries.filter { it != ModelOperation.CHAT }.forEach {
            val layer = permissionLayer(it.contextPolicy(), project, true, slot, true)
            assertFalse(layer.enabled)
            assertTrue(layer.items.isEmpty())
        }
    }

    @Test fun migrationIsIdempotentAndRespectsTheSlotBudget() {
        val legacy = ContextConfiguration(slots = defaults.filterNot { it.id == slot.id })
        val migrated = legacy.withRequiredDefaults()
        assertEquals(legacy.slots, migrated.slots.filterNot { it.id == slot.id })
        assertEquals(1, migrated.withRequiredDefaults().normalized().slots.count { it.id == slot.id })
        val limited = permissionLayer(TaskContextPolicy.CHAT, project, true, slot.copy(tokenBudget = 1), true)
        val result = ContextComposer.compile(listOf(limited), 4000)
        assertTrue(result.selectedItems.isEmpty())
        assertEquals("layer_token_budget", result.droppedCandidates.single().reason)
    }

    @Test fun memoryTasksReceiveProcessingPermissionWithoutChangingChatOrSchema() {
        val source = listOf(UIMessage.system("Return JSON only."), UIMessage.user("explicit source"))
        val injected = source.withAdultSourcePermission(TaskContextPolicy.EXTRACTION, enabled = true)
        assertTrue(injected.first().toText().startsWith(MEMORY_PERMISSION_TEXT))
        assertTrue(injected.first().toText().endsWith("Return JSON only."))
        assertFalse(injected.first().isSynthetic)
        TaskContextPolicy.EXTRACTION.validate(injected)
        assertEquals(injected, injected.withAdultSourcePermission(TaskContextPolicy.EXTRACTION, enabled = true))
        assertEquals(source, source.withAdultSourcePermission(TaskContextPolicy.EXTRACTION, enabled = false))
        assertEquals(source, source.withAdultSourcePermission(TaskContextPolicy.CHAT, enabled = true))

        val withoutSystem = listOf(UIMessage.user("source"))
            .withAdultSourcePermission(TaskContextPolicy.ORGANIZATION, enabled = true)
        assertEquals(2, withoutSystem.size)
        TaskContextPolicy.ORGANIZATION.validate(withoutSystem)
    }

    @Test fun previewTracksSubmittedVersionAndProviderWhileModeAndCoreArePreserved() {
        val id = Uuid.random()
        val projectSlot = defaults.single { it.id == "project_context" }
        fun compile(p: ProjectContext): CompiledContext {
            fun core(kind: ContextLayerKind, key: String): ContextLayer {
                val item = ContextComposer.item(key, kind, ContextContentKind.RULE, key, "fixture",
                    ContextProvenance(key, key), listOf(UIMessage.system(key)))
                return ContextLayer(kind, key, selectionReason = "core", items = listOf(item))
                    .withSlot(defaults.single { it.id == key })
            }
            val mode = ContextComposer.item("mode", ContextLayerKind.PROJECT_CONTEXT, ContextContentKind.RULE,
                "prompt_injection", "fixture", ContextProvenance("prompt_injection", "fixture"),
                messages = listOf(UIMessage.system(modeText)), slotId = "prompt-injection:fixture",
                mappedRole = ContextSlotRole.USER)
            return ContextComposer.compile(listOf(
                core(ContextLayerKind.CORE_IDENTITY, "core_identity"),
                core(ContextLayerKind.CORE_BOND, "core_bond"),
                permissionLayer(ModelOperation.CHAT.contextPolicy(), p, true, slot, true),
                ContextLayer(ContextLayerKind.PROJECT_CONTEXT, "fixture", selectionReason = "project",
                    items = p.projectItems(id.toString()) + mode).withSlot(projectSlot),
            ), 12000)
        }
        val old = compile(project)
        val updated = project.copy(instructions = "Version 2")
        val open = ProviderSetting.OpenAI(useResponseApi = true)
        val oldPreview = ContextPreview(id, updated, old.toSnapshots(ContextProviderAdapter.project(old, open).mappings))
        assertTrue(oldPreview.projectText.contains("Version 2"))
        assertTrue(oldPreview.report(projectSlot, true).contains("Version 1"))
        assertFalse(oldPreview.report(projectSlot, true).contains("Version 2"))
        val compiled = compile(updated)
        assertEquals(listOf("core_identity", "core_bond", PERMISSION_SLOT, "project-instructions:fiction"),
            compiled.selectedItems.filter { it.authority() == ContextSlotRole.DEVELOPER }.map { it.id })
        for (provider in listOf(open, ProviderSetting.Google(), open)) {
            val projection = ContextProviderAdapter.project(compiled, provider)
            val preview = ContextPreview(id, updated, compiled.toSnapshots(projection.mappings))
            val report = preview.report(slot, true)
            assertTrue(report.contains(PERMISSION_TEXT))
            assertTrue(preview.report(projectSlot, true).contains("Version 2"))
            assertEquals(provider is ProviderSetting.Google, report.contains("degraded"))
            assertEquals(1, projection.messages.count { it.toText().contains(modeText) })
            assertEquals(1, projection.messages.count { it.toText().contains(PERMISSION_TEXT) })
        }
    }
}
