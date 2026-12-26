package me.rerere.rikkahub.data.datastore

import kotlinx.serialization.json.Json
import me.rerere.ai.core.ReasoningLevel
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.uuid.Uuid

class AssistantTaskRoutingTest {
    private val aire = Assistant(name = "Aire", chatModelId = Uuid.random())
    private val secretary = Assistant(name = "Secretary", chatModelId = Uuid.random())
    private val ref = ModelCandidateRef(Uuid.random(), Uuid.random())
    private val other = ModelCandidateRef(Uuid.random(), Uuid.random())
    private val base = Settings(assistants = listOf(aire, secretary))

    @Test fun rolePoolAndEffortStayIndependentAndPersist() {
        val range = EffortRange(ReasoningLevel.LOW, ReasoningLevel.LOW)
        val configured = base.withOperationModelPool(ModelOperation.TITLE, listOf(other))
            .withAssistantPool(aire.id, ModelOperation.TITLE, listOf(ref))
            .withAssistantEffort(aire.id, ModelOperation.TITLE, range)
        val decoded = Json.decodeFromString<Assistant>(Json.encodeToString(Assistant.serializer(), configured.assistants.first()))
        assertEquals(configured.assistants.first().taskRouting, decoded.taskRouting)
        assertEquals(listOf(ref), configured.routingForAssistant(aire.id, ModelOperation.TITLE).effectiveModelPool(ModelOperation.TITLE)?.allowedCandidates)
        assertEquals(range, configured.routingForAssistant(aire.id, ModelOperation.TITLE).modelRoutingPolicy.effort[ModelOperation.TITLE])
        assertEquals(listOf(other), configured.routingForAssistant(secretary.id, ModelOperation.TITLE).effectiveModelPool(ModelOperation.TITLE)?.allowedCandidates)
        assertNull(configured.routingForAssistant(secretary.id, ModelOperation.TITLE).modelRoutingPolicy.effort[ModelOperation.TITLE])
    }

    @Test fun explicitEmptyAndResetAreDifferent() {
        val configured = base.withOperationModelPool(ModelOperation.OCR, listOf(ref))
            .withAssistantPool(aire.id, ModelOperation.OCR, emptyList())
        assertEquals(emptyList<ModelCandidateRef>(), configured.routingForAssistant(aire.id, ModelOperation.OCR).effectiveModelPool(ModelOperation.OCR)?.allowedCandidates)
        val reset = configured.withAssistantPool(aire.id, ModelOperation.OCR, null)
        assertEquals(listOf(ref), reset.routingForAssistant(aire.id, ModelOperation.OCR).effectiveModelPool(ModelOperation.OCR)?.allowedCandidates)
    }

    @Test fun finalDecisionOnlyHasItsOwnConfiguration() {
        val configured = base.withOperationModelPool(ModelOperation.MEMORY_ORGANIZE, listOf(ref))
        val range = EffortRange(ReasoningLevel.LOW, ReasoningLevel.LOW)
        val decision = configured.withDecisionPool(listOf(other)).withDecisionEffort(range)
        val actual = decision.routingForMemoryStage(ModelOperation.MEMORY_ORGANIZE, "总决策")
        assertEquals(listOf(other), actual.effectiveModelPool(ModelOperation.MEMORY_ORGANIZE)?.allowedCandidates)
        assertEquals(range, actual.modelRoutingPolicy.effort[ModelOperation.MEMORY_ORGANIZE])
        assertEquals(listOf(ref), decision.routingForMemoryStage(ModelOperation.MEMORY_ORGANIZE, "星系账本").effectiveModelPool(ModelOperation.MEMORY_ORGANIZE)?.allowedCandidates)
        val reset = decision.withDecisionPool(null).withDecisionEffort(null)
        assertEquals(listOf(ref), reset.routingForMemoryStage(ModelOperation.MEMORY_ORGANIZE, "总决策").effectiveModelPool(ModelOperation.MEMORY_ORGANIZE)?.allowedCandidates)
    }

    @Test fun backgroundFollowsNarrationUnlessExplicitlyConfigured() {
        assertEquals(aire.chatModelId, base.routingForAssistant(aire.id, ModelOperation.BACKGROUND).fastModelId)
        val configured = base.withAssistantPool(aire.id, ModelOperation.CHAT, listOf(ref))
        assertEquals(listOf(ref), configured.routingForAssistant(aire.id, ModelOperation.BACKGROUND).effectiveModelPool(ModelOperation.BACKGROUND)?.allowedCandidates)
        val explicit = configured.withAssistantPool(aire.id, ModelOperation.BACKGROUND, emptyList())
        assertEquals(emptyList<ModelCandidateRef>(), explicit.routingForAssistant(aire.id, ModelOperation.BACKGROUND).effectiveModelPool(ModelOperation.BACKGROUND)?.allowedCandidates)
        assertEquals(base, base.routingForAssistant(aire.id, ModelOperation.MEMORY_ORGANIZE))
    }
}
