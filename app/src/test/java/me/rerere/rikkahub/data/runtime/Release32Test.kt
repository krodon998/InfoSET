package me.rerere.rikkahub.data.runtime

import kotlin.uuid.Uuid
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.ai.ContextConfiguration
import me.rerere.rikkahub.data.ai.ContextPreset
import me.rerere.rikkahub.data.ai.ContextPresetSlotState
import me.rerere.rikkahub.data.ai.changed
import me.rerere.rikkahub.data.ai.normalized
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation
import org.junit.Assert.assertEquals
import org.junit.Test

class Release32Test {
    @Test fun windowSelectionPrecedesFallbackWithoutExpandingAuthority() {
        val a = ModelCandidateRef(Uuid.random(), Uuid.random())
        val b = ModelCandidateRef(Uuid.random(), Uuid.random())
        val pool = listOf(a, b)
        assertEquals(listOf(b, a), taskPriority(ModelOperation.CHAT, pool, pool, b))
        assertEquals(pool, taskPriority(ModelOperation.CHAT, pool, pool.reversed(), a))
        assertEquals(listOf(a), taskPriority(ModelOperation.CHAT, listOf(a), pool, b))
        assertEquals(pool, taskPriority(ModelOperation.OCR, pool, pool, b))
        assertEquals(pool, taskPriority(ModelOperation.CHAT, pool, pool, null))
    }

    @Test fun namedPresetSurvivesSettingsRoundTrip() {
        val initial = ContextConfiguration()
        val preset = ContextPreset(name = "fixture", slots = initial.slots.map {
            ContextPresetSlotState(it.id, it.enabled, it.order, it.tokenBudget, it.maxTokens)
        })
        val saved = initial.changed("user", "save", "context_preset") {
            it.copy(presets = listOf(preset), activePresetId = preset.id)
        }
        val codec = ContextConfiguration.serializer()
        val loaded = Json.decodeFromString(codec, Json.encodeToString(codec, saved)).normalized()
        assertEquals(preset, loaded.presets.single())
        assertEquals(preset.id, loaded.activePresetId)
        assertEquals(initial.version + 1, loaded.version)
    }
}
