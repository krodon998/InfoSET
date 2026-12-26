package me.rerere.rikkahub.data.memory.universe.analyzer

import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.assertEquals
import org.junit.Test

class EmbeddingVisibilityTest {
    private val base = MemoryAtom("a", "sky", "雨后的江面", createdAt = 1, updatedAt = 1)
    private val guard = RecallIntent("", setOf("archived"))

    @Test fun backgroundAnalysisIgnoresPrivateScopedArchivedAndDeletedEvidence() {
        val rows = listOf(base, base.copy(id = "b", topic = "私密"), base.copy(id = "c", sourceRef = "archived#1"),
            base.copy(id = "d", state = MemoryAtomState.TOMBSTONED), base.copy(id = "e", memoryId = "other"),
            base.copy(id = "f"), base.copy(id = "g"), base.copy(id = "h", statement = "  "))
        val snapshot = rows.associate { it.id to it.statement }
        assertEquals(setOf("a"), embeddingIds("sky", snapshot, rows, setOf("f", "g"), guard))
    }

    @Test fun recheckRejectsChangedTailOrNewlyRestrictedMetadata() {
        val row = base.copy(statement = "星".repeat(4096) + "光")
        val snapshot = mapOf(row.id to row.statement)
        for (changed in listOf(row.copy(statement = row.statement.dropLast(1) + "云"),
            row.copy(sourceExcerpt = "仅自己"), row.copy(sourceRef = "archived#new"))) {
            assertEquals(emptySet<String>(), embeddingIds("sky", snapshot, listOf(changed), emptySet(), guard))
        }
    }
}
