package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class ReviewProgressTest {
    @Test fun receiptCountsVisitedQueueEntriesNotLiveMembersOrCompletedTimesBatchSize() {
        val p = ReviewProgress("r", "g", 1, listOf("first", "second", "first"), 0, Int.MAX_VALUE,
            completed = 1, processedCursor = 1)
        assertEquals("本轮复核 · 1/3 项", p.workCountLabel)
        assertEquals("上轮复核 · 3/3 项", p.advance(1, emptyList(), 0).workCountLabel)
        val restarted = ReviewProgress("r2", "g", 2, listOf("second"), 0, Int.MAX_VALUE)
        assertEquals("本轮复核 · 0/1 项", restarted.workCountLabel)
        assertEquals("本轮复核 · 1/3 项", p.workCountLabel)
    }

    @Test fun affectedGalaxyScopePersistsAndCanReportDeferredGlobalDecision() {
        val scoped = ReviewProgress("run", "source", 1, emptyList(), 0, Int.MAX_VALUE,
            pendingDecision = true, affectedGalaxyIds = setOf("source"))
            .affectedBy(setOf("destination"))
        val completed = scoped.advanceDecision(0, true, deferred = true)
        assertEquals(setOf("source", "destination"), completed.affectedGalaxyIds)
        assertTrue(completed.done)
        assertTrue(completed.globalDecisionDeferred)
        assertTrue(completed.label.contains("待其他星系整理"))
        val verified = scoped.copy(ledgerIds = listOf("fact")).advanceLedger(0, writes = 0, verified = 1)
        assertEquals(1, verified.ledgerVerifiedCount)
        assertEquals(0, verified.ledgerWrites)
        assertTrue(verified.readyForDecision)
        val legacy = scoped.copy(affectedGalaxyIds = null)
        assertNull(legacy.affectedBy(setOf("destination")).affectedGalaxyIds)
    }

    @Test fun stageLabelsNeverClaimDeferredDecisionOrUnresolvedReviewIsDone() {
        val p = ReviewProgress("r", "g", 1, listOf("a"), 0, 1,
            completed = 1, processedCursor = 1, fullReview = true, pageEnds = listOf(1),
            pendingDecision = true, affectedGalaxyIds = setOf("g"), ledgerIds = listOf("a"),
            ledgerCursor = 1, ledgerVerifiedCount = 1)
        assertEquals("汇总星系账本", p.stageLabels[2])
        val deferred = p.advanceDecision(0, true, deferred = true)
        assertTrue(deferred.done)
        assertEquals("另行更新决策", deferred.stageLabels[2])
        assertFalse(deferred.stageLabels[2].startsWith("✓"))
        val missing = deferred.copy(outputDeferredIds = setOf("a"))
        assertEquals(listOf("原子待核", "账本待核", "另行更新决策"), missing.stageLabels)
        val pending = deferred.copy(notes = listOf(ReviewNote("a", 1L, rewrite = "隐喜欢阅读")))
        assertEquals("原子待确认", pending.stageLabels[0])
        val committedDecision = p.advanceDecision(0, true, deferred = false)
        assertEquals("✓ 更新决策", committedDecision.stageLabels[2])
    }

    @Test fun arrivingMemberStartsAfterPartialBatchAndPauseCommitsFirst() {
        val first = ReviewProgress("r", "g", 1, listOf("a"), 0, Int.MAX_VALUE,
            pendingDecision = true, followNewMembers = true, observedStamps = mapOf("a" to "v1"))
        val requested = first.copy(pauseRequested = true)
        assertTrue(requested.accepts("r", 0, 0, 0, 0))
        val next = requested.advance(0, emptyList(), 0)
        val atoms = listOf("a", "b").map {
            me.rerere.rikkahub.data.model.MemoryAtom(it, "m", it, createdAt = 1, updatedAt = 1)
        }
        val tail = next.followTail(atoms, listOf(ReviewIdentity("a", "v1", emptyList()),
            ReviewIdentity("b", "v1", emptyList())), setOf("a"))
        assertEquals(listOf("b"), tail.batch)
        assertEquals(2, tail.total)
        assertEquals(1, tail.completed)
        assertTrue(tail.pauseWith().paused)
        assertFalse(tail.pauseWith().pauseRequested)
    }

    @Test fun progressExplainsWhichUnitIsBeingProcessedIncludingRestoredReviews() {
        val first = ReviewProgress("r", "g", 1, listOf("a", "b"), 0, 16, pendingDecision = true)
        assertEquals(0, first.stageIndex)
        val ledger = first.copy(completed = 1, ledgerIds = listOf("a"))
        assertEquals(1, ledger.stageIndex)
        assertTrue(ledger.label.contains("0 / 1 颗"))
        val decision = ledger.advanceLedger(0, 1)
        assertEquals(2, decision.stageIndex)
        assertEquals(2, decision.pauseWith().stageIndex)
        assertEquals(3, decision.advanceDecision(0, true).stageIndex)
        assertEquals(2, first.copy(completed = 1).stageIndex)
    }

    @Test fun matchingAcrossSixteenKeepsTheSelectionAndNeedsTheOriginalMergeChecks() {
        val original = List(33) { atom("id$it", "不同事项 $it") }.toMutableList()
        original[15] = atom("one", "我喜欢蓝色").copy(sourceKind = "CHAT", sourceRef = "window#one", tags = listOf("偏好"))
        original[16] = atom("two", "我喜欢蓝色").copy(sourceKind = "CHAT", sourceRef = "window#two", tags = listOf("偏好"))
        original[10] = atom("other", "我偏爱紫色")
        original[32] = atom("third", "我喜欢紫色")
        val ordered = reviewOrder(original)
        assertEquals(original.map { it.id }.sorted(), ordered.map { it.id }.sorted())
        assertEquals(listOf("one", "two", "other", "third"), ordered.take(4).map { it.id })
        // Ordering is only retrieval. Even identical text cannot trigger an automatic
        // merge without current source ownership and an exact same-speaker statement.
        assertTrue(ordered.chunked(16).flatMap(::exactPairs).isEmpty())
        fun proofs(secondAuthor: String): Map<String, ReviewClaimAttribution> =
            original.filter { it.id in setOf("one", "two") }.associate { a ->
                val ref = requireNotNull(a.sourceRef)
                val line = EvidenceLine(ref, a.statement, null, atomDigest(a.statement))
                val proof = ReviewSourceProof(line, "synthetic-grant", "clock",
                    authorKey = if (a.id == "two") secondAuthor else "USER")
                a.id to requireNotNull(reviewClaimAttribution(a, setOf("CHAT" to ref), mapOf(ref to proof)))
            }
        val pairs = ordered.chunked(16).flatMap { exactPairs(it, proofs("USER")) }
        assertEquals("two", pairs.single().merge)
        assertTrue(ordered.chunked(16).flatMap { exactPairs(it, proofs("ASSISTANT")) }.isEmpty())
        assertTrue(exactPairs(original.take(16), proofs("USER")).isEmpty())
        assertEquals(ordered, reviewOrder(original))
    }

    @Test fun separateMessageDatesNeverAutoMergeAndDismissingCountsOnce() {
        val a = atom("a", "我喜欢蓝色").copy(sourceKind = "CHAT", tags = listOf("偏好"), occurredAt = 10,
            change = "与长期账本对照后保留的聊天原话")
        val b = a.copy(id = "b", occurredAt = 100)
        assertTrue(repeatedLedgerPreference(a, b))
        assertFalse(repeatedLedgerPreference(a, b.copy(event = "聚会")))
        assertFalse(repeatedLedgerPreference(a, b.copy(statement = "我不喜欢蓝色")))
        assertFalse(repeatedLedgerPreference(a, b.copy(change = null)))
        assertFalse(repeatedLedgerPreference(a, b.copy(pinned = true)))
        assertNull(mergeText(a, b))
        assertTrue(exactPairs(listOf(a, b)).isEmpty())
        val p = ReviewProgress("r", "g", 1, listOf("a", "b"), 0, 2, paused = true,
            notes = listOf(ReviewNote("a", 1, merge = "b", mergeVersion = 1)))
        assertEquals(1, p.dismiss(setOf("a")).dismiss(setOf("a")).mergeSkipped)
    }

    @Test fun legacyProgressResumesFromExactCursorAndRejectsOldJobsAfterPause() {
        val old = """{"run":"r","source":"g","revision":1,"ids":["a"],"offset":0,"portion":1,
            "completed":1,"ledgerIds":["a","b"],"ledgerCursor":1,"pendingDecision":true}"""
        val p = kotlinx.serialization.json.Json.decodeFromString(ReviewProgress.serializer(), old)
        assertTrue(p.accepts("r", 1, 1, 0, 0))
        assertEquals(listOf("b"), p.ledgerBatch)
        val paused = p.pauseWith()
        assertFalse(paused.accepts("r", 1, 1, 0, 0))
        assertTrue(runCatching { paused.advanceLedger(1, 1) }.isFailure)
        val resumed = paused.copy(paused = false)
        assertFalse(resumed.accepts("r", 1, 1, 0, 0))
        assertTrue(resumed.accepts("r", 1, 1, 0, 1))
        assertFalse(resumed.accepts("old", 1, 1, 0, 1))
        assertFalse(resumed.accepts("r", 1, 0, 0, 1))
    }

    @Test fun multipleHandoffPagesNeverReplayACompletedPageOrFinishEarly() {
        val first = ReviewProgress("r", "g", 1, listOf("a"), 0, 1, completed = 1, pendingDecision = true)
        assertTrue(runCatching { first.advance(1, emptyList(), 0) }.isFailure)
        val second = first.advanceDecision(0, false)
        assertFalse(second.done)
        assertTrue(second.readyForDecision)
        assertFalse(second.accepts("r", 1, 0, 0, 0))
        assertTrue(second.accepts("r", 1, 0, 1, 0))
        assertTrue(runCatching { second.advanceDecision(0, true) }.isFailure)
        assertTrue(runCatching { second.pauseWith().advanceDecision(1, true) }.isFailure)
        val done = second.advanceDecision(1, true)
        assertTrue(done.done)
        assertFalse(done.accepts("r", 1, 0, 2, 0))
    }

    private fun atom(id: String, text: String = "一起看月亮的约定") =
        MemoryAtom(id, "shared", text, createdAt = 0, updatedAt = 1)

    @Test fun mergeAndStandaloneDeleteHaveIndependentApproval() {
        val p = ReviewProgress("r", "g", 1, listOf("a", "b"), 0, 2)
        val delete = ReviewNote("a", 1, retireReason = "原文没有对应事实")
        assertTrue(p.requiresDeleteApproval(delete))
        assertFalse(p.requiresDeleteApproval(ReviewNote("a", 1, merge = "b", mergeVersion = 1)))
        assertFalse(p.copy(allowDelete = true).requiresDeleteApproval(delete))
        assertTrue(p.copy(allowDelete = true).advance(0, emptyList(), 0).allowDelete)
    }

    @Test fun dismissRequiresStableSnapshotAndPreservesEarlierLedgerWrites() {
        val p = ReviewProgress("r", "g", 1, listOf("a", "b"), 0, 2,
            ledgerIds = listOf("earlier", "a", "b"), ledgerCursor = 1, notes = listOf(
                ReviewNote("a", 1, retireReason = "无效"), ReviewNote("b", 1, tags = listOf("偏好"))))
        val active = p.dismiss(setOf("a"))
        assertEquals(listOf("b"), active.notes.map { it.id })
        assertEquals(listOf("earlier", "b"), active.ledgerIds)
        assertEquals(1, active.ledgerCursor)
        assertEquals(1, active.skipped)
        assertEquals(active, active.dismiss(setOf("a")))
    }

    @Test fun ledgerReadsOnlySuggestedOrdinalsAndItsOwnResumePoint() {
        val response = """{"changes":[],"ledger":[1,1,9,"2",-1,0,3,4,2]}"""
        assertEquals(listOf(1, 0, 3, 4, 2), reviewLedgerOrdinals(response, 5))
        assertTrue(reviewLedgerOrdinals("""{"changes":[]}""", 5).isEmpty())
        val ids = List(20) { "a$it" }
        var p = ReviewProgress("run", "galaxy", 1, ids, 0, Int.MAX_VALUE, completed = 2, ledgerIds = ids)
        assertTrue(p.bindingLedger)
        assertFalse(p.done)
        assertEquals(ids.take(16), p.ledgerBatch)
        p = p.advanceLedger(0, 1)
        assertTrue(runCatching { p.advanceLedger(0, 1) }.isFailure)
        assertEquals(ids.drop(16), p.ledgerBatch)
        p = p.advanceLedger(16, 2)
        assertTrue(p.done)
        assertEquals(3, p.ledgerWrites)
    }

    @Test fun oldAndNewReceiptsUndoExactlyOnce() {
        val merge = ReviewChange("a", "已合并", "one")
        val edit = ReviewChange("b", "已改写", "two", operation = "memory_atom_batch")
        val retire = ReviewChange("c", "已移除", "three", operation = "memory_atom_batch")
        val changes = listOf(merge, edit, retire)
        var p = ReviewProgress("run", "galaxy", 1, listOf("a", "b", "c"), 0, 80,
            completed = 1, merged = 1, rewritten = 1, retired = 1, changes = changes)
        assertEquals("memory_atom_merge", merge.undoAction)
        for (item in changes) {
            p = p.withUndo(item, "undo-" + item.receipt)
            assertTrue(runCatching { p.withUndo(item, "again") }.isFailure)
        }
        assertEquals(0, p.merged + p.rewritten + p.retired)
        assertTrue(p.changes.none { it.canUndo })
    }

    @Test fun reopeningAfterThirteenBatchesKeepsReceiptsAndNeverReplaysACompletedBatch() {
        val ids = List(928) { "a$it" }
        var p = ReviewProgress("run", "galaxy", 1, ids, 0, Int.MAX_VALUE)
        assertEquals(58, p.total)
        repeat(13) { i -> p = p.advance(i, listOf(ReviewNote(p.batch.first(), 1)), 0) }
        val saved = p.copy(paused = true, merged = 5, receipts = listOf("receipt"))
        assertTrue(runCatching { saved.advance(13, emptyList(), 0) }.isFailure)
        p = saved.copy(paused = false)
        assertEquals(13, p.notes.size)
        assertEquals("a208", p.batch.first())
        assertTrue(runCatching { p.advance(12, emptyList(), 0) }.isFailure)
        assertTrue(runCatching { p.advance(13, listOf(ReviewNote("a0", 1)), 0) }.isFailure)
        val remaining = mutableListOf<String>()
        while (!p.done) {
            remaining += p.batch
            p = p.advance(p.completed, emptyList(), 0)
        }
        assertEquals(ids.drop(208), remaining)
        assertEquals(listOf("receipt"), p.receipts)
        assertEquals(5, p.merged)
        assertTrue(runCatching { p.advance(58, emptyList(), 0) }.isFailure)
    }

    @Test fun mergesNeedTwoDistinctEditableCompatibleFacts() {
        val a = atom("a")
        val b = atom("b")
        assertEquals(a.statement, mergeText(a, b))
        // Equal text is a planning hint, never an automatic merge grant.
        assertTrue(exactPairs(listOf(a, b, atom("c"))).isEmpty())
        for (other in listOf(a, b.copy(pinned = true), b.copy(sourceKind = "MARKDOWN"),
            b.copy(memoryId = "other"), b.copy(occurredAt = 20), b.copy(people = listOf("another")),
            b.copy(statement = "不一起看月亮的约定"), b.copy(statement = "一起看月亮的约定2"))) {
            assertTrue(exactPairs(listOf(a, other)).isEmpty())
            assertNull(mergeText(a, other))
        }
        val another = b.copy(statement = "一起看月亮的约定。")
        assertEquals(a.statement + "\n" + another.statement, mergeText(a, another))
    }

    @Test fun supplementalSourceOrMembershipChangesDirtyOnlyAffectedRows() {
        val a = atom("a").copy(sourceKind = "CHAT", sourceRef = "w#a")
        val b = atom("b").copy(sourceKind = "CHAT", sourceRef = "w#b")
        val primary = "CHAT" to "w#a"
        val legacy = reviewIdentity(a, "g", listOf("g"), emptySet())
        assertEquals(legacy, reviewIdentity(a, "g", listOf("g"), setOf(primary)))
        val extra = reviewIdentity(a, "g", listOf("g"), setOf(primary, "CHAT" to "w#second"))
        val moved = reviewIdentity(a, "g", listOf("g", "g2"), setOf(primary))
        assertNotEquals(legacy.stamp, extra.stamp)
        assertNotEquals(legacy.stamp, moved.stamp)
        val untouched = reviewIdentity(b.copy(statement = "其他"), "g", listOf("g"), emptySet())
        val saved = ReviewIndex("same", mapOf(a.id to legacy.stamp, b.id to untouched.stamp))
        assertTrue(incrementalReview(listOf(legacy, untouched), saved, "same").isEmpty())
        assertEquals(setOf(a.id), incrementalReview(listOf(extra, untouched), saved, "same"))
        assertEquals(setOf(a.id), incrementalReview(listOf(moved, untouched), saved, "same"))
    }

    @Test fun complementaryThemeSynthesisPreservesBothAnchorsAndSeparateEvents() {
        val first = atom("a", "偏好蓝色星图").copy(topic = "视觉偏好", sourceKind = "CHAT",
            sourceRef = "w#a", sourceExcerpt = "隐：「偏好蓝色星图」", tags = listOf("偏好"))
        val second = first.copy(id = "b", statement = "偏好柔和光环",
            sourceRef = "w#b", sourceExcerpt = "隐：「偏好柔和光环」")
        val summary = "偏好蓝色星图、柔和光环"
        assertTrue(themeEligible(first, second))
        assertTrue(autoSynthesizable(first, second, summary, "theme"))
        assertEquals(summary, synthesisText(first, second, summary, "theme"))
        assertNull(synthesisText(first, second, first.statement, "theme"))
        assertNull(synthesisText(first, second, first.statement + "\n" + second.statement, "theme"))
        assertNull(synthesisText(first, second, summary + " 100 倍", "theme"))
        assertNull(synthesisText(first, second.copy(event = "独立的旅行"), summary, "evolution"))
        assertFalse(themeEligible(first, second.copy(pinned = true)))
        assertFalse(themeEligible(first, second.copy(memoryId = "other")))
        val later = second.copy(occurredAt = 100L)
        assertTrue(themeEligible(first, later))
        assertEquals(summary, synthesisText(first, later, summary, "evolution"))
        assertFalse(autoSynthesizable(first, later, summary, "evolution"))
        val ordered = reviewOrder(listOf(first, atom("unrelated", "其他"), second))
        assertEquals(listOf(first, second), ordered.take(2))
        assertEquals(listOf(first, second), themeReviewPages(ordered).first().take(2))
    }

    @Test fun contextHasABoundAndCannotCrossAConversationOrLeakAnExcludedAtom() {
        val related = List(32) { atom("a$it", "一起看月亮的约定 第${it}项") }
        val refs = memoryReferences(related, mapOf("a0" to "conversation:private"), emptySet(),
            "一起看月亮的约定", setOf("a1"))
        assertEquals(4, refs.lines().size)
        assertFalse(refs.contains("第0项"))
        assertFalse(refs.contains("第1项"))
    }

    @Test fun onlyExplicitSuggestionsSurviveAndDeletionNeverRunsFromRawJSON() {
        val changes = parseGalaxyReview("""{"changes":[{"n":0,"rewrite":"改过的全文"},
            {"n":1,"retire_reason":"无意义片段"},{"n":2,"delete":true},
            {"n":2,"merge":1},{"n":3,"tags":["旅行"]},{"n":3,"move":1}]}""", 4, 2)
        assertEquals(listOf(0, 1, 3), changes.map { it.index })
        assertEquals("改过的全文", changes[0].rewrite)
        assertEquals("无意义片段", changes[1].retireReason)
    }

    @Test fun unrelatedPrivateOrEmotionalPinsCannotEnterDreamReferences() {
        val pins = listOf(atom("a", "私密日记"), atom("b", "情绪低落"), atom("c", "成人内容"),
            atom("d", "已归档旁支摘要"), atom("e", "约定").copy(sourceExcerpt = "私密"))
        assertEquals("", memoryReferences(pins.map { it.copy(pinned = true) }, emptyMap(), emptySet(), "约定"))
    }
    @Test fun emptySuggestionPageStillRequiresFinalHandoff() {
        val p = ReviewProgress("run", "g", 1, listOf("a"), 0, 1, pendingDecision = true)
            .advance(0, emptyList(), 0)
        assertTrue(p.readyForDecision)
        assertFalse(p.done)
        assertTrue(p.copy(pendingDecision = false).done)
    }
}
