package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class CrossGalaxyDecisionPlannerTest {
    private val completed = ReviewProgress("completed", "g", 1, listOf("a"), 0, Int.MAX_VALUE,
        completed = 1, processedCursor = 1, fullReview = true, pageEnds = listOf(1),
        frozenMembers = mapOf("a" to setOf("g")), verified = setOf("a"),
        retainedReasons = mapOf("a" to "independent"), originalStamps = mapOf("a" to "proof"),
        globalDecisionDeferred = true)

    @Test fun onlyCompletedScopedFullReviewCanContributeNotAnUncertainOrWholeLibraryRun() {
        // A scoped review legitimately leaves the global decision deferred;
        // that is exactly why its independent local completion is reusable.
        assertTrue(completed.isCompletedScopedDecisionInput())
        assertFalse(completed.copy(fullReview = false).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(wholeLibrary = true).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(paused = true).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(pendingDecision = true).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(uncertainWork = ReviewUncertainWork.MODEL_DISPATCH).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(outputDeferredIds = setOf("a")).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(historyInvalidatedIds = setOf("a")).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(uncertainRoomIds = setOf("a")).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(frozenMembers = emptyMap()).isCompletedScopedDecisionInput())
    }

    @Test fun complementaryPairIsTwoCompleteStatementsNotEquivalenceOrASharedGenericLabel() {
        fun row(id:String, text:String) = me.rerere.rikkahub.data.model.MemoryAtom(id,"fixture",text,
            topic="偏好", tags=listOf("偏好"),sourceKind="CHAT",sourceRef="source-$id",sourceExcerpt=text,createdAt=1,updatedAt=1)
        val a=row("a","我读纸书时会在页边写批注")
        val b=row("b","我读电子书时会导出批注")
        val unrelated=row("c","我喜欢低音提琴")
        fun proofs(rows: List<me.rerere.rikkahub.data.model.MemoryAtom>) = rows.associate { r ->
            r.id to ReviewClaimAttribution("USER",requireNotNull(r.sourceRef),true,atomDigest(r.statement)) }
        val evidence=proofs(listOf(a,b,unrelated))
        assertNull(crossThemeText(a,unrelated,evidence))
        assertFalse(verifiedCrossGalaxyFact(a,b,evidence))
        assertEquals(a.statement+"\n"+b.statement,crossThemeText(a,b,evidence))
        val homes=mapOf("a" to setOf("paper"),"b" to setOf("digital"),"c" to setOf("music"))
        assertEquals(listOf(setOf("a","b")),complementaryCrossPairs(listOf(a,b,unrelated),homes,evidence,emptySet(),8)
            .map { it.map { r -> r.id }.toSet() })
        assertTrue(complementaryCrossPairs(listOf(a,b),homes,evidence,setOf("a"),8).isEmpty())
        assertNull(crossThemeText(a,b,evidence - a.id))
        assertNull(crossThemeText(a,b,evidence+(b.id to evidence.getValue(b.id).copy(authorKey="ASSISTANT:other"))))
    }
    @Test fun aRefusedPartnerDoesNotHideAnotherPartnerAndAnUnverifiedParaphraseIsInspectionOnly() {
        fun row(id:String, text:String) = me.rerere.rikkahub.data.model.MemoryAtom(id,"fixture",text,topic="工作坊用纸",
            tags=listOf("约定"),sourceKind="CHAT",sourceRef="source-$id",sourceExcerpt="工作坊用粗纹纸做贺卡。",createdAt=1,updatedAt=1)
        val a=row("a","隐希望工作坊以粗纹纸制卡"); val b=row("b","隐希望工作坊以粗纹纸做明信片")
        val c=row("c","隐希望工作坊以粗纹纸做书签")
        val rows=listOf(a,b,c)
        val claims=rows.associate { r -> r.id to ReviewClaimAttribution("USER",requireNotNull(r.sourceRef),false,atomDigest(r.statement)) }
        val reports=rows.associate { r -> r.id to setOf("home-"+r.id) }
        assertTrue(executableCrossPairs(rows,reports,claims).isEmpty())
        assertTrue(complementaryCrossPairs(rows,reports,claims,emptySet(),8).isEmpty())
        assertTrue(relatedCrossHint(a,b,claims))
        val proposals=complementaryCrossPairs(rows,reports,claims,emptySet(),8,
            allowPair={ x,y -> setOf(x.id,y.id)!=setOf("a","b") },hintsOnly=true)
        assertEquals(setOf("a","c"),proposals.single().mapTo(hashSetOf()) { it.id })
        assertFalse(relatedCrossHint(a,b,claims+("b" to claims.getValue("b").copy(authorKey="another"))))
    }

}
