package me.rerere.rikkahub.data.datastore

import kotlinx.serialization.json.Json
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.ContextConfiguration
import me.rerere.rikkahub.data.ai.ContextSlot
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.runtime.projectInstructions
import org.junit.Assert.*
import org.junit.Test

class SecretaryContextPresetTest {
    private val task = TaskModelKey.SECRETARY
    private val evidence = listOf(UIMessage.system("bounded work"), UIMessage.user("approved receipt"))
    private fun send(profile: TaskModelProfile, model: String = "local") =
        profile.projectInstructions(task, evidence, Model(modelId = model)).joinToString { it.toText() }

    @Test fun enabledSelectionPersistsAndControlsOnlySecretaryLiterals() {
        val worker = Assistant(name = "Fixture", isSecretary = true)
        val other = Assistant(name = "Other", isSecretary = true)
        val home = Settings(assistants = listOf(worker, other), contextConfiguration = ContextConfiguration(
            slots = listOf(ContextSlot(id = "secret", content = "Aire private canary"))))
        val initial = TaskModelProfile(instructions = listOf(
            TaskContextInstruction("first", "first instruction"), TaskContextInstruction("second",
                "second instruction", TaskInstructionRole.USER, modelIds = setOf("local"))))
        val active = initial.saveSecretaryPreset("短委托").let { p ->
            p.withSecretaryRows(p.secretaryRows().reversed().map { r ->
                if (r.id == "first") r.copy(enabled = false) else r.copy(tokenBudget = 99)
            })
        }
        val stored = home.withTaskModelProfile(worker.id, task, active)
        val roundTrip = Json.decodeFromString(TaskModelProfile.serializer(),
            Json.encodeToString(TaskModelProfile.serializer(), stored.localTaskModelProfile(worker.id, task)))
        val saved = stored.taskModelProfile(worker.id, task)!!
        assertEquals(saved, roundTrip)
        assertEquals(listOf("second","first"), saved.secretaryRows().map { it.id })
        assertEquals(99, saved.secretaryRows().first().tokenBudget)
        val activeText = send(roundTrip)
        assertTrue("approved receipt" in activeText && "second instruction" in activeText)
        assertFalse("first instruction" in activeText || "private canary" in activeText)
        assertFalse("second instruction" in send(roundTrip, "another"))
        val original = saved.copy(activeSecretaryPresetId = null)
        assertEquals(initial.instructions, original.secretaryRows())
        assertTrue("first instruction" in send(original))
        assertNull(stored.taskModelProfile(other.id, task))
        assertEquals(worker.secretaryLocalReads, stored.assistants.first().secretaryLocalReads)
        assertEquals(home.contextConfiguration, stored.contextConfiguration)
        val disabled = stored.copy(assistants = stored.assistants.map { it.copy(secretaryEnabled = false) })
        assertNull(disabled.taskModelProfile(worker.id, task))
    }

    @Test fun legacyDefaultRoundTripsAndForeignReferencesCannotGrantAccess() {
        val old = Json.decodeFromString(TaskModelProfile.serializer(),
            """{"instructions":[{"id":"old","text":"legacy instruction"}]}""")
        assertNull(old.activeSecretaryPresetId)
        assertTrue("legacy instruction" in send(old))
        val named = old.saveSecretaryPreset("A")
        val id = named.activeSecretaryPresetId!!
        val changed = named.manageSecretaryPreset(id,"B")
        assertEquals("B", changed.secretaryPresets.single().name)
        assertEquals(old.secretaryRows(), changed.manageSecretaryPreset(id, null).secretaryRows())
        val controls = named.secretaryPresets.single()
        val forged = controls.copy(slots = controls.slots.map { it.copy(slotId = "private_history") })
        assertThrows(IllegalArgumentException::class.java) {
            named.copy(secretaryPresets = listOf(forged)).validateSecretaryPresets(task)
        }
        assertThrows(IllegalArgumentException::class.java) { named.validateSecretaryPresets(TaskModelKey.CHAT) }
        val trimmed = named.withSecretaryRows(emptyList())
        assertTrue(trimmed.secretaryPresets.single().slots.isEmpty())
        assertEquals(evidence, trimmed.projectInstructions(task,evidence,Model(modelId = "local")))
    }
}
