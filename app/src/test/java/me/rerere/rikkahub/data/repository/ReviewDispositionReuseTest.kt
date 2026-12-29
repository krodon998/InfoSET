package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class ReviewDispositionReuseTest {
    @Test fun humanRetentionMeansTheseExactProposalsNotAnyFutureProposalForTheAtom() {
        val a = ReviewNote("a", 4L, retireReason = "重复")
        val b = ReviewNote("b", 7L, rewrite = "更清晰")
        val page = ReviewHumanPage("authorized-input", listOf("a","b","c"),
            mapOf(a.retentionKey() to setOf("a"), b.retentionKey() to setOf("b")),
            mapOf("c" to "independent"), setOf("c"))
        assertNull(page.retainedBy(setOf(a.retentionKey())))
        assertNull(page.retainedBy(setOf(a.retentionKey(), b.copy(rewrite="不同建议").retentionKey())))
        val proof = requireNotNull(page.retainedBy(setOf(a.retentionKey(), b.retentionKey())))
        assertTrue(proof.matches("authorized-input", listOf("a","b","c")))
        assertFalse(proof.matches("source-edited", listOf("a","b","c")))
        assertEquals(setOf("c"), proof.ledger)
        assertEquals("user_kept", proof.retained["a"])
    }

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
        org.junit.Assert.assertNull(receipt(kept = reasons.mapValues { "user_kept" })) // model cannot mint a human retention receipt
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

    @Test fun exactPageBasisSurvivesUnrelatedChangedPageAndOrdinalShiftButNotItsOwnProofOrGrant() {
        val first = ReviewProgress("run", "g", 1, listOf("a", "b"), 0, Int.MAX_VALUE,
            fullReview = true, completed = 1, processedCursor = 1, pageEnds = listOf(1, 2),
            versions = mapOf("a" to 1L, "b" to 2L), stamps = mapOf("a" to "row-a", "b" to "row-b"),
            originalStamps = mapOf("a" to "origin-a", "b" to "origin-b"),
            frozenMembers = mapOf("a" to setOf("g"), "b" to setOf("g")),
            transferCatalog = mapOf("g" to "same"), affectedGalaxyIds = setOf("g"))
        val reordered = first.copy(run = "next", ids = listOf("b", "a"), completed = 0, processedCursor = 0,
            versions = first.versions + ("a" to 3L), originalStamps = first.originalStamps + ("a" to "new-original"),
            stamps = first.stamps + ("a" to "new-stamp"))
        assertEquals(listOf(b), reviewDispositionRange(first))
        assertEquals(reviewDispositionRange(first), reviewDispositionRange(reordered))
        assertEquals(reviewDispositionScope(first), reviewDispositionScope(reordered))
        assertNotEquals(reviewDispositionRange(first), reviewDispositionRange(reordered.copy(
            originalStamps = reordered.originalStamps + ("b" to "changed-b"))))
        assertNotEquals(reviewDispositionScope(first), reviewDispositionScope(reordered.copy(
            transferCatalog = mapOf("g" to "renamed"))))
        assertNull(reviewDispositionRange(reordered.copy(reviewPass = 1)))
        val galaxy = MemoryGalaxy("g", "lib", "same", null, null, "fixture", 1, 1,
            setOf("a", "b"), revision = 1)
        val catalogue = reviewDispositionCatalogue(listOf(galaxy), setOf("b"))
        assertEquals(catalogue, reviewDispositionCatalogue(listOf(galaxy.copy(atomIds = setOf("b", "new"),
            revision = 2)), setOf("b")))
        assertNotEquals(catalogue, reviewDispositionCatalogue(listOf(galaxy.copy(atomIds = setOf("a"))), setOf("b")))
        assertNotEquals(catalogue, reviewDispositionCatalogue(listOf(galaxy.copy(lockLevel = "FIXED")), setOf("b")))
    }
}
