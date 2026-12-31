package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.ai.tools.VectorRebindPlan
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class MemorySemanticRebindTest {
    @Test fun explicitRebindReplacesOnlyExactCurrentRouteAndAtom() {
        val previous = IndexedSemanticVector("routeA", "atomA", "old-proof", listOf(1f))
        val otherAtom = IndexedSemanticVector("routeA", "atomB", "other", listOf(2f))
        val otherRoute = IndexedSemanticVector("routeB", "atomA", "different-model", listOf(3f))
        val new = IndexedSemanticVector("routeA", "atomA", "new-proof", listOf(4f))
        val rows = replaceSemanticRows(listOf(previous, otherAtom, otherRoute), listOf(new))
        assertFalse(previous in rows)
        assertEquals(listOf(otherAtom, otherRoute, new), rows)
    }

    @Test fun approvalCannotCarryAcrossOwnerSourceRouteOrPriceChange() {
        val plan = VectorRebindPlan(Uuid.random(), "lib", "a", 2L, "source-proof", "raw-version",
            ModelCandidateRef(Uuid.random(), Uuid.random()), "embedding", "route", 12L)
        assertNotEquals(plan, plan.copy(owner = Uuid.random()))
        assertNotEquals(plan, plan.copy(version = 3L))
        assertNotEquals(plan, plan.copy(evidence = "changed-source"))
        assertNotEquals(plan, plan.copy(sourceVersion = "changed-original"))
        assertNotEquals(plan, plan.copy(route = "other-model"))
        assertNotEquals(plan, plan.copy(reservedMicros = 13L))
    }
}
