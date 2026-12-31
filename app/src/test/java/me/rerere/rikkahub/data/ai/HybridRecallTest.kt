package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.repository.semanticEvidence
import org.junit.Assert.*
import org.junit.Test

class HybridRecallTest {
    private fun atom(id: String, line: String, source: String = "CHAT:$id") =
        MemoryAtom(id, "book", line, sourceKind = "CHAT", sourceRef = source, createdAt = 1, updatedAt = 1)

    @Test fun semanticExpansionRequiresRealHighScoreAndLongContext() {
        val long = RecallIntent("我们曾经约好什么时间给窗边植物浇水")
        assertTrue(hybridRelevance(0.0, .94, .78, long) > 0)
        assertEquals(0.0, hybridRelevance(0.0, .61, .78, long), .00001)
        assertEquals(.42, hybridRelevance(.42, null, .78, long), .00001)
        assertEquals(0.0, hybridRelevance(0.0, .94, .78, RecallIntent("呜呜")), .00001)
        assertEquals(0.0, hybridRelevance(0.0, .94, .78, RecallIntent("测试")), .00001)
    }

    @Test fun versionChangesOnSourceOrScopeNotHeat() {
        val row = atom("a", "约定改到星期三")
        val edges = setOf("CHAT" to "w#a")
        val v = semanticEvidence(row, edges, null)
        assertEquals(v, semanticEvidence(row.copy(recallCount = 9, lastRecalledAt = 100), edges, null))
        assertNotEquals(v, semanticEvidence(row.copy(statement = "约定改到星期四"), edges, null))
        assertNotEquals(v, semanticEvidence(row, edges + ("CHAT" to "w#b"), null))
        assertNotEquals(v, semanticEvidence(row, edges, "assistant:other"))
    }

    @Test fun noMatchAndArchivedEvidenceAreNotInventedBySemanticRanking() {
        val query = "请找我们过去讨论浇花时间的记录"
        val rows = listOf(atom("public", "每周三给植物浇水", "live#1"),
            atom("removed", "每周四给植物浇水", "archived#2"),
            atom("irrelevant", "周末购买纸笔"))
        val result = AtomicMemoryRecallEngine.recall(rows, query, 800,
            intent = RecallIntent(query, setOf("archived")), semanticScores = mapOf("removed" to .99, "irrelevant" to .40))
        assertFalse(result.candidates.any { it.atom.id == "removed" && it.injected })
        assertFalse(result.candidates.any { it.atom.id == "irrelevant" && it.semanticScore != null })
    }
}
