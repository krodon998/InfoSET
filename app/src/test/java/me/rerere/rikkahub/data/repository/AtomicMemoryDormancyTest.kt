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

    @Test
    fun `dormancy follows an unused relative tail and a successful wake cannot immediately resleep`() {
        val now = 200L * DAY_MS
        val rows = List(10) { n ->
            atom(lastTouch = now - (10L + n) * DAY_MS).copy(
                id = "a$n", recallCount = n, surfaceCount = n,
            )
        }
        val dormant = deriveLibraryDormancy(rows, now).filterValues { it == MemoryAtomState.DORMANT }.keys
        assertEquals(setOf("a0", "a1", "a2"), dormant)
        val woken = rows.map {
            if (it.id == "a0") it.copy(lastRecalledAt = now, recallCount = 1) else it
        }
        val after = deriveLibraryDormancy(woken, now)
        assertEquals(MemoryAtomState.ACTIVE, after["a0"])
        assertEquals(setOf("a1", "a2", "a3"), after.filterValues { it == MemoryAtomState.DORMANT }.keys)
        assertEquals(0, deriveLibraryDormancy(rows.map { it.copy(updatedAt = now) }, now)
            .count { it.value == MemoryAtomState.DORMANT })
        assertEquals(0, deriveLibraryDormancy(rows, now, 0)
            .count { it.value == MemoryAtomState.DORMANT })
    }

    @Test
    fun `tail does not penalize new or pinned material and uses imported source dates`() {
        val now = 200L * DAY_MS
        val imported = atom(lastTouch = now).copy(id = "old", importedAt = now, occurredAt = 1L)
        val rows = listOf(imported, atom(now).copy(id = "new"),
            atom(now).copy(id = "pin", pinned = true), atom(now).copy(id = "fresh"),
            atom(now).copy(id = "tombstone", state = MemoryAtomState.TOMBSTONED))
        val result = deriveLibraryDormancy(rows, now, 40)
        assertEquals(MemoryAtomState.DORMANT, result["old"])
        assertEquals(MemoryAtomState.ACTIVE, result["new"])
        assertEquals(MemoryAtomState.ACTIVE, result["pin"])
        assertEquals(MemoryAtomState.TOMBSTONED, result["tombstone"])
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
