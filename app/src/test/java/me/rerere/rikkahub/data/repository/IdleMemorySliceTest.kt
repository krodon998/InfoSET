package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.*
import org.junit.Test

class IdleMemorySliceTest {
    @Test fun approvingPendingCandidatesDoesNotInvalidateAlreadyPaidExtraction() {
        val cursor = AtomCursor(position = 20, anchor = "last", digest = "summary", inputEpoch = "one")
        assertTrue(cursor.sameExtractionInput(cursor.copy(receipts = listOf("new"), reviewCount = 1, pauseRequested = true)))
        assertFalse(cursor.sameExtractionInput(cursor.copy(inputEpoch = "reset")))
        assertFalse(cursor.sameExtractionInput(cursor.copy(position = 21)))
    }

    @Test fun afterFailedOrganizationResumeTheSavedBatchEvenAtEndOfWindow() {
        val batch = IdleReviewBatch("attempt", setOf("w#7"), setOf("one", "two", "three"))
        val cursor = AtomCursor(position = 7, anchor = "7", receipts = listOf("commit"), orbit = 4, idleBatch = batch)
        val failed = cursor.finishIdle(batch, success = false, more = false)
        assertTrue(failed.paused)
        assertEquals(4, failed.orbit)
        assertEquals(batch, failed.idleBatch)
        assertEquals(cursor.receipts, failed.receipts)
        val candidates = listOf("one", "two", "three", "new").map {
            MemoryAtom(it, "book", it, sourceRef = "w#7", createdAt = 1, updatedAt = 1,
                state = if (it == "three") MemoryAtomState.TOMBSTONED else MemoryAtomState.ACTIVE)
        }
        assertEquals(setOf("one"), batch.remaining(candidates, emptySet(), setOf("two"), failed.orbit))
        val resumed = failed.copy(paused = false)
        val completed = resumed.finishIdle(batch, success = true, more = false)
        assertNull(completed.idleBatch)
        assertEquals(7, completed.position)
        assertEquals(5, completed.orbit)
        assertTrue(completed.paused)
        assertEquals("已读完 · 已暂停", completed.status)
        assertEquals(completed, completed.finishIdle(batch, success = true, more = true))
    }

    @Test fun newerMessagesAndExplicitPausesDoNotLosePendingWork() {
        val batch = IdleReviewBatch("a", setOf("w#5"), setOf("one"))
        val cursor = AtomCursor(position = 5, orbit = Int.MAX_VALUE, idleBatch = batch)
        val paused = cursor.copy(paused = true)
        assertEquals(paused, paused.finishIdle(batch, success = true, more = true))
        assertEquals(cursor, cursor.finishIdle(batch.copy(key = "old"), success = true, more = true))
        val done = cursor.finishIdle(batch, success = true, more = true)
        assertFalse(done.paused)
        assertNull(done.idleBatch)
        assertEquals(0, done.orbit)
    }

    @Test fun unchangedHistoricalAtomsAreNotSampledEveryBatch() {
        val stars = (1..1000).map { i -> MemoryAtom("s$i", "book", "text$i", sourceRef = "w#$i", createdAt = 1, updatedAt = 1) }
        val assigned = stars.mapTo(hashSetOf()) { it.id }
        val keys = stars.map { ReviewIdentity(it.id, "v1", listOf(it.id)) }
        val first = idleMemoryDelta(stars, assigned, setOf("s1"), setOf("w#1000"), keys, null)
        assertEquals(setOf("s1000"), first.selected)
        val saved = first.baseline + ("s1000" to "v1")
        val next = idleMemoryDelta(stars, assigned, setOf("s1"), emptySet(), keys, saved)
        assertTrue(next.selected.isEmpty())
        assertEquals(0, next.dirtyCount)
        val sameSourceAgain = idleMemoryDelta(stars, assigned, setOf("s1"), setOf("w#1000"), keys, saved)
        assertEquals(0, sameSourceAgain.dirtyCount)
        assertTrue(sameSourceAgain.selected.isEmpty())
        val edited = keys.map { if (it.id == "s50") it.copy(stamp = "v2") else it }
        val delta = idleMemoryDelta(stars, assigned, setOf("s1"), emptySet(), edited, saved)
        assertEquals(setOf("s50"), delta.selected)
        assertEquals(1, delta.dirtyCount)
    }

