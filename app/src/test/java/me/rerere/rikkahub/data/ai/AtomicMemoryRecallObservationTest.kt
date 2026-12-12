package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.model.RecallWeights
import org.junit.Assert.assertEquals
import org.junit.Test

class AtomicMemoryRecallObservationTest {
    @Test
    fun `candidate exposes the relation score already used by ranking`() {
        val weights = RecallWeights()
        val anchor = atom("anchor", "alpha").copy(relations = listOf("related"))
        val related = atom("related", "beta", MemoryAtomState.COOLING)

        val candidate = AtomicMemoryRecallEngine.recall(
            atoms = listOf(anchor, related),
            query = "alpha",
            tokenBudget = 400,
            weights = weights,
        ).candidates.single { it.atom.id == "related" }

        assertEquals(weights.relation, candidate.relationScore, 0.0)
        assertEquals(MemoryAtomState.COOLING, candidate.stateAtSelection)
    }

    @Test
    fun `candidate records dormant state at selection for a strong cue`() {
        val dormant = atom(
            id = "dormant",
            statement = "graduation plan after university",
            state = MemoryAtomState.DORMANT,
        )

        val candidate = AtomicMemoryRecallEngine.recall(
            atoms = listOf(dormant),
            query = "graduation plan after university",
            tokenBudget = 400,
        ).candidates.single()

        assertEquals(MemoryAtomState.DORMANT, candidate.stateAtSelection)
        assertEquals(0.0, candidate.relationScore, 0.0)
    }

    private fun atom(
        id: String,
        statement: String,
        state: MemoryAtomState = MemoryAtomState.ACTIVE,
    ) = MemoryAtom(
        id = id,
        memoryId = "memory",
        statement = statement,
        state = state,
        createdAt = 1L,
        updatedAt = 1L,
    )
}
