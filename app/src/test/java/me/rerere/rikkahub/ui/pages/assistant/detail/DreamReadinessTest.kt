package me.rerere.rikkahub.ui.pages.assistant.detail

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.withTaskProfilePool
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.*
import org.junit.Test

class DreamReadinessTest {
    @Test fun prerequisitesAreIndependentAndEnablingDreamDoesNotEnableThem() {
        val actor = Assistant(enableMemory = false, atomizationEnabled = false, atomizationModelEnabled = false)
        val settings = Settings(providers = emptyList(), assistants = listOf(actor))
        val missing = dreamMissingRequirements(settings, actor)
        assertTrue(missing.any { it.contains("开启记忆") })
        assertTrue(missing.any { it.contains("开启模型处理") })
        assertTrue(missing.any { it.contains("原子提取") && it.contains("记忆决策") })
        val updated = actor.withDreamWindow("main", true)
        assertFalse(updated.enableMemory)
        assertFalse(updated.atomizationEnabled)
        assertFalse(updated.atomizationModelEnabled)
        assertTrue(dreamLinked(updated, "main"))
        assertFalse(dreamLinked(updated.withDreamWindow("main", false), "main"))
    }

    @Test fun actualPerTaskRouteCanBlockEvenWithLegacyModelConfigured() {
        val actor = Assistant(enableMemory = true, atomizationEnabled = true, atomizationModelEnabled = true)
        val model = Model(modelId = "fixture")
        val provider = ProviderSetting.OpenAI(models = listOf(model))
        val ready = Settings(assistants = listOf(actor), providers = listOf(provider), memoryModelId = model.id)
        assertTrue(dreamMissingRequirements(ready, actor).isEmpty())
        val unavailable = ready.withTaskProfilePool(actor.id, TaskModelKey.MEMORY_DECISION, emptyList())
        val blocked = dreamMissingRequirements(unavailable, actor)
        assertEquals(1, blocked.size)
        assertTrue(blocked.single().contains("记忆决策"))
        assertFalse(dreamMissingRequirements(ready.copy(providers = listOf(provider.copy(enabled = false))), actor).isEmpty())
    }
}