    @Test fun everyFreshAtomGetsOneCheckpointBeforeLaterMessages() {
        val rows = (1..59).map { MemoryAtom("id$it", "book", "star", sourceRef = "w#1", createdAt = 1, updatedAt = 1) }
        val plan = IdleReviewBatch("q", setOf("w#1"))
        val ids = plan.remaining(rows, emptySet(), setOf("id13"), 0)
        assertEquals(58, ids.size)
        var cursor = AtomCursor(position = 42, idleBatch = plan.copy(selected = ids))
        val seen = mutableSetOf<String>()
        repeat(4) { n ->
            val batch = requireNotNull(cursor.idleBatch)
            val group = batch.remaining(rows.reversed(), emptySet(), emptySet(), 0).take(16).toSet()
            if (n == 1) {
                cursor = cursor.finishIdle(batch, false, false, group, retry = true)
                assertFalse(cursor.paused)
                assertEquals(batch, cursor.idleBatch)
            }
            assertTrue(seen.intersect(group).isEmpty())
            seen.addAll(group)
            cursor = cursor.finishIdle(batch, true, false, group)
            assertEquals(42, cursor.position)
        }
        assertEquals(ids, seen)
        assertTrue(cursor.paused)
        assertEquals(1, cursor.orbit)
        assertNull(cursor.idleBatch)
        assertTrue(retryIdleFailure("HTTP 503"))
        assertTrue(retryIdleFailure("SocketTimeoutException"))
        assertFalse(retryIdleFailure("503 Subscription Sharing usage limit"))
        assertFalse(retryIdleFailure("额度已用完"))
    }
    @Test fun nightlyDriftPlansAll323AndNeverBlessesLegacyGenericReviewOrUnconfirmedReceipts() {
        val live = (1..323).associate { "drift-$it" to "evidence-$it" }
        val prior = mapOf("drift-1" to "evidence-1", "drift-2" to "old-evidence")
        val requested = pendingNightDrifters(live, prior)
        assertEquals(322, requested.size)
        assertFalse("drift-1" in requested)
        assertTrue("drift-2" in requested)
        val batch = IdleReviewBatch("night", emptySet(), driftPending = requested, driftInFlight = true,
            driftRuntimeTask = "memory:lib:actor:123:2:night:MEMORY_ORGANIZE:0:0")
        var cursor = AtomCursor(position = 7, idleBatch = batch, nightDriftStamps = prior,
            idleReviewStamps = live)
        val first = requested.keys.take(60).toSet()
        val placed = first.take(20).associateWith { "new-membership" }
        val kept = (first - placed.keys).associateWith { requested.getValue(it) }
        cursor = cursor.confirmNightDriftPage("night", first, kept, placed)
        assertEquals(262, cursor.idleBatch!!.driftPending!!.size)
        assertFalse(cursor.idleBatch!!.driftInFlight)
        assertNull(cursor.idleBatch!!.driftRuntimeTask)
        assertTrue(first.none { it in cursor.idleBatch!!.driftPending!! })
        assertEquals("new-membership", cursor.idleReviewStamps!![placed.keys.first()])
        val next = requireNotNull(cursor.idleBatch).copy(driftInFlight = true)
        cursor = cursor.copy(idleBatch = next)
        // Unknown, interrupted, or denied output is not a local disposition.
        assertEquals(cursor, cursor.confirmNightDriftPage("another-night", next.driftPending!!.keys, emptyMap(), emptyMap()))
        assertEquals(cursor, cursor.copy(paused = true).let {
            it.confirmNightDriftPage("night", next.driftPending!!.keys, emptyMap(), emptyMap())
        }.copy(paused = false))
        val before = cursor.nightDriftStamps
        cursor = cursor.confirmNightDriftPage("night", emptySet(), next.driftPending!!, emptyMap())
        assertEquals(before, cursor.nightDriftStamps)
        assertEquals(262, cursor.idleBatch!!.driftPending!!.size)
        val liveUnassigned = live - placed.keys
        assertEquals(262, pendingNightDrifters(liveUnassigned, cursor.nightDriftStamps).size)
        val changed = liveUnassigned + (kept.keys.first() to "changed")
        assertEquals(263, pendingNightDrifters(changed, cursor.nightDriftStamps).size)
        val stale = next.driftPending!!.keys.first()
        val changedSource = liveUnassigned + (stale to "changed")
        assertFalse(stale in next.liveNightDrifters(changedSource))
    }

    @Test fun onlyExactNightOwnedRuntimeTaskCanBeReconciled() {
        val task = "memory:library:owner:-123:2:night:MEMORY_ORGANIZE:4:0"
        assertTrue(nightDriftTaskOwnedBy(task,"library","owner"))
        assertFalse(nightDriftTaskOwnedBy(task,"library","other"))
        assertFalse(nightDriftTaskOwnedBy(task,"other","owner"))
        assertFalse(nightDriftTaskOwnedBy(task.replace(":night:", ":"),"library","owner"))
        assertFalse(nightDriftTaskOwnedBy(task.replace("MEMORY_ORGANIZE", "CHAT"),"library","owner"))
        assertFalse(nightDriftTaskOwnedBy(task + ":extra","library","owner"))
        assertFalse(nightDriftTaskOwnedBy(null,"library","owner"))
    }

}
