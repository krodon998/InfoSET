package me.rerere.rikkahub.ui.pages.memory.universe

import me.rerere.rikkahub.data.db.entity.MemoryGalaxyAliasEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.ui.pages.software.universe.readableIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveFiltersTest {
    @Test
    fun selectingAnOpenGalaxyDoesNotIncludeCollapsedDriftingStars() {
        val state = buildArchiveUiState(fixture(), ArchiveControls(), NOW)
        val open = listOf("g-b")
        assertEquals(listOf("multi"), state.readableIds(open, showDrift = false))
        assertTrue("review-only" in state.readableIds(open, showDrift = true))
    }

    @Test
    fun selectCurrentSkipsFoldedChaptersAndOnlyCountsEachSearchHitOnce() {
        val snapshot = fixture()
        val state = buildArchiveUiState(snapshot, ArchiveControls(currentFilter = ArchiveFilter.BY_GALAXY), NOW)
        assertTrue(state.readableIds(emptyList()).isEmpty())
        assertEquals(listOf("multi"), state.readableIds(listOf("g-b")))
        val both = state.readableIds(listOf("g-a", "g-b"))
        assertEquals(2, both.size)
        assertEquals(setOf("multi", "dormant"), both.toSet())
        val results = buildArchiveUiState(snapshot, ArchiveControls(searchQuery = "multi memory"), NOW)
        assertEquals(listOf("multi"), results.readableIds(emptyList()))
        val direct = buildArchiveUiState(snapshot, ArchiveControls(scopeGalaxyId = "g-b"), NOW)
        assertEquals(listOf("multi"), direct.readableIds(emptyList()))
    }

    @Test
    fun multiMembershipAppearsInEveryActiveGroupWithAnchorAndSecondaryDots() {
        val state =
            buildArchiveUiState(
                snapshot = fixture(),
                controls = ArchiveControls(currentFilter = ArchiveFilter.BY_GALAXY),
                nowMillis = NOW,
            )

        val groupA = state.preparedGroups.active.single { it.galaxy.id == "g-a" }
        val groupB = state.preparedGroups.active.single { it.galaxy.id == "g-b" }
        val rowA = groupA.rows.single { it.atom.id == "multi" }
        val rowB = groupB.rows.single { it.atom.id == "multi" }

        assertTrue(rowA.anchorInGroup)
        assertFalse(rowB.anchorInGroup)
        assertTrue(rowA.membershipDots.single { it.galaxyId == "g-a" }.anchor)
        assertFalse(rowB.membershipDots.single { it.galaxyId == "g-b" }.anchor)
    }

    @Test
    fun reviewOnlyMembershipStillBelongsToDriftingAndReviewOverlapIsPrepared() {
        val state =
            buildArchiveUiState(
                snapshot = fixture(),
                controls = ArchiveControls(),
                nowMillis = NOW,
            )

        val reviewOnly = state.preparedGroups.drifting.single { it.atom.id == "review-only" }
        assertTrue(reviewOnly.reviewOnly)

        val review = state.preparedGroups.review.single()
        assertEquals("g-review", review.galaxy.id)
        assertEquals("g-b", review.nearestActiveGalaxyId)
        assertEquals(0.5, review.nearestActiveOverlap, 0.0001)
    }

    @Test
    fun archivedSeedFactsStayAvailableForArchivePresentation() {
        val state =
            buildArchiveUiState(
                snapshot = fixture(),
                controls = ArchiveControls(currentFilter = ArchiveFilter.ARCHIVED_GALAXIES),
                nowMillis = NOW,
            )

        val archived = state.preparedGroups.archived.single()
        assertEquals("seed-history", archived.galaxy.seedKey)
        assertEquals(ARCHIVED_AT, archived.galaxy.archivedAt)
        assertEquals("CONFIRM", archived.galaxy.lockLevel)
        assertEquals(1, archived.memberCount)
    }

    @Test
    fun searchMatchesAtomTextAndGalaxyAliasWithoutRecall() {
        val snapshot = fixture()

        val statement =
            buildArchiveUiState(
                snapshot,
                ArchiveControls(searchQuery = "special statement"),
                NOW,
            )
        val alias =
            buildArchiveUiState(
                snapshot,
                ArchiveControls(searchQuery = "ocean alias"),
                NOW,
            )

        assertEquals(listOf("statement"), statement.searchResultIds)
        assertTrue("multi" in alias.searchResultIds)
    }

    @Test
    fun dormantRecentAndProposalFiltersAreDerivedFromSnapshotFacts() {
        val snapshot = fixture()

        val dormant =
            buildArchiveUiState(
                snapshot,
                ArchiveControls(currentFilter = ArchiveFilter.DORMANT),
                NOW,
            )
        val recent =
            buildArchiveUiState(
                snapshot,
                ArchiveControls(currentFilter = ArchiveFilter.RECENT),
                NOW,
            )
        val proposal =
            buildArchiveUiState(
                snapshot,
                ArchiveControls(currentFilter = ArchiveFilter.HAS_PROPOSAL),
                NOW,
            )

        assertTrue("dormant" in dormant.visibleAtomIds)
        assertTrue("multi" in recent.visibleAtomIds)
        assertTrue("multi" in proposal.visibleAtomIds)
        assertTrue("review-only" in proposal.visibleAtomIds)
    }

    @Test
    fun focusedArchiveKeepsSecondaryMembershipButNeverLeaksAnotherChaptersRows() {
        val controls = ArchiveControls(scopeGalaxyId = "g-b", selectedAtomIds = setOf("multi", "dormant"))
        val scoped = buildArchiveUiState(fixture(), controls, NOW)
        assertEquals("g-b", scoped.preparedGroups.active.single().galaxy.id)
        assertEquals(listOf("multi"), scoped.visibleAtomIds)
        assertEquals(setOf("multi"), scoped.selectedAtomIds)
        assertTrue(scoped.preparedGroups.drifting.isEmpty())
        assertTrue(scoped.preparedGroups.archived.isEmpty())
        assertTrue(scoped.preparedGroups.review.isEmpty())
        val results = buildArchiveUiState(fixture(), controls.copy(searchQuery = "memory"), NOW)
        assertEquals(scoped.visibleAtomIds, results.searchResultIds)
        assertEquals("g-b", results.searchRows.single().groupGalaxyId)
        assertFalse(results.searchRows.single().anchorInGroup)
        val gone = buildArchiveUiState(fixture(), controls.copy(scopeGalaxyId = "gone"), NOW)
        assertTrue(gone.visibleAtomIds.isEmpty())
        assertTrue(gone.selectedAtomIds.isEmpty())
    }

    @Test
    fun importantIsBasedOnStoredImportanceNotPinnedOrRecent() {
        val snapshot = fixture()
        val state = buildArchiveUiState(snapshot, ArchiveControls(currentFilter = ArchiveFilter.IMPORTANT), NOW)
        assertEquals(setOf("multi"), state.visibleAtomIds.toSet())
        val scoped = buildArchiveUiState(snapshot, ArchiveControls(currentFilter = ArchiveFilter.IMPORTANT, scopeGalaxyId = "g-b"), NOW)
        assertEquals(listOf("multi"), scoped.visibleAtomIds)
    }

    private fun fixture(): UniverseSnapshot =
        buildUniverseSnapshot(
            memoryId = LIBRARY,
            atoms =
            listOf(
                atom("statement", "special statement memory", createdAt = OLD),
                atom("multi", "multi memory", createdAt = NOW - DAY).copy(importance = .82),
                atom("review-only", "review memory", createdAt = OLD),
                atom(
                    "dormant",
                    "sleeping memory",
                    createdAt = OLD,
                    state = MemoryAtomState.DORMANT,
                ),
                atom("archived", "archived memory", createdAt = OLD),
            ),
            galaxies =
            listOf(
                galaxy("g-a", "Alpha", status = "ACTIVE"),
                galaxy("g-b", "Ocean", status = "ACTIVE"),
                galaxy("g-review", "Imported Review", status = "REVIEW"),
                galaxy(
                    "g-archived",
                    "History",
                    status = "ARCHIVED",
                    seedKey = "seed-history",
                    archivedAt = ARCHIVED_AT,
                    lockLevel = "CONFIRM",
                ),
            ),
            memberships =
            listOf(
                membership("g-a", "multi", "ANCHOR"),
                membership("g-b", "multi"),
                membership("g-a", "dormant"),
                membership("g-review", "multi"),
                membership("g-review", "review-only"),
                membership("g-archived", "archived"),
            ),
            events = emptyList(),
            proposals =
            listOf(
                MemoryGalaxyProposalEntity(
                    id = "proposal",
                    memoryId = LIBRARY,
                    kind = "CAPTURE",
                    status = "PENDING",
                    fingerprint = "proposal",
                    payloadJson =
                    """{"sourceIds":[],"targetId":"g-b","atomIds":["review-only"],"expectedRevisions":{"g-b":1}}""",
                    basisJson = """{"memberIds":["review-only"]}""",
                    score = 0.9,
                    runsObserved = 1,
                    firstSeenAt = OLD,
                    lastSeenAt = NOW,
                    createdAt = OLD,
                    updatedAt = NOW,
                ),
            ),
            aliases =
            listOf(
                MemoryGalaxyAliasEntity(
                    memoryId = LIBRARY,
                    galaxyId = "g-b",
                    alias = "Ocean Alias",
                    aliasKey = "ocean alias",
                    kind = "FORMER_NAME",
                    createdAt = OLD,
                ),
            ),
        )

    private fun atom(
        id: String,
        statement: String,
        createdAt: Long,
        state: MemoryAtomState = MemoryAtomState.ACTIVE,
    ) =
        MemoryAtom(
            id = id,
            memoryId = LIBRARY,
            statement = statement,
            state = state,
            createdAt = createdAt,
            updatedAt = createdAt,
        )

    private fun galaxy(
        id: String,
        name: String,
        status: String,
        seedKey: String? = null,
        archivedAt: Long? = null,
        lockLevel: String = "OPEN",
    ) =
        MemoryGalaxyEntity(
            id = id,
            memoryId = LIBRARY,
            name = name,
            createdByActorId = "test",
            createdAt = OLD,
            updatedAt = OLD,
            seedKey = seedKey,
            status = status,
            archivedAt = archivedAt,
            lockLevel = lockLevel,
            revision = 1,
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
            createdAt = OLD,
            role = role,
        )

    private companion object {
        const val LIBRARY = "test:p10-archive"
        const val DAY = 24L * 60L * 60L * 1000L
        const val NOW = 1_900_000_000_000L
        const val OLD = NOW - 90L * DAY
        const val ARCHIVED_AT = NOW - 10L * DAY
    }
}
