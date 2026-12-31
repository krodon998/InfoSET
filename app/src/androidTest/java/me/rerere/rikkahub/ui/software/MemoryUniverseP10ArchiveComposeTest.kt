package me.rerere.rikkahub.ui.software

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveControls
import me.rerere.rikkahub.ui.pages.memory.universe.buildArchiveUiState
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.universe.ArchiveScreen
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP10ArchiveComposeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun archiveV2KeepsLegacyTagsShowsMultiMembershipAndRestoresArchivedGalaxy() {
        val snapshot = fixture()
        var controls by mutableStateOf(ArchiveControls())
        var restoredGalaxyId: String? = null

        compose.setContent {
            InfosetVisualTheme(night = true) {
                ArchiveScreen(
                    state =
                    buildArchiveUiState(
                        snapshot = snapshot,
                        controls = controls,
                        nowMillis = NOW,
                    ),
                    onSearchQueryChange = {
                        controls = controls.copy(searchQuery = it)
                    },
                    onFilterChange = {
                        controls = controls.copy(currentFilter = it)
                    },
                    onSelectAtom = {},
                    onToggleSelection = {},
                    onSelectAllVisible = {},
                    onClearSelection = {},
                    onAssignSelection = {},
                    onUnassignSelection = {},
                    onSetPrimarySelection = {},
                    onCreateGalaxyFromSelection = { _, _, _ -> },
                    onPinSelection = {},
                    onDeleteSelection = {},
                    onRestoreArchivedGalaxy = {
                        restoredGalaxyId = it.id
                    },
                    actionError = null,
                )
            }
        }

        compose.onNodeWithTag("memory.archive.list").fetchSemanticsNode()
        val copies = compose.onAllNodesWithTag("memory.archive.atom/multi")
        assertTrue(copies.fetchSemanticsNodes().isEmpty())
        for (id in listOf("g-a", "g-b")) {
            compose.onNodeWithTag("memory.archive.dots/$id", useUnmergedTree = true).fetchSemanticsNode()
            compose.onNodeWithTag("memory.archive.galaxy/$id").performClick()
        }
        assertEquals(
            2,
            compose
                .onAllNodesWithTag("memory.archive.atom/multi")
                .fetchSemanticsNodes()
                .size,
        )
        compose.onNodeWithTag("memory.archive.galaxy/g-a").performClick()
        assertEquals(1, copies.fetchSemanticsNodes().size)
        compose.onNodeWithTag("memory.archive.galaxy/g-b").performClick()
        assertTrue(copies.fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("memory.archive.review/g-review").fetchSemanticsNode()

        assertTrue(
            compose
                .onAllNodesWithTag("memory.archive.archived/g-archived")
                .fetchSemanticsNodes()
                .isEmpty()
        )
        compose
            .onNodeWithTag("memory.archive.archived.toggle")
            .performClick()
        compose
            .onNodeWithTag("memory.archive.archived/g-archived")
            .fetchSemanticsNode()
        compose
            .onNodeWithTag("memory.archive.archived.restore/g-archived")
            .performClick()
        compose.runOnIdle {
            assertEquals("g-archived", restoredGalaxyId)
        }

        compose.onNodeWithTag("memory.archive.search.open").performClick()
        compose
            .onNodeWithTag("memory.archive.search")
            .performTextInput("multi memory")
        compose.waitForIdle()
        assertEquals(
            1,
            compose
                .onAllNodesWithTag("memory.archive.atom/multi")
                .fetchSemanticsNodes()
                .size,
        )
    }

    private fun fixture() =
        buildUniverseSnapshot(
            memoryId = LIBRARY,
            atoms =
            listOf(
                atom("multi", "multi memory"),
                atom("review-only", "review-only memory"),
                atom("archived", "archived memory"),
            ),
            galaxies =
            listOf(
                galaxy("g-a", "Alpha", "ACTIVE"),
                galaxy("g-b", "Beta", "ACTIVE"),
                galaxy("g-review", "Imported", "REVIEW"),
                galaxy(
                    id = "g-archived",
                    name = "Archived Seed",
                    status = "ARCHIVED",
                    seedKey = "about_yin",
                    archivedAt = NOW - DAY,
                ),
            ),
            memberships =
            listOf(
                membership("g-a", "multi", "ANCHOR"),
                membership("g-b", "multi"),
                membership("g-review", "review-only"),
                membership("g-archived", "archived"),
            ),
            events = emptyList(),
            proposals = emptyList(),
        )

    private fun atom(
        id: String,
        statement: String,
    ) =
        MemoryAtom(
            id = id,
            memoryId = LIBRARY,
            statement = statement,
            createdAt = NOW - DAY,
            updatedAt = NOW - DAY,
        )

    private fun galaxy(
        id: String,
        name: String,
        status: String,
        seedKey: String? = null,
        archivedAt: Long? = null,
    ) =
        MemoryGalaxyEntity(
            id = id,
            memoryId = LIBRARY,
            name = name,
            createdByActorId = "test",
            createdAt = NOW - 10L * DAY,
            updatedAt = NOW - DAY,
            seedKey = seedKey,
            status = status,
            archivedAt = archivedAt,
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
            createdAt = NOW - DAY,
            role = role,
        )

    private companion object {
        const val LIBRARY = "test:p10-archive-compose"
        const val DAY = 24L * 60L * 60L * 1000L
        const val NOW = 1_900_000_000_000L
    }
}
