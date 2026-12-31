package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.db.entity.MemoryGalaxyAliasEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UniverseSearchTest {
    @Test
    fun searchesStatementTopicTagsPeopleGalaxyNameAndAlias() {
        val snapshot = fixture()

        assertEquals("statement", UniverseSearch.search(snapshot, "special statement").single().id)
        assertEquals("topic", UniverseSearch.search(snapshot, "nebula topic").single().id)
        assertEquals("tags", UniverseSearch.search(snapshot, "rare-tag").single().id)
        assertEquals("people", UniverseSearch.search(snapshot, "Ada").single().id)
        assertEquals("g-main", UniverseSearch.search(snapshot, "Current Work").single().id)
        assertEquals("g-main", UniverseSearch.search(snapshot, "Old Focus").single().id)
    }

    @Test
    fun overviewSearchKeepsAliasesAndLeavesAtomsInTheirFolders() {
        val snapshot = fixture()
        assertTrue(UniverseSearch.search(snapshot, "memory", galaxiesOnly = true).isEmpty())
        assertEquals("g-main", UniverseSearch.search(snapshot, "Old Focus", galaxiesOnly = true).single().id)
        assertEquals("multi", UniverseSearch.search(snapshot, "memory", withinGalaxy = "g-main").single().id)
        assertTrue(UniverseSearch.search(snapshot, "memory").any { it.id == "drift" })
    }

    @Test
    fun resultLimitAndOrderingAreStable() {
        val atoms =
            (0 until 30).map { index ->
                atom(
                    id = "a-" + index.toString().padStart(2, '0'),
                    statement = "shared query " + index,
                )
            }
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = atoms,
                galaxies = emptyList(),
                memberships = emptyList(),
                events = emptyList(),
                proposals = emptyList(),
            )

        val first = UniverseSearch.search(snapshot, "shared")
        val second = UniverseSearch.search(snapshot, "shared")

        assertEquals(20, first.size)
        assertEquals(first, second)
    }

    @Test
    fun locatePriorityIsFocusedThenAnchorThenActiveThenDrifting() {
        val snapshot = fixture()

        assertEquals(
            AtomLocateKind.FOCUSED_MEMBERSHIP,
            UniverseSearch.locateAtom(snapshot, "multi", "g-other").kind,
        )
        assertEquals(
            "g-main",
            UniverseSearch.locateAtom(snapshot, "multi", null).galaxyId,
        )
        assertEquals(
            AtomLocateKind.ACTIVE_MEMBERSHIP,
            UniverseSearch.locateAtom(snapshot, "member", null).kind,
        )
        assertEquals(
            AtomLocateKind.DRIFTING,
            UniverseSearch.locateAtom(snapshot, "drift", null).kind,
        )
    }

    @Test
    fun searchIsPureSnapshotWorkAndNeverExpandsPastTwenty() {
        val results = UniverseSearch.search(fixture(), "memory", limit = 500)
        assertTrue(results.size <= UniverseSearch.MAX_RESULTS)
    }

    private fun fixture() =
        buildUniverseSnapshot(
            memoryId = LIBRARY,
            atoms =
            listOf(
                atom("statement", statement = "special statement memory"),
                atom("topic", statement = "memory", topic = "Nebula Topic"),
                atom("tags", statement = "memory", tags = listOf("rare-tag")),
                atom("people", statement = "memory", people = listOf("Ada")),
                atom("multi", statement = "memory"),
                atom("member", statement = "memory"),
                atom("drift", statement = "memory"),
            ),
            galaxies =
            listOf(
                galaxy("g-main", "Current Work"),
                galaxy("g-other", "Other"),
            ),
            memberships =
            listOf(
                membership("g-main", "multi", "ANCHOR"),
                membership("g-other", "multi"),
                membership("g-other", "member"),
            ),
            events = emptyList(),
            proposals = emptyList(),
            aliases =
            listOf(
                MemoryGalaxyAliasEntity(
                    memoryId = LIBRARY,
                    galaxyId = "g-main",
                    alias = "Old Focus",
                    aliasKey = "old focus",
                    kind = "FORMER_NAME",
                    createdAt = 1L,
                ),
            ),
        )

    private fun atom(
        id: String,
        statement: String,
        topic: String? = null,
        tags: List<String> = emptyList(),
        people: List<String> = emptyList(),
    ) =
        MemoryAtom(
            id = id,
            memoryId = LIBRARY,
            statement = statement,
            topic = topic,
            tags = tags,
            people = people,
            createdAt = 1L,
            updatedAt = 1L,
        )

    private fun galaxy(
        id: String,
        name: String,
    ) =
        MemoryGalaxyEntity(
            id = id,
            memoryId = LIBRARY,
            name = name,
            createdByActorId = "test",
            createdAt = 1L,
            updatedAt = 1L,
            status = "ACTIVE",
        )

    private fun membership(
        galaxyId: String,
        atomId: String,
        role: String = "MEMBER",
    ) =
        MemoryGalaxyMembershipEntity(
            galaxyId = galaxyId,
            atomId = atomId,
            addedByActorId = "test",
            createdAt = 1L,
            role = role,
        )

    private companion object {
        const val LIBRARY = "test:p8-search"
    }
}
