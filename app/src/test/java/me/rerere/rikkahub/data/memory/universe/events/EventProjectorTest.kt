package me.rerere.rikkahub.data.memory.universe.events

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EventProjectorTest {
    @Test
    fun igniteIsDeterministicAndDuplicateInputDoesNotDuplicateEvent() {
        val atom = atom("ignite-a", createdAt = BASE + 1_000)
        val input = EventProjectorInput(memoryId = LIBRARY, now = BASE + DAY, atoms = listOf(atom, atom))

        val first = EventProjector.project(input)
        val second = EventProjector.project(input)

        assertEquals(first, second)
        assertEquals(listOf("ignite:ignite-a"), first.map { it.id })
        assertEquals(UniverseEventKind.IGNITE, first.single().kind)
        assertEquals("ATOM", first.single().sourceKind)
        assertEquals("ignite-a", first.single().sourceId)
        assertTrue(first.single().intensity in 0.0..1.0)
    }

    @Test
    fun fiveAtomsFromSameConversationHourBecomeOneStarburstAndSuppressIgnites() {
        val hourStart = BASE - BASE % HOUR
        val atoms =
            (0 until 5).map { index ->
                atom(
                    id = "burst-$index",
                    createdAt = hourStart + index * 1_000L,
                    sourceKind = "CHAT",
                    sourceRef = "conversation-42#message-$index",
                )
            }

        val events = EventProjector.project(EventProjectorInput(LIBRARY, BASE + DAY, atoms = atoms))

        val burst = events.single()
        assertEquals(UniverseEventKind.STARBURST, burst.kind)
        assertEquals("starburst:chat:conversation-42:${hourStart / HOUR}", burst.id)
        assertEquals(atoms.map { it.id }, burst.relatedIds)
        assertTrue(events.none { it.kind == UniverseEventKind.IGNITE })
        assertTrue(burst.intensity in 0.0..1.0)
    }

    @Test
    fun galaxyBornOnlyComesFromCreateOrAcceptedBirthAndRequiresActiveNewGalaxy() {
        val create = change(id = "create", kind = "CREATE", after = snapshot(galaxy("g-new", "ACTIVE")))
        val reviewCreate = change(id = "review", kind = "CREATE", after = snapshot(galaxy("g-review", "REVIEW")))
        val acceptedBirth =
            change(
                id = "birth",
                kind = "ACCEPT_PROPOSAL",
                proposalKind = "BIRTH",
                after = snapshot(galaxy("g-birth", "ACTIVE")),
            )
        val acceptedCapture =
            change(
                id = "proposal-capture",
                kind = "ACCEPT_PROPOSAL",
                proposalKind = "CAPTURE",
                after = snapshot(galaxy("g-capture", "ACTIVE")),
            )
        val restore = change(id = "restore", kind = "RESTORE", after = snapshot(galaxy("g-old", "ACTIVE")))
        val keep = change(id = "keep", kind = "REVIEW_KEEP", after = snapshot(galaxy("g-keep", "ACTIVE")))

        val events =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = BASE + DAY,
                    changes = listOf(create, reviewCreate, acceptedBirth, acceptedCapture, restore, keep),
                )
            )

        assertEquals(
            setOf("galaxy-born:create", "galaxy-born:birth"),
            events.filter { it.kind == UniverseEventKind.GALAXY_BORN }.map { it.id }.toSet(),
        )
    }

    @Test
    fun captureUsesOneChangeLevelEventForBatchAndIgnoresExistingActiveMemberships() {
        val batch =
            change(
                id = "assign-batch",
                kind = "ASSIGN",
                before = snapshot(galaxy("g1", "ACTIVE")),
                after =
                    snapshot(
                        galaxy("g1", "ACTIVE"),
                        memberships = listOf(member("a", "g1"), member("b", "g1")),
                    ),
            )
        val alreadyActive =
            change(
                id = "assign-second",
                kind = "ASSIGN",
                before =
                    snapshot(
                        galaxy("g1", "ACTIVE"),
                        galaxy("g2", "ACTIVE"),
                        memberships = listOf(member("a", "g1")),
                    ),
                after =
                    snapshot(
                        galaxy("g1", "ACTIVE"),
                        galaxy("g2", "ACTIVE"),
                        memberships = listOf(member("a", "g1"), member("a", "g2")),
                    ),
            )
        val reviewOnly =
            change(
                id = "assign-review",
                kind = "ASSIGN",
                before = snapshot(galaxy("review", "REVIEW")),
                after = snapshot(galaxy("review", "REVIEW"), memberships = listOf(member("r", "review"))),
            )

        val events =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = BASE + DAY,
                    changes = listOf(batch, alreadyActive, reviewOnly),
                )
            )
        val captures = events.filter { it.kind == UniverseEventKind.CAPTURE }

        assertEquals(1, captures.size)
        assertEquals("capture:assign-batch", captures.single().id)
        assertEquals(listOf("a", "b"), captures.single().relatedIds)
        assertEquals("CHANGE", captures.single().sourceKind)
        assertEquals("assign-batch", captures.single().sourceId)
        assertTrue(captures.single().intensity in 0.0..1.0)
    }

    private fun atom(
        id: String,
        createdAt: Long,
        sourceKind: String? = null,
        sourceRef: String? = null,
    ) =
        EventAtomSource(
            id = id,
            memoryId = LIBRARY,
            createdAt = createdAt,
            sourceKind = sourceKind,
            sourceRef = sourceRef,
        )

    private fun galaxy(id: String, status: String) = EventGalaxyRef(id, status)

    private fun member(atomId: String, galaxyId: String) = EventMembershipRef(atomId, galaxyId)

    private fun snapshot(
        vararg galaxies: EventGalaxyRef,
        memberships: List<EventMembershipRef> = emptyList(),
    ) = EventGalaxySnapshot(galaxies = galaxies.toList(), memberships = memberships)

    private fun change(
        id: String,
        kind: String,
        before: EventGalaxySnapshot = EventGalaxySnapshot(),
        after: EventGalaxySnapshot = EventGalaxySnapshot(),
        proposalKind: String? = null,
    ) =
        EventGalaxyChangeSource(
            id = id,
            kind = kind,
            actorKind = "USER",
            actorId = "hidden",
            reason = "fixture",
            before = before,
            after = after,
            affectedAtomCount = 0,
            createdAt = BASE,
            proposalKind = proposalKind,
        )

    companion object {
        private const val LIBRARY = "test:p6-events"
        private const val HOUR = 60L * 60 * 1000
        private const val DAY = 24L * HOUR
        private const val BASE = 1_700_000_000_000L
    }
}
