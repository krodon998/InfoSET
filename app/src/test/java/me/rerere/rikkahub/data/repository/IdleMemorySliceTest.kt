package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.*
import org.junit.Test

class IdleMemorySliceTest {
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
