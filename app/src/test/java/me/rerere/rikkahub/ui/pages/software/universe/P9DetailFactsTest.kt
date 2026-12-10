package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class P9DetailFactsTest {
    @Test
    fun whyHereUsesCoreAndMembershipFactsWithoutAgeClaims() {
        val a =
            atom(
                id = "a",
                importance = 0.9,
                stability = 0.8,
                pinned = true,
                relations = listOf("b"),
            )
        val b = atom("b")
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = listOf(a, b),
                galaxies = listOf(galaxy("g1", "A"), galaxy("g2", "B")),
                memberships =
                    listOf(
                        membership("g1", "a", "ANCHOR", "USER"),
                        membership("g2", "a", "MEMBER", "AIRE"),
                        membership("g1", "b", "MEMBER", "AUTO"),
                    ),
                events = emptyList(),
                proposals = emptyList(),
                sourceEdgeCounts = mapOf("a" to 4),
            )
        val core =
            calculateGalaxyCoreScores(
                galaxyMembers = listOf(a, b),
                allAtoms = listOf(a, b),
                sourceEdgeCounts = snapshot.sourceEdgeCounts,
            ).getValue("a")

        val facts = buildWhyHereFacts(a, snapshot, "g1", core)

        assertTrue(facts.lines.any { "主归属是「A」" == it })
        assertTrue(facts.lines.any { "由隐加入" in it })
        assertTrue(facts.lines.any { "已置顶" in it })
        assertTrue(facts.lines.any { "同时属于 A、B" in it })
        assertFalse(facts.lines.any { "最早" in it || "更早" in it })
    }

    @Test
    fun galaxyCardIsReadOnlyProjectionOfExistingFacts() {
        val a = atom("a").copy(recallCount = 3)
        val b = atom("b").copy(state = me.rerere.rikkahub.data.model.MemoryAtomState.DORMANT)
        val free = atom("free").copy(relations = listOf("a"))
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = listOf(a, b, free),
                galaxies = listOf(galaxy("g1", "A")),
                memberships = listOf(membership("g1", "a"), membership("g1", "b")),
                events = emptyList(),
                proposals =
                    listOf(
                        MemoryGalaxyProposalEntity(
                            id = "p",
                            memoryId = LIBRARY,
                            kind = "MERGE",
                            status = "PENDING",
                            fingerprint = "f",
                            payloadJson = """{"galaxyId":"g1"}""",
                            basisJson = "{}",
                            score = .8,
                            runsObserved = 1,
                            firstSeenAt = 1L,
                            lastSeenAt = 1L,
                            createdAt = 1L,
                            updatedAt = 1L,
                        )
                    ),
                changes =
                    listOf(
                        MemoryGalaxyChangeEntity(
                            id = "c",
                            memoryId = LIBRARY,
                            kind = "ASSIGN",
                            actorKind = "USER",
                            actorId = "user:self",
                            beforeJson = "{}",
                            afterJson = "{}",
                            galaxyIdsJson = """["g1"]""",
                            affectedAtomCount = 1,
                            createdAt = 2L,
                        )
                    ),
                recallCount30d = mapOf("a" to 4, "b" to 2),
            )

        val facts = galaxyCardFacts(snapshot, snapshot.activeGalaxies.single(), 10L)

        assertEquals(2, facts.memberCount)
        assertEquals(1, facts.nearbyDriftingCount)
        assertEquals(6, facts.recallCount30d)
        assertEquals(1, facts.dormantCount)
        assertEquals(.5, facts.dormantRatio, 0.0)
        assertEquals(listOf("c"), facts.recentChanges.map { it.id })
        assertEquals(listOf("p"), facts.pendingProposals.map { it.id })
    }

    @Test
    fun titlePrefersTopicThenFirstStatementLine() {
        assertEquals("Topic", atom("a").copy(topic = " Topic ").let(::atomDetailTitle))
        assertEquals(
            "first line",
            atom("b").copy(statement = " first line\nsecond").let(::atomDetailTitle),
        )
    }

    private fun atom(
        id: String,
        importance: Double? = null,
        stability: Double? = null,
        pinned: Boolean = false,
        relations: List<String> = emptyList(),
    ) =
        MemoryAtom(
            id = id,
            memoryId = LIBRARY,
            statement = id,
            importance = importance,
            stability = stability,
            pinned = pinned,
            relations = relations,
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
        origin: String = "USER",
    ) =
        MemoryGalaxyMembershipEntity(
            galaxyId = galaxyId,
            atomId = atomId,
            addedByActorId = "test",
            createdAt = 1L,
            role = role,
            origin = origin,
        )

    private companion object {
        const val LIBRARY = "test:p9-detail"
    }
}
