package me.rerere.rikkahub.data.datastore

import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.ai.tools.cosine
import me.rerere.rikkahub.data.ai.tools.rankMemoryStage
import me.rerere.rikkahub.service.MemoryUploadAction
import me.rerere.rikkahub.service.gitBlobId
import me.rerere.rikkahub.service.memoryUploadAction
import org.junit.Assert.*
import org.junit.Test

class MemoryStepsTest {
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
        assertEquals(listOf(a), updated.withOperationModelPool(stage, listOf(a)).effectiveModelPool(stage)?.priority)
        assertNull(config.effectiveModelPool(ModelOperation.MEMORY_EMBED))
    }

    @Test fun syncHonorsMidnightBoundariesAndConflicts() {
        val rule = MemorySyncPolicy(true, listOf(MemorySyncCategory.LEDGER), 22, 6)
        assertTrue(rule.permits(22)); assertTrue(rule.permits(5)); assertFalse(rule.permits(6))
        assertFalse(rule.copy(enabled = false).permits(23))
        assertThrows(IllegalArgumentException::class.java) { rule.ranked(listOf(MemorySyncCategory.ATOMS)) }
        assertEquals("ce013625030ba8dba906f756967f9e9ca394464a", gitBlobId("hello\n"))
        assertEquals(MemoryUploadAction.PUSH, memoryUploadAction(null, "A", null))
        assertEquals(MemoryUploadAction.IDENTICAL, memoryUploadAction(null, "A", "A"))
        assertEquals(MemoryUploadAction.CONFLICT, memoryUploadAction("A", "B", "C"))
        assertEquals(MemoryUploadAction.CONFLICT, memoryUploadAction("A", "B", null))
    }

    @Test fun vectorRankingChecksDimensionsAndZeroNorm() {
        assertEquals(1.0, cosine(listOf(1f, 1f), listOf(2f, 2f)), 1e-9)
        assertEquals(0.0, cosine(listOf(1f), listOf(0f)), 0.0)
        assertThrows(IllegalArgumentException::class.java) { cosine(listOf(1f), listOf(1f, 2f)) }
    }
}
