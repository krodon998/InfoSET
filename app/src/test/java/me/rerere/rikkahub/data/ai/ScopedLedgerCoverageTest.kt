package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class ScopedLedgerCoverageTest {
    private fun atom(id: String, text: String, quote: String = "fixture") =
        MemoryAtom(id, "local", text, sourceKind = "CHAT", sourceRef = "fixture-$id",
            sourceExcerpt = quote, createdAt = 1L, updatedAt = 2L)

    @Test fun selectedSubsetCannotBecomeAWholeLedgerOrDropTheUnselectedFact() {
        val a = atom("a", "Reading preference").ledgerFact()!!
        val b = atom("b", "An unrelated important event").ledgerFact()!!
        val full = mapOf("a" to a, "b" to b)
        val old = ledgerDocument("galaxy", "basis", listOf(a, b))
        assertFalse(scopedLedgerInputsCovered(full, full, setOf("a")))
        assertTrue(scopedLedgerInputsCovered(full, full, full.keys))
        assertEquals(listOf(a.ref, b.ref), parseLedger(old)?.refs)
        // A cached page is evidence only for its full current basis, not an
        // authorization to expose the old retained peer to a model.
        assertEquals(listOf(a, b), scopedSiblingReport(old, "basis", listOf(a, b)))
        assertNull(scopedSiblingReport(old, "basis", listOf(a)))
    }

    @Test fun newRemovedEditedAndRevokedEvidenceInvalidatesTheFrozenPage() {
        val atom = atom("a", "Reading preference")
        val a = atom.ledgerFact()!!
        val b = atom("b", "Another statement").ledgerFact()!!
        val original = mapOf("a" to a)
        val newEvidence = atom.ledgerFact(setOf("CHAT" to "other-evidence"))!!
        val edited = atom.copy(statement = "Changed preference").ledgerFact()!!
        assertTrue(scopedLedgerInputsCovered(original, original, setOf("a", "other")))
        assertFalse(scopedLedgerInputsCovered(original, original, emptySet()))
        assertFalse(scopedLedgerInputsCovered(original, mapOf("a" to edited), setOf("a")))
        assertFalse(scopedLedgerInputsCovered(original, mapOf("a" to newEvidence), setOf("a")))
        assertFalse(scopedLedgerInputsCovered(original, emptyMap(), setOf("a")))
        assertFalse(scopedLedgerInputsCovered(original, original + ("b" to b), setOf("a", "b")))
    }
}
