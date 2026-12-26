package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class CanonicalLedgerSyncTest {
    private val human = "# 长期记忆账本\n\n## 关于隐\n- 喜欢窗边的阳光\n"
    @Test fun preservesHumanEditsAndIsIdempotent() {
        val first = mergeCanonicalLedger(human, human, listOf("喜欢窗边的阳光", "喜欢花园"))
        assertTrue(first.startsWith(human))
        assertEquals(1, parseLedger(first).count { it.text == "喜欢窗边的阳光" })
        assertEquals(first, mergeCanonicalLedger(first, first, listOf("喜欢花园")))
        val edited = first.replace("喜欢窗边的阳光", "喜欢落日")
        val next = mergeCanonicalLedger(first, edited, listOf("喜欢看海"))
        assertTrue(next.contains("喜欢落日"))
        assertTrue(next.contains("喜欢看海"))
        assertFalse(next.contains("喜欢花园"))
    }
    @Test fun rejectsConcurrentManagedChanges() {
        val base = mergeCanonicalLedger(human, human, listOf("喜欢花园"))
        val remote = base.replace("喜欢花园", "喜欢落叶")
        assertTrue(runCatching { mergeCanonicalLedger(base, remote, listOf("喜欢看海")) }.isFailure)
        assertEquals(remote, mergeCanonicalLedger(base, remote, listOf("喜欢花园")))
    }
    @Test fun rejectsDamagedMarkerAndUnsafePayload() {
        assertTrue(runCatching { mergeCanonicalLedger(human, human + CANONICAL_END, emptyList()) }.isFailure)
        assertTrue(runCatching { mergeCanonicalLedger(human, human, listOf("一行\n另一行")) }.isFailure)
    }
}
