package me.rerere.rikkahub.data.memory.universe.events

import org.junit.Assert.*
import org.junit.Test

class GalaxyEventsTest {
    private fun change(id: String, time: Long, kind: String, member: String = id): EventGalaxyChangeSource {
        val galaxy = EventGalaxyRef("g", "ACTIVE")
        return EventGalaxyChangeSource(id, kind, "AIRE", "actor", null,
            EventGalaxySnapshot(), EventGalaxySnapshot(listOf(galaxy), listOf(EventMembershipRef(member, "g"))), 1, time)
    }

    @Test fun laterUndoAndAcceptedProposalSuppressPriorEventsEvenAcrossPages() {
        val stream = EventProjector.GalaxyEvents("book")
        stream.add(change("a", 1, "ASSIGN"))
        stream.add(change("b", 2, "CREATE").copy(proposalId = "p"))
        stream.add(change("c", 3, "ASSIGN"))
        stream.add(change("d", 4, "ACCEPT_PROPOSAL").copy(proposalId = "p", proposalKind = "BIRTH"))
        stream.add(change("e", 5, "UNDO").copy(undoOfChangeId = "a", undoOfKind = "ASSIGN"))
        assertEquals(listOf("capture:c", "galaxy-born:d"), stream.finish().map { it.id })
        assertEquals(5L, stream.latest)
    }

    @Test fun thousandsOfFullSnapshotsLeaveOnlyCaptureEvents() {
        val stream = EventProjector.GalaxyEvents("book")
        repeat(900) { page ->
            val change = change("id$page", page.toLong(), "ASSIGN")
            val before = change.after.copy(memberships = List(1600) { EventMembershipRef("$page:$it", "g") })
            val after = before.copy(memberships = before.memberships + change.after.memberships)
            stream.add(change.copy(before = before, after = after))
        }
        val events = stream.finish()
        assertEquals(900, events.size)
        assertEquals(listOf("id899"), events.last().relatedIds)
    }
}
