package me.rerere.rikkahub.data.datastore

import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.runtime.routingPreference
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.rikkahub.data.ai.tools.cosine
import me.rerere.rikkahub.data.ai.tools.rankMemoryStage
import me.rerere.rikkahub.service.MemorySyncAction
import me.rerere.rikkahub.service.gitBlobId
import me.rerere.rikkahub.service.memorySyncAction
import org.junit.Assert.*
import org.junit.Test

class MemoryStepsTest {
    @Test fun memoryStagesIgnoreConversationPreferencesEvenInsideAnAuthorizedPool() {
        val preferred = ModelCandidateRef(Uuid.random(), Uuid.random())
        for (op in listOf(ModelOperation.MEMORY_EXTRACT, ModelOperation.MEMORY_ORGANIZE)) {
            assertNull(op.routingPreference(preferred))
        }
        assertEquals(preferred, ModelOperation.CHAT.routingPreference(preferred))
        assertEquals(preferred, ModelOperation.MEMORY_EMBED.routingPreference(preferred))
    }

    @Test fun scopeAndRankingAreIndependent() {
        val p = Uuid.random()
        val a = ModelCandidateRef(p, Uuid.random())
        val b = ModelCandidateRef(p, Uuid.random())
        val stage = ModelOperation.MEMORY_EXTRACT
        val config = Settings().withOperationModelPool(ModelOperation.MEMORY, listOf(b))
        assertEquals(listOf(b), config.effectiveModelPool(stage)?.allowedCandidates)
        val updated = config.withOperationModelPool(stage, listOf(a, b)).rankMemoryStage(stage,
            listOf("$p/${b.modelId}", "$p/${a.modelId}"))
        assertEquals(listOf(b, a), updated.effectiveModelPool(stage)?.priority)
        assertThrows(IllegalArgumentException::class.java) { updated.rankMemoryStage(stage, emptyList()) }
        val unauthorized = ModelCandidateRef(p, Uuid.random())
        val error = assertThrows(IllegalArgumentException::class.java) {
            updated.rankMemoryStage(stage, listOf("$p/${a.modelId}", "$p/${unauthorized.modelId}"))
        }
        assertEquals("不能新增未授权候选，请先添加", error.message)
        assertEquals(listOf(a), updated.withOperationModelPool(stage, listOf(a)).effectiveModelPool(stage)?.priority)
        assertNull(config.effectiveModelPool(ModelOperation.MEMORY_EMBED))
    }

    @Test fun manualPoolOrderPersistsAsRuntimePriority() {
        val provider = Uuid.random()
        val a = ModelCandidateRef(provider, Uuid.random())
        val b = ModelCandidateRef(provider, Uuid.random())
        val c = ModelCandidateRef(provider, Uuid.random())

        val updated = Settings()
            .withOperationModelPool(ModelOperation.CHAT, listOf(a, b, c))
            .withOrderedPool(ModelOperation.CHAT, listOf(a, b, c), listOf(c, a, b))

        val pool = updated.effectiveModelPool(ModelOperation.CHAT)
        assertEquals(listOf(a, b, c), pool?.allowedCandidates)
        assertEquals(listOf(c, a, b), pool?.priority)
    }

    @Test fun memoryStageAuthorizationDoesNotRequireNativeToolMetadata() {
        val plainChat = Model(modelId = "plain-chat", displayName = "Plain chat", type = ModelType.CHAT)
        assertTrue(plainChat.supportsOperation(ModelOperation.MEMORY_EXTRACT))
        assertTrue(plainChat.supportsOperation(ModelOperation.MEMORY_ORGANIZE))
        assertTrue(plainChat.supportsOperation(ModelOperation.MEMORY))
        assertFalse(plainChat.supportsOperation(ModelOperation.TOOL_REASONING))
    }

    @Test fun syncHonorsMidnightBoundariesAndConflicts() {
        val rule = MemorySyncPolicy(true, listOf(MemorySyncCategory.LEDGER), 22, 6)
        assertTrue(rule.permits(22)); assertTrue(rule.permits(5)); assertFalse(rule.permits(6))
        assertFalse(rule.copy(enabled = false).permits(23))
        assertThrows(IllegalArgumentException::class.java) { rule.ranked(listOf(MemorySyncCategory.ATOMS)) }
        assertEquals("ce013625030ba8dba906f756967f9e9ca394464a", gitBlobId("hello\n"))
        assertEquals(MemorySyncAction.PULL, memorySyncAction(null, null, null, "remote"))
        assertEquals(MemorySyncAction.PULL, memorySyncAction("old", "old", "old", "new"))
        assertEquals(MemorySyncAction.CONFLICT, memorySyncAction("old", "old", null, "new"))
        assertEquals(MemorySyncAction.PUSH, memorySyncAction(null, null, "A", null))
        assertEquals(MemorySyncAction.IDENTICAL, memorySyncAction(null, null, "A", "A"))
        assertEquals(MemorySyncAction.CONFLICT, memorySyncAction("A", "A", "B", "C"))
        assertEquals(MemorySyncAction.CONFLICT, memorySyncAction("A", "A", "B", null))
    }

    @Test fun vectorRankingChecksDimensionsAndZeroNorm() {
        assertEquals(1.0, cosine(listOf(1f, 1f), listOf(2f, 2f)), 1e-9)
        assertEquals(0.0, cosine(listOf(1f), listOf(0f)), 0.0)
        assertThrows(IllegalArgumentException::class.java) { cosine(listOf(1f), listOf(1f, 2f)) }
    }
}
