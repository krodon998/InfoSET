package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.assertEquals
import org.junit.Test

class AtomicMemoryDormancyTest {
    @Test
    fun `deriveDormancy preserves the 45 and 120 day boundaries`() {
        val now = 200L * DAY_MS

        assertEquals(
            MemoryAtomState.ACTIVE,
            deriveDormancy(atom(lastTouch = now - 45L * DAY_MS + 1L), now),
        )
        assertEquals(
            MemoryAtomState.COOLING,
            deriveDormancy(atom(lastTouch = now - 45L * DAY_MS), now),
        )
        assertEquals(
            MemoryAtomState.COOLING,
            deriveDormancy(atom(lastTouch = now - 120L * DAY_MS + 1L), now),
        )
        assertEquals(
            MemoryAtomState.DORMANT,
            deriveDormancy(atom(lastTouch = now - 120L * DAY_MS), now),
        )
    }

    @Test
    fun `deriveDormancy preserves pinned state regardless of age`() {
        val now = 200L * DAY_MS
        val pinned = atom(
            lastTouch = 0L,
            state = MemoryAtomState.COOLING,
            pinned = true,
        )

        assertEquals(MemoryAtomState.COOLING, deriveDormancy(pinned, now))
    }

    @Test
    fun `deriveDormancy never wakes a tombstone`() {
        val now = 200L * DAY_MS
        val tombstone = atom(
            lastTouch = now - 10L * DAY_MS,
            state = MemoryAtomState.TOMBSTONED,
        )

        assertEquals(MemoryAtomState.TOMBSTONED, deriveDormancy(tombstone, now))
    }

    @Test
    fun `deriveDormancy uses the latest real interaction timestamp`() {
        val now = 200L * DAY_MS
        val atom = MemoryAtom(
            id = "latest-touch",
            memoryId = "memory",
            statement = "latest touch wins",
            lastRecalledAt = now - 70L * DAY_MS,
            lastSurfacedAt = now - 10L * DAY_MS,
            createdAt = 0L,
            updatedAt = now - 130L * DAY_MS,
        )

        assertEquals(MemoryAtomState.ACTIVE, deriveDormancy(atom, now))
    }

    private fun atom(
        lastTouch: Long,
        state: MemoryAtomState = MemoryAtomState.ACTIVE,
        pinned: Boolean = false,
    ) = MemoryAtom(
        id = "atom",
        memoryId = "memory",
        statement = "fixture",
        state = state,
        pinned = pinned,
        createdAt = lastTouch,
        updatedAt = lastTouch,
    )

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
