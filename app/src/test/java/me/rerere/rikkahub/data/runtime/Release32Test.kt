package me.rerere.rikkahub.data.runtime

import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.model.BranchMetadata
import me.rerere.rikkahub.data.model.BranchJoin
import me.rerere.rikkahub.data.model.writableBranch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import me.rerere.rikkahub.data.ai.ContextConfiguration
import me.rerere.rikkahub.data.ai.ContextPreset
import me.rerere.rikkahub.data.ai.ContextPresetSlotState
import me.rerere.rikkahub.data.ai.changed
import me.rerere.rikkahub.data.ai.normalized
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.EffortRange
import me.rerere.ai.core.ReasoningLevel
import org.junit.Assert.assertEquals
import org.junit.Test

class Release32Test {
    @Test fun narrationFollowsOwnedMergesAfterRestartButNeverLoopsOrCrossesOwners() {
        val a = Uuid.random()
        val b = Uuid.random()
        val c = Uuid.random()
        fun row(id: Uuid, dest: Uuid?) = BranchMetadata(id, "", null,
            dest?.let { BranchJoin(it, id, null, "self", 0L, "") })
        val links = listOf(row(a, b), row(b, c))
        assertEquals(c, writableBranch(a, links + row(c, null)))
        assertEquals(null, writableBranch(a, links))
        assertEquals(null, writableBranch(a, links + row(c, a)))
    }

    @Test fun effortStaysWithinTaskAndModelLimits() {
        val range = EffortRange(ReasoningLevel.OFF, ReasoningLevel.MEDIUM)
        val levels = listOf(ReasoningLevel.OFF, ReasoningLevel.AUTO, ReasoningLevel.LOW, ReasoningLevel.MAX)
        assertEquals(ReasoningLevel.LOW, range.resolve(ReasoningLevel.AUTO, levels))
        assertEquals(ReasoningLevel.LOW, range.resolve(ReasoningLevel.MAX, levels))
        assertEquals(ReasoningLevel.OFF, range.resolve(ReasoningLevel.OFF, levels))
        assertEquals(ReasoningLevel.OFF, range.resolve(ReasoningLevel.MAX, listOf(ReasoningLevel.HIGH)))
        assertEquals(ReasoningLevel.LOW, EffortRange(ReasoningLevel.LOW, ReasoningLevel.LOW)
            .resolve(ReasoningLevel.OFF, levels))
    }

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
        val encoded = Json.encodeToString(codec, saved)
        val fields = Json.parseToJsonElement(encoded).jsonObject
        val stored = fields.getValue("presets").jsonArray.single().jsonObject
        assertEquals(preset.createdAt, stored.getValue("createdAt").jsonPrimitive.long)
        val change = fields.getValue("history").jsonArray.single().jsonObject
        assertEquals(saved.history.single().timestamp, change.getValue("timestamp").jsonPrimitive.long)
        val loaded = Json.decodeFromString(codec, encoded).normalized()
        assertEquals(saved.history, loaded.history)
        assertEquals(preset, loaded.presets.single())
        assertEquals(preset.id, loaded.activePresetId)
        assertEquals(initial.version + 1, loaded.version)
    }
}
