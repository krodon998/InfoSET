package me.rerere.rikkahub.ui.pages.assistant.detail

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.repository.ReviewChange
import me.rerere.rikkahub.data.repository.ReviewBatchTiming
import me.rerere.rikkahub.data.repository.ReviewNote
import me.rerere.rikkahub.data.repository.ReviewProgress
import me.rerere.rikkahub.data.repository.StarReview
import me.rerere.rikkahub.data.repository.MemoryGalaxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalaxyReviewStatusTest {
    private val report = ReviewReport("review/run/16", "整理账本 16 / 342", "", 0,
        done = false, paused = false, failed = false)

    @Test fun aBusyLibraryBlocksWholeLibraryStartButNotIndependentGalaxyReviews() {
        for (mode in GalaxyReviewMode.entries) {
            assertTrue(mode.canStartWhileLibraryBusy(false))
            assertEquals(!mode.whole, mode.canStartWhileLibraryBusy(true))
        }
    }

    @Test fun timingOnlyCountsSuccessfullyAdvancedMeasuredBatchesAndNeverInventsLegacyTime() {
        val initial = ReviewProgress("run", "g", 1, List(48) { "atom-$it" }, 0, 48)
        assertEquals(null, initial.batchTiming.observedLabel())
        val legacy = initial.advance(0, emptyList(), 0)
        assertEquals(null, legacy.batchTiming.observedLabel())
        val prepared = legacy.copy(pendingPreparationMillis = 3_000L)
        assertEquals(null, prepared.batchTiming.observedLabel())
        val advanced = prepared.advance(1, emptyList(), 0)
        assertEquals(null, advanced.pendingPreparationMillis)
        assertEquals(ReviewBatchTiming(1, 3_000L, 3_000L), advanced.batchTiming)
        assertEquals("已计时 1 批 · 最近准备 3 秒", advanced.batchTiming.observedLabel())
        val finished = advanced.copy(pendingPreparationMillis = 5_000L).advance(2, emptyList(), 0)
        assertEquals("已计时 2 批 · 最近准备 5 秒 · 平均 4 秒", finished.batchTiming.observedLabel())
    }

    @Test fun explainsContentionWithoutSuggestingAnotherStart() {
        assertTrue(report.signal("等待同库任务", ReviewQueue.RUNNING).title.reviewWaitReason()!!.contains("自动继续"))
        assertTrue(report.signal(null, ReviewQueue.RETRYING).title.reviewWaitReason()!!.contains("保存进度"))
        assertEquals(null, report.signal(null, ReviewQueue.RUNNING).title.reviewWaitReason())
    }

    @Test fun initialQueryDoesNotOfferResumeUntilWorkManagerAnswers() {
        val querying = report.signal(null, ReviewQueue.CHECKING)
        assertTrue(querying.checking)
        assertFalse(querying.active)
        val interrupted = report.signal(null, ReviewQueue.MISSING)
        assertFalse(interrupted.checking)
        assertFalse(interrupted.active)
        assertEquals("整理账本 16 / 342 · 已中断，可继续", interrupted.title)
    }

    @Test fun queuedAndRunningCheckpointsHaveDifferentLabelsAndBothAllowPause() {
        val queued = report.signal(null, ReviewQueue.WAITING)
        assertTrue(queued.active)
        assertEquals("整理账本 16 / 342 · 排队中", queued.title)
        val running = report.signal(null, ReviewQueue.RUNNING)
        assertTrue(running.active)
        assertEquals("整理账本 16 / 342 · 运行中", running.title)
        val retrying = report.signal(null, ReviewQueue.RETRYING)
        assertTrue(retrying.active)
        assertEquals("整理账本 16 / 342 · 等待自动重试", retrying.title)
    }

    @Test fun livePhaseIsVisibleDuringLockContentionAndDecisionHandoff() {
        val waiting = report.signal("等待同库任务", ReviewQueue.RUNNING)
        assertEquals("整理账本 16 / 342 · 等待同库任务", waiting.title)
        val deciding = report.copy(label = "上交账本与更新记忆决策 · 第 2 步", pending = 3)
            .signal("正在上交与统合记忆", ReviewQueue.MISSING)
        assertTrue(deciding.active)
        assertEquals("上交账本与更新记忆决策 · 第 2 步 · 正在上交与统合记忆", deciding.title)
    }

    @Test fun persistedPauseFailureAndCompletionOverrideLateWorkerNotifications() {
        val paused = report.copy(label = "已暂停 · 整理账本 16 / 342", paused = true)
        val failed = paused.copy(failed = true)
        val done = report.copy(label = "复核完成 · 58 批", done = true)
        for (queue in ReviewQueue.entries) {
            assertEquals(ReviewSignal(paused.label), paused.signal("旧批次", queue))
            assertEquals(ReviewSignal(failed.label + " · 可重试"), failed.signal("旧批次", queue))
            assertEquals(ReviewSignal(done.label), done.signal("旧批次", queue))
        }
    }

    @Test fun manualMergesCountOnlySuccessfulPairsAndRetainIndividualUndoReceipts() {
        val notes = listOf(ReviewNote("a", 1, merge = "b"), ReviewNote("c", 1, tags = listOf("偏好")),
            ReviewNote("d", 1, merge = "e"), ReviewNote("f", 1, merge = "g"))
        val prior = ReviewChange("x", "已合并", "existing")
        val p = ReviewProgress("run", "g", 1, listOf("a", "b", "c", "d", "e", "f", "g"), 0, 16,
            paused = true, merged = 1, notes = notes, changes = listOf(prior), receipts = listOf(prior.receipt),
            skipped = 30, mergeSkipped = 2)
        val ids = setOf("a", "c", "d")
        val receipts = linkedMapOf("a" to "first", "d" to "second")
        assertEquals("本轮合并 · 成功 1 · 待确认 3 · 跳过 2", p.mergeSummary())
        assertTrue(runCatching { p.confirmedNotes(ids, mapOf("a" to "first")) }.isFailure)
        val updated = p.confirmedNotes(ids, receipts)
        assertTrue(updated.paused)
        assertEquals("本轮合并 · 成功 3 · 待确认 1 · 跳过 2", updated.mergeSummary())
        assertEquals(listOf(notes.last()), updated.notes)
        assertEquals(listOf("existing", "first", "second"), updated.receipts)
        assertEquals(listOf(ReviewChange("d", "已合并", "second"), ReviewChange("a", "已合并", "first"), prior),
            updated.changes)
        assertTrue(runCatching { updated.confirmedNotes(ids, receipts) }.isFailure)
        val undone = updated.withUndo(updated.changes.first(), "undo-second")
        assertEquals(2, undone.merged)
        assertFalse(undone.changes.first().canUndo)
        assertTrue(undone.changes[1].canUndo)
        assertEquals("本轮合并 · 成功 2 · 待确认 0 · 跳过 3", undone.dismiss(setOf("f")).mergeSummary())
    }

    @Test fun allVisibleCandidatesIncludesDeletionAndDifferentMentionTimes() {
        val atom = MemoryAtom("a", "home", "我喜欢蓝色", occurredAt = 1L, createdAt = 1L, updatedAt = 1L)
        val merge = StarReview(atom, merge = atom.copy(id = "b", occurredAt = 2L))
        val deletion = StarReview(atom.copy(id = "c"), retireReason = "重复")
        assertTrue(merge.differentMentionTimes)
        assertEquals(setOf("a", "c"), reviewBulkIds(listOf(merge, deletion)))
    }

    @Test fun draftMoveAndDeleteDoNotRewriteOriginalSourceVersionOrOperation() {
        val atom = MemoryAtom("a", "home", "真实原话", createdAt = 1L, updatedAt = 2L)
        val first = MemoryGalaxy("g1", "home", "第一处", null, null, "owner", 1, 1, emptySet())
        val second = first.copy(id = "g2", name = "第二处", revision = 4)
        val original = StarReview(atom, move = first)
        val edited = original.withDraft(ReviewCandidateDraft(move = second, text = "ignored"))
        assertEquals(first, original.move)
        assertEquals(second, edited.move)
        assertEquals(atom, edited.atom)
        assertEquals(null, edited.retireReason)
        val delete = StarReview(atom, retireReason = "旧理由")
        val revised = delete.withDraft(ReviewCandidateDraft(text = "新理由", move = second))
        assertEquals("旧理由", delete.retireReason)
        assertEquals("新理由", revised.retireReason)
        assertEquals(atom, revised.atom)
        assertEquals(null, revised.move)
    }

    @Test fun attentionRowsIncludeHiddenSuggestionsAndUnfinishedAtomsOnce() {
        val p = ReviewProgress("run", "g", 1, listOf("a", "b", "c", "d"), 0, 4,
            notes = listOf(ReviewNote("a", 1), ReviewNote("b", 1, merge = "c")),
            outputDeferredIds = setOf("c", "d"), historyInvalidatedIds = setOf("d"),
            uncertainRoomIds = setOf("c"))
        assertEquals(mapOf(
            "b" to "建议已失效",
            "c" to "建议已失效 · 本轮未完成 · 写入待核",
            "d" to "本轮未完成 · 旧记录待核",
        ), reviewAttentionAtoms(p, setOf("a")))
        assertTrue(reviewAttentionAtoms(null, emptySet()).isEmpty())
    }

    @Test fun progressReadsOnlyPendingBodiesEvenForLargeRunningLedgers() {
        val ids = List(10_000) { "member-$it" }
        val members = ids.toSet()
        val p = ReviewProgress("run", "g", 1, ids, 0, 16, completed = 625, ledgerIds = ids,
            ledgerCursor = 32, notes = listOf(ReviewNote("pending", 1)))
        assertTrue(reviewMemberIds(members, false, null, false).isEmpty())
        assertEquals(setOf("pending"), reviewMemberIds(members, true, p, false))
        assertEquals(setOf("pending"), reviewMemberIds(members, true, p.copy(ledgerCursor = ids.size, pendingDecision = true), false))
        assertEquals(members, reviewMemberIds(members, true, null, false))
    }

    @Test fun runningReviewLoadsOnlyPendingPairsNotAllMembers() {
        val members = List(10_000) { "member-$it" }.toSet()
        val p = ReviewProgress("run", "g", 1, members.toList(), 0, 16, completed = 625,
            ledgerIds = members.toList(), ledgerCursor = 32,
            notes = List(5_000) { ReviewNote("note-$it", 1, merge = "moved-$it") },
            changes = listOf(ReviewChange("former", "已合并", "receipt")))
        val actualPending = p.notes.flatMap { listOfNotNull(it.id, it.merge) }.toSet()
        assertEquals(actualPending, reviewMemberIds(members, true, p, false))
        assertEquals(actualPending, reviewMemberIds(members, true, p.copy(ledgerCursor = members.size,
            pendingDecision = true), false))
        assertTrue(reviewMemberIds(members, true, p, false).intersect(members).isEmpty())
        // History is an explicit read; only referenced rows are selected, never all members.
        assertEquals(setOf("former"), reviewMemberIds(members, true, p, true))
    }

    @Test fun activeReviewAcknowledgesOnlyConfirmedCandidateAndKeepsOtherNotes() {
        val pending = ReviewNote("other", 2, retireReason = "stale")
        val p = ReviewProgress("run", "g", 1, listOf("one", "two", "other"), 0, 16,
            notes = listOf(ReviewNote("one", 1, merge = "two"), pending))
        val result = p.confirmedNotes(setOf("one"), mapOf("one" to "receipt"))
        assertEquals(listOf(pending), result.notes)
        assertEquals(p.completed, result.completed)
        assertEquals(p.generation, result.generation)
        assertFalse(result.paused)
        assertTrue(runCatching { result.confirmedNotes(setOf("one"), mapOf("one" to "duplicate")) }.isFailure)
    }

    @Test fun pausedAndCompletedReviewsLoadBothSidesOfEachPendingPair() {
        val p = ReviewProgress("run", "g", 1, listOf("one", "two"), 0, 16,
            notes = listOf(ReviewNote("one", 1, merge = "moved"), ReviewNote("other", 1)))
        for (stable in listOf(p.copy(paused = true), p.copy(completed = p.total))) {
            assertEquals(setOf("one", "moved", "other"), reviewMemberIds(p.ids.toSet(), true, stable, false))
        }
    }

    @Test fun undoHistoryIncludesFormerMembersWithoutLoadingOtherAtoms() {
        val p = ReviewProgress("run", "g", 1, listOf("one", "two"), 0, 16, paused = true,
            notes = listOf(ReviewNote("two", 1)), changes = listOf(
                ReviewChange("former", "已改写", "a"), ReviewChange("former", "已归类", "b")))
        assertEquals(setOf("former"), reviewMemberIds(p.ids.toSet(), true, p, true))
        assertEquals(setOf("two"), reviewMemberIds(p.ids.toSet(), true, p, false))
    }
}
