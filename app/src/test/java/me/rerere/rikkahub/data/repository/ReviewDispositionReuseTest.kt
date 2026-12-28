package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class ReviewDispositionReuseTest {
    private val a = ReviewDispositionMember("a", 1, "row-a", "origin-a", setOf("g"))
    private val b = ReviewDispositionMember("b", 2, "row-b", "origin-b", setOf("g"))
    private val page = listOf("a", "b")
    private val reasons = mapOf("a" to "independent", "b" to "no_change")
    private val model = listOf("deepseek-v4-pro" to "response.model")
    private fun basis(actor: String = "owner", library: String = "lib", source: String = "g",
        scope: String = "full", route: String = "route", policy: String = "policy",
        range: List<ReviewDispositionMember> = listOf(a, b), ids: List<String> = page,
        catalogue: String = "catalogue", permission: String = "permission", reference: String = "") =
        reviewDispositionBasis(actor, library, source, scope, route, policy, range, ids, catalogue, permission, reference)

    private fun receipt(basis: String? = basis(), kept: Map<String, String> = reasons,
        action: Boolean = false, ledger: Boolean = false,
        models: List<Pair<String, String?>> = model, calls: Int = 1) =
        reusableReviewDisposition(basis, page, kept, action, ledger, "deepseek-v4-pro", models, calls)

    @Test fun exactRepeatIsCompleteDispositionNotASilentSkip() {
        val proof = requireNotNull(receipt())
        assertTrue(proof.matches(requireNotNull(basis()), page))
        assertEquals(page.toSet(), proof.retained.keys)
        assertEquals(reasons, proof.retained)
        assertFalse(proof.matches(requireNotNull(basis()), listOf("a")))
    }

    @Test fun changedEvidenceEvenSameTextNeverMatchesAndCrossScopeCannotReuse() {
        val proof = requireNotNull(receipt())
        for (changed in listOf(
            basis(actor = "another"), basis(library = "elsewhere"), basis(source = "g2"),
            basis(scope = "whole"), basis(route = "new-model"), basis(policy = "new-policy"),
            basis(range = listOf(a.copy(version = 2), b)),
            basis(range = listOf(a.copy(originalStamp = "different-source"), b)),
            basis(range = listOf(a.copy(memberships = setOf("g2")), b)),
            basis(range = listOf(a, b, ReviewDispositionMember("c", 1, "same-row", "new-origin", setOf("g")))),
            basis(range = listOf(b, a)), basis(ids = listOf("b", "a")),
            basis(catalogue = "new-destination"), basis(permission = "revoked"), basis(reference = "new-reference"),
        )) assertFalse(proof.matches(requireNotNull(changed), page))
    }

    @Test fun onlyExplicitSuccessfulNoChangeWithVerifiedRouteIsCached() {
        assertNull(receipt(kept = mapOf("a" to "independent")))
        assertNull(receipt(kept = reasons + ("b" to "local_guard")))
        assertNull(receipt(kept = reasons + ("b" to "conflict")))
        assertNull(receipt(kept = reasons + ("b" to "insufficient_evidence")))
        assertNull(receipt(action = true))
        assertNull(receipt(ledger = true))
        assertNull(receipt(models = emptyList()))
        assertNull(receipt(models = listOf("deepseek-v4-pro" to null)))
        assertNull(receipt(models = listOf("other-model" to "response.model")))
        assertNull(receipt(calls = 2))
        assertNull(receipt(basis = basis(range = listOf(a, a))))
        assertNull(receipt(basis = basis(range = listOf(a.copy(originalStamp = ""), b))))
    }

    @Test fun stalePendingDispositionRemovesOnlyThisPagesVerificationAndAllowsReevaluation() {
        val proof = requireNotNull(receipt())
        val pending = ReviewProgress("run", "g", 1, page, 0, 2,
            prepared = emptyList(), fullReview = true, pageEnds = listOf(2),
            verified = setOf("earlier", "a", "b"), reused = 3,
            stayedIndependent = 3, retainedReasons = reasons + ("earlier" to "no_change"),
            pendingNoChange = proof, pendingNoChangeGate = "gate", pendingNoChangeReused = true)
        val invalidated = pending.invalidatePendingNoChange()
        assertNull(invalidated.prepared)
        assertNull(invalidated.pendingNoChange)
        assertEquals(0, invalidated.completed)
        assertEquals(setOf("earlier"), invalidated.verified)
        assertEquals(mapOf("earlier" to "no_change"), invalidated.retainedReasons)
        assertEquals(1, invalidated.reused)
        assertEquals(1, invalidated.stayedIndependent)
        assertEquals(3, pending.copy(pendingNoChangeReused = false).invalidatePendingNoChange().reused)
    }
}
