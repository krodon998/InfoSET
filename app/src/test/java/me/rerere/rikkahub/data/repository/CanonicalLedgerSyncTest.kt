package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class CanonicalLedgerSyncTest {
    private val human = "# 长期记忆账本\n\n## 关于隐\n- 喜欢窗边的阳光\n"
    @Test fun pullCannotEraseDirtyLocalManagedBaseline() {
        val oldText = mergeCanonicalLedger(human, human, listOf("喜欢花园"))
        val base = me.rerere.rikkahub.data.model.MemoryFile(AIRE_LEDGER_LOCAL,
            "---\nkind: aire_ledger\nrevision: " + "a".repeat(40) + "\nblob: " + "b".repeat(40) +
                "\nsynced_total_version: " + "c".repeat(12) + "\n---\n" + oldText, 1)
        val remote = oldText.replace("喜欢花园", "喜欢落叶")
        assertFalse(canPullCanonicalManaged(base, remote, "d".repeat(12)))
        assertTrue(canPullCanonicalManaged(base, remote, "c".repeat(12)))
        assertTrue(canPullCanonicalManaged(base, oldText.replace("喜欢窗边的阳光", "喜欢落日"), "d".repeat(12)))
        assertEquals(listOf("喜欢花园"), managedCanonicalEntries(oldText).map { it.text })
        assertEquals(canonicalFactHash("喜欢花园"), canonicalFactHash("**喜欢花园**"))
    }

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
