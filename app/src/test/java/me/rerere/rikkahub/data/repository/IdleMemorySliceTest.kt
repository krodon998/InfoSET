package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.*
import org.junit.Test

class IdleMemorySliceTest {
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

    @Test fun reviewRotatesAndNeverIncludesFixedOrDeleted() {
        val stars = (1..4000).map { i -> MemoryAtom("s$i", "book", "text", sourceRef = "w#$i", createdAt = 1, updatedAt = 1) }
        val assigned = stars.take(2000).mapTo(hashSetOf()) { it.id }
        val scope = stars + stars.first().copy(id = "deleted", state = MemoryAtomState.TOMBSTONED)
        val seen = hashSetOf<String>()
        repeat(250) {
            val batch = idleMemorySlice(scope, assigned, setOf("s1"), setOf("w#4000"), it)
            assertTrue("s4000" in batch)
            assertTrue(batch.size <= 32)
            seen.addAll(batch)
        }
        assertEquals(stars.map { it.id }.toSet() - "s1", seen)
        assertTrue(idleMemorySlice(emptyList(), emptySet(), emptySet(), emptySet(), 1).isEmpty())
    }
}
