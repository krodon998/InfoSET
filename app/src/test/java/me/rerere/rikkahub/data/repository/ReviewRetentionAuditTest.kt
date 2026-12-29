package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class ReviewRetentionAuditTest {
    private fun progress() = ReviewProgress("run", "galaxy", 1, emptyList(), 0, 0, fullReview = true)

    @Test fun countsLatestReasonsWithoutExposingIdsOrUnknownRawText() {
        val p = progress().copy(retainedReasons = mapOf(
            "secret-id-1" to "independent", "secret-id-2" to "local_guard", "a" to "local_guard",
            "b" to "no_change", "c" to "insufficient_evidence", "d" to "conflict",
            "e" to "different_subject", "f" to "unknown-model-text"),
            stayedIndependent = 90, unverifiableOriginals = 5,
            notes = listOf(ReviewNote("pending-secret-id", 1)), merged = 0)
        val audit = requireNotNull(p.retentionAudit())
        assertEquals(8, audit.retainedAtoms)
        assertEquals(5, audit.missingOriginals)
        assertEquals(1, audit.pendingProposals)
        assertEquals(0, audit.legacyAttempts)
        assertEquals(2, audit.categories.single { it.label.startsWith("本机未执行") }.count)
        assertEquals(8, audit.categories.sumOf { it.count })
        assertTrue(audit.categories.single { it.label == "未识别的保留原因" }.needsAttention)
        assertFalse(audit.toString().contains("secret-id"))
        assertFalse(audit.toString().contains("unknown-model-text"))
        assertEquals(0, p.merged)
    }

    @Test fun historicalAttemptCountsAreNotInventedAsUniqueAtoms() {
        val report = requireNotNull(progress().copy(stayedIndependent = 12).retentionAudit())
        assertEquals(12, report.legacyAttempts)
        assertEquals(0, report.retainedAtoms)
        assertTrue(report.visible)
        assertFalse(requireNotNull(progress().retentionAudit()).visible)
        assertNull(progress().copy(fullReview = false).retentionAudit())
    }
}
