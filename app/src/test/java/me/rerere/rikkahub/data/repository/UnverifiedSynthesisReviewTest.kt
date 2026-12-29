package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.assistant.detail.ReviewCandidateDraft
import me.rerere.rikkahub.ui.pages.assistant.detail.reviewBulkIds
import me.rerere.rikkahub.ui.pages.assistant.detail.unverifiedSynthesisReady
import me.rerere.rikkahub.ui.pages.assistant.detail.withDraft
import org.junit.Assert.*
import org.junit.Test

class UnverifiedSynthesisReviewTest {
    private fun atom(id: String, text: String) = MemoryAtom(id, "fixture", text, topic = "阅读",
        sourceKind = "CHAT", sourceRef = "w#$id", sourceExcerpt = "隐：「$text」", tags = listOf("偏好"),
        createdAt = 0, updatedAt = 1)

    @Test fun blockedNaturalSynthesisRestoresOnlyAsEditableIndividualProposal() {
        val a = atom("a", "阅读时喜欢纸质书")
        val b = atom("b", "阅读时喜欢柔和灯光")
        val c = atom("c", "阅读时喜欢安静环境")
        val invalid = "阅读习惯舒适"
        assertNull(groupSynthesisText(a, listOf(b, c), invalid, "theme"))
        val note = StarReview(a, merge = b, donors = listOf(c), mergeSummary = invalid,
            mergeKind = "theme", unverifiedSynthesis = true).note()
        val persisted = Json.decodeFromString<ReviewNote>(Json.encodeToString(ReviewNote.serializer(), note))
        val rows = listOf(a, b, c).associateBy { it.id }
        assertNull(note.copy(unverifiedSynthesis = false).restore(rows, emptyMap()))
        val original = requireNotNull(persisted.restore(rows, emptyMap()))
        assertTrue(original.unverifiedSynthesis)
        assertTrue(reviewBulkIds(listOf(original)).isEmpty())
        assertFalse(unverifiedSynthesisReady(original, original))
        val edited = original.withDraft(ReviewCandidateDraft("阅读时喜欢纸质书、柔和灯光、安静环境"))
        assertTrue(unverifiedSynthesisReady(original, edited))
        assertFalse(unverifiedSynthesisReady(original, edited.copy(mergeSummary = edited.mergeSummary + "、海浪声")))
        assertFalse(unverifiedSynthesisReady(original, edited.copy(donors = emptyList())))
        val progress = ReviewProgress("r", "g", 1, note.allIds, 0, 3,
            fullReview = true, notes = listOf(note), verified = note.allIds.toSet(), ledgerIds = note.allIds)
        val dismissed = progress.dismiss(setOf(a.id))
        assertTrue(dismissed.notes.isEmpty() && dismissed.verified.isEmpty() && dismissed.ledgerIds.isEmpty())
        assertEquals(0, dismissed.merged)
    }
}
