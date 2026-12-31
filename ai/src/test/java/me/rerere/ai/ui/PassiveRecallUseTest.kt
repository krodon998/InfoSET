package me.rerere.ai.ui

import org.junit.Assert.*
import org.junit.Test

class PassiveRecallUseTest {
    private fun item(trace: String, atom: String, mapped: String? = "user") = ContextItemSnapshot(
        id = "atomic:$trace:$atom", contentKind = "SUMMARY", source = "memory_atom_recall",
        estimatedTokens = 12, priority = 1, insertionOrder = 1, enabled = true,
        selectionReason = "", providerTarget = mapped,
        provenance = ContextProvenanceSnapshot("memory_atom", atom),
    )

    @Test fun onlyActuallyMappedAtomsBindToTheirExactRequestBoundary() {
        val used = item("surface_1", "a")
        val dropped = item("surface_1", "b", null)
        val other = item("surface_2", "c")
        val legacy = item("surface_1", "d").copy(id = "atomic:d")
        val contract = used.copy(source = "memory_atom_contract")
        val disabled = item("surface_1", "e").copy(enabled = false)
        val block = ContextBlockSnapshot("RETRIEVED_EVIDENCE", 12, 1,
            items = listOf(used, dropped, other, legacy, contract, disabled, used))
        assertEquals(listOf(PassiveRecallUse("surface_1", listOf("a"), 5),
            PassiveRecallUse("surface_2", listOf("c"), 5)), passiveRecallUses(listOf(block), 5))
        assertTrue(passiveRecallUses(listOf(block.copy(enabled = false)), 5).isEmpty())
    }
}
